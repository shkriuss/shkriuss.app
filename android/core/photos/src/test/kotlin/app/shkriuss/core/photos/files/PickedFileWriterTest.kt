package app.shkriuss.core.photos.files

import android.os.CancellationSignal
import android.os.OperationCanceledException
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A picked file of any size, added as a new file with real keys ("What the
 * tests must cover", item 6, in docs/architecture/large-files.md). The user
 * may delete the original once it is added, so nothing but a whole file is.
 */
@RunWith(RobolectricTestRunner::class)
class PickedFileWriterTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val keys by lazy { SoftwareKeysApp(File(folder, "shk-keys"), AppName.of("test")) }
    private val records by lazy { TestRecords() }
    private val usable = MutableStateFlow(true)
    private val fileKeys = Mutex()
    private val stop = CancellationSignal()

    /** The free room of the phone. A test that changes it says how it looks at each question. */
    private var freeRoom: () -> Long = { 2 * KEEP_FREE }

    private val writer by lazy { writerWith(records) }

    private fun writerWith(records: FileRecords, mostBytes: Long = MOST) =
        PickedFileWriter(records, keys.crypto.files, usable, fileKeys, Dispatchers.IO, mostBytes, KEEP_FREE) { freeRoom() }

    private fun write(picked: PickedFile, saidSize: Long? = null, writer: PickedFileWriter = this.writer): PickedFileWritten =
        runBlocking { writer.write(picked, saidSize, stop) }

    private fun read(file: NewFile): ByteArray = runBlocking {
        StreamReader(records, keys.crypto, usable, Dispatchers.IO).open(file.id).use { it.readBytes() }
    }

    /** No stream, no part, no `id` and no key is left of a file that was not added. */
    private fun assertNothingIsLeft(what: String = "") {
        assertEquals(what, emptyList<File>(), records.store.list())
        assertFalse(what, records.hasNewFiles())
        assertTrue(what, records.held.isEmpty())
        assertFalse("The next file can be written", fileKeys.isLocked)
    }

    private fun assertRefused(problem: PickedFileProblem, written: PickedFileWritten, what: String = "") {
        assertEquals(what, problem, (written as? PickedFileWritten.Refused)?.problem)
        assertNothingIsLeft(what)
    }

    /** What a provider says of the size is a guess: one that comes longer is taken, and so is one of which it says nothing. */
    @Test
    fun aFileIsStoredWholeWithTheLengthThatCame() {
        listOf<Long?>(CONTENT.size.toLong(), CONTENT.size - 1L, 0, null).forEach { said ->
            val picked = Picked(CONTENT)
            val seen = mutableListOf<Long>()

            val written = runBlocking { writer.write(picked, said, stop) { seen += it } }

            val file = (written as PickedFileWritten.Kept).file
            assertEquals("The provider said $said", CONTENT.size.toLong(), file.size)
            assertSame("Kept until its record is written", file, records.held[file.id])
            assertEquals(StreamLength.of(file.size), records.store.stream(file.id).length())
            assertArrayEquals(CONTENT, read(file))
            assertEquals("What was written so far, and at last all of it", CONTENT.size.toLong(), seen.last())
            assertEquals(seen.sorted().distinct(), seen)
            picked.awaitClosed()
        }
        assertEquals(0L, (write(Picked(ByteArray(0)), saidSize = 0) as PickedFileWritten.Kept).file.size)
    }

    /** The user would delete the original, and the rest of it would be lost. */
    @Test
    fun aFileThatEndsBeforeItsProviderSaidIsNotAdded() {
        assertRefused(PickedFileProblem.INCOMPLETE, write(Picked(CONTENT), saidSize = CONTENT.size + 1L))
        assertRefused(PickedFileProblem.INCOMPLETE, write(Picked(ByteArray(0)), saidSize = 1))
    }

    @Test
    fun theLargestFileIsTakenAndOneByteMoreIsNot() {
        val small = writerWith(records, mostBytes = CONTENT.size.toLong())
        assertRefused(PickedFileProblem.TOO_LARGE, write(Picked(CONTENT + 1), writer = small))
        assertEquals(CONTENT.size.toLong(), (write(Picked(CONTENT), CONTENT.size.toLong(), small) as PickedFileWritten.Kept).file.size)
    }

    @Test
    fun aFileThatIsSaidToBeTooLargeIsNotOpened() {
        val picked = Picked(CONTENT)
        assertRefused(PickedFileProblem.TOO_LARGE, write(picked, saidSize = MOST + 1))
        assertFalse(picked.opened)
    }

    @Test
    fun aProviderThatNeverEndsIsStoppedAtTheLimit() {
        val endless = Picked { Endless() }
        assertRefused(PickedFileProblem.TOO_LARGE, write(endless, writer = writerWith(records, mostBytes = 3_000_000)))
        endless.awaitClosed()
    }

    @Test
    fun aFileThatWouldTakeTheLastFreeRoomIsNotOpened() {
        val picked = Picked(CONTENT)
        freeRoom = { KEEP_FREE + StreamLength.of(CONTENT.size.toLong()) - 1 }
        assertRefused(PickedFileProblem.NO_ROOM, write(picked, CONTENT.size.toLong()))
        freeRoom = { KEEP_FREE - 1 }
        assertRefused(PickedFileProblem.NO_ROOM, write(picked))
        // Android gives no free room also when it cannot tell.
        freeRoom = { 0 }
        assertRefused(PickedFileProblem.NO_ROOM, write(picked, saidSize = 1))
        assertFalse(picked.opened)

        freeRoom = { KEEP_FREE + StreamLength.of(CONTENT.size.toLong()) }
        assertTrue(write(picked, CONTENT.size.toLong()) is PickedFileWritten.Kept)
    }

    /** Another app can fill the phone meanwhile, and a provider can say a wrong size or none. */
    @Test
    fun theFreeRoomIsLookedAtAgainWhileAFileIsWritten() {
        var looks = 0
        freeRoom = { if (looks++ < 3) KEEP_FREE + 100 else KEEP_FREE - 1 }
        var last = 0L

        val written = runBlocking { writer.write(Picked { Endless() }, null, stop) { last = it } }

        assertRefused(PickedFileProblem.NO_ROOM, written)
        assertEquals("Before the file, when its turn comes, and after each 64 MiB", 4, looks)
        assertTrue("It stopped at $last", last in 127L * MIB..128L * MIB)
    }

    /** The one before it took the room that it saw while it waited. */
    @Test
    fun aFileLooksAtTheFreeRoomAgainWhenItsTurnComes() = runBlocking {
        val free = AtomicLong(KEEP_FREE + StreamLength.of(CONTENT.size.toLong()))
        freeRoom = free::get
        val held = Held(CONTENT)
        val first = async(Dispatchers.IO) { writer.write(Picked { held }, CONTENT.size.toLong(), stop) }
        held.awaitRead()
        val looked = CountDownLatch(1)
        freeRoom = { free.get().also { looked.countDown() } }
        val waits = Picked(CONTENT)
        val second = async(Dispatchers.IO) { writer.write(waits, CONTENT.size.toLong(), CancellationSignal()) }
        assertTrue(looked.await(30, TimeUnit.SECONDS))

        free.set(KEEP_FREE)
        held.goOn()

        val kept = (first.await() as PickedFileWritten.Kept).file
        assertEquals(PickedFileProblem.NO_ROOM, (second.await() as? PickedFileWritten.Refused)?.problem)
        assertFalse(waits.opened)
        assertEquals("Nothing of the second is left", listOf(kept.id), records.held.keys.toList())
        assertEquals(1, records.store.list()?.size)
    }

    /** The room went to the one before it. But the user no longer wants it, so that is no news. */
    @Test
    fun aFileThatIsStoppedWhileItWaitsBehindAnotherIsStopped() = runBlocking {
        val held = Held(CONTENT)
        val first = async(Dispatchers.IO) { writer.write(Picked { held }, null, stop) }
        held.awaitRead()
        val looked = CountDownLatch(1)
        freeRoom = { (2 * KEEP_FREE).also { looked.countDown() } }
        val waits = Picked(CONTENT)
        val stopOfTheSecond = CancellationSignal()
        val second = async(Dispatchers.IO) { writer.write(waits, null, stopOfTheSecond) }
        assertTrue(looked.await(30, TimeUnit.SECONDS))

        freeRoom = { 0 }
        stopOfTheSecond.cancel()
        held.goOn()

        assertTrue(first.await() is PickedFileWritten.Kept)
        assertSame(PickedFileWritten.Stopped, second.await())
        assertFalse(waits.opened)
        assertEquals(1, records.store.list()?.size)
    }

    /** The app looks into the whole file before it is kept, when its provider is no longer needed. */
    @Test
    fun aFileIsLookedIntoOnceItIsWhole() {
        val picked = Picked(CONTENT)
        var looked = ByteArray(0)
        val written = runBlocking {
            writer.write(
                picked,
                null,
                stop,
                look = { new ->
                    picked.awaitClosed()
                    looked = ByteArray(CONTENT.size).also { bytes -> new.open().use { it.readAt(0, bytes, 0, bytes.size) } }
                },
            )
        }
        assertArrayEquals(CONTENT, looked)
        assertArrayEquals(CONTENT, read((written as PickedFileWritten.Kept).file))
    }

    @Test
    fun aFileThatTheLookDoesNotWantLeavesNothing() {
        val thrown = assertThrows(IllegalStateException::class.java) {
            runBlocking { writer.write(Picked(CONTENT), null, stop, look = { error("It is here already") }) }
        }
        assertEquals("It is here already", thrown.message)
        assertNothingIsLeft()
    }

    /** A file that came short is not looked into, and a **Stop** during the look ends the file. */
    @Test
    fun onlyAWholeFileThatIsStillWantedIsKept() {
        fun writeWith(saidSize: Long?, look: suspend (NewContent) -> Unit) = runBlocking { writer.write(Picked(CONTENT), saidSize, stop, look) }
        assertRefused(PickedFileProblem.INCOMPLETE, writeWith(saidSize = CONTENT.size + 1L) { error("It was looked into") })
        assertSame(PickedFileWritten.Stopped, writeWith(saidSize = null) { stop.cancel() })
        assertNothingIsLeft()
    }

    @Test
    fun aProviderThatFailsInAnyWayLeavesNothing() {
        val failures = listOf(IOException("The network went"), SecurityException("The grant went"), IllegalStateException("The provider has a fault"))
        failures.forEach { failure ->
            assertRefused(PickedFileProblem.NOT_READ, write(Picked { throw failure }), "At the opening: $failure")
            val failing = Picked { Failing(after = 200_000, failure) }
            assertRefused(PickedFileProblem.NOT_READ, write(failing), "In the middle: $failure")
            failing.awaitClosed()
        }
    }

    /** Whether all of it came was known by then. On the provider's thread, a failure that nobody catches would end the app. */
    @Test
    fun aFileWhoseProviderFailsAsItIsClosedIsAdded() {
        val uncaught = ConcurrentLinkedQueue<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> uncaught += failure }
        try {
            listOf(IllegalStateException("The provider has a fault"), IOException("The file is gone")).forEach { failure ->
                val closing = CompletableFuture<Thread>()
                val picked = Picked(closing = { closing.complete(Thread.currentThread()).also { throw failure } }) { ByteArrayInputStream(CONTENT) }
                assertArrayEquals(CONTENT, read((write(picked) as PickedFileWritten.Kept).file))
                val thread = closing.get(30, TimeUnit.SECONDS).apply { join(30_000) }
                assertFalse("The thread of the provider ends", thread.isAlive)
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        assertEquals(emptyList<Throwable>(), uncaught.toList())
    }

    /** A storage app can also keep the one waiting that closes its file, for ever. */
    @Test
    fun nothingWaitsForAFileThatNeverEndsItsClosing() {
        val never = CountDownLatch(1)
        fun withinTheLimit(work: () -> Unit) = CompletableFuture.runAsync(work).get(30, TimeUnit.SECONDS)

        val held = Held(CONTENT, closingEndsARead = false)
        val stopped = Picked(closing = never::await) { held }
        withinTheLimit { assertStopped(stopped, CancellationSignal()) { held.awaitRead() } }
        stopped.awaitClosed()

        val whole = Picked(closing = never::await) { ByteArrayInputStream(CONTENT) }
        withinTheLimit { assertArrayEquals(CONTENT, read((write(whole) as PickedFileWritten.Kept).file)) }
        whole.awaitClosed()
        held.goOn()
        never.countDown()
    }

    @Test
    fun aPhoneThatCannotStoreTheFileSaysSo() {
        val blocked = TestRecords().apply { store.folder.writeBytes(byteArrayOf(1)) }

        val written = write(Picked(CONTENT), writer = writerWith(blocked))

        assertEquals(PickedFileProblem.NOT_STORED, (written as PickedFileWritten.Refused).problem)
        assertFalse(blocked.hasNewFiles())
    }

    @Test
    fun keysThatCannotBeUsedSaySo() {
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        keys.phoneLocked = true
        val picked = Picked(CONTENT)
        assertRefused(PickedFileProblem.KEYS_NOT_USABLE, write(picked))
        assertFalse(picked.opened)
    }

    @Test
    fun aFileWaitsWhileTheAppMayNotUseItsKeys() = runBlocking {
        usable.value = false
        val picked = Picked(CONTENT)
        val writing = async(Dispatchers.IO) { writer.write(picked, null, stop) }
        delay(100)
        assertFalse(writing.isCompleted)
        assertFalse(picked.opened)
        assertNothingIsLeft()

        usable.value = true

        assertArrayEquals(CONTENT, read((writing.await() as PickedFileWritten.Kept).file))
    }

    /** Its turn can come late, such as after the move of the file keys. */
    @Test
    fun aFileWhoseAppLocksBeforeItsTurnWaitsForTheKeysAgain() = runBlocking {
        val looked = CountDownLatch(1)
        freeRoom = { (2 * KEEP_FREE).also { looked.countDown() } }
        fileKeys.lock()
        val picked = Picked(CONTENT)
        val writing = async(Dispatchers.IO) { writer.write(picked, null, stop) }
        looked.await()
        usable.value = false
        fileKeys.unlock()
        delay(100)
        assertFalse(writing.isCompleted)
        assertFalse(picked.opened)

        usable.value = true

        assertArrayEquals(CONTENT, read((writing.await() as PickedFileWritten.Kept).file))
    }

    @Test
    fun aFileThatIsBeingWrittenIsFinishedIfTheAppLocksOrItsCallerGoes() = runBlocking {
        val held = Held(CONTENT)
        val writing = async(Dispatchers.IO) { writer.write(Picked { held }, null, stop) }
        held.awaitRead()
        usable.value = false
        writing.cancel()
        held.goOn()
        writing.cancelAndJoin()

        usable.value = true
        assertArrayEquals(CONTENT, read(records.held.values.single()))
    }

    @Test
    fun aStopBeforeTheFileOpensNothing() {
        stop.cancel()
        val picked = Picked(CONTENT)
        assertSame(PickedFileWritten.Stopped, write(picked))
        assertFalse(picked.opened)
        assertNothingIsLeft()
    }

    /** Nobody has to unlock the app to stop a file that waits for it, at first or again ([aFileWhoseAppLocksBeforeItsTurnWaitsForTheKeysAgain]). */
    @Test
    fun aStopEndsTheWaitForTheKeys() = runBlocking {
        usable.value = false
        val picked = Picked(CONTENT)
        val writing = async(Dispatchers.IO) { writer.write(picked, null, stop) }
        delay(100)
        assertFalse(writing.isCompleted)

        stop.cancel()

        assertSame(PickedFileWritten.Stopped, withTimeout(30_000) { writing.await() })
        val later = async(Dispatchers.IO) { writer.write(picked, null, stop) }
        assertSame("Stopped before it began", PickedFileWritten.Stopped, withTimeout(30_000) { later.await() })
        assertFalse(picked.opened)
        assertNothingIsLeft()
    }

    /** A provider can keep the app waiting for ever: for the file, or for its next bytes. */
    @Test
    fun aStopEndsTheWaitForAProvider() {
        val opening = CountDownLatch(1)
        val waitsToOpen = Picked { stop ->
            val stopped = CountDownLatch(1)
            stop.setOnCancelListener { stopped.countDown() }
            opening.countDown()
            stopped.await()
            throw OperationCanceledException()
        }
        assertStopped(waitsToOpen, CancellationSignal()) { opening.await() }

        val held = Held(CONTENT)
        val waitsToRead = Picked { held }
        assertStopped(waitsToRead, CancellationSignal()) { held.awaitRead() }
        waitsToRead.awaitClosed()
    }

    /** Most storage apps do not listen: one fetches the whole file before it opens it, one waits for a network that is gone. */
    @Test
    fun aStopDoesNotWaitForAProviderThatDoesNotListen() {
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val opensLate = Picked {
            asked.countDown()
            answer.await()
            ByteArrayInputStream(CONTENT)
        }
        assertStopped(opensLate, CancellationSignal()) { asked.await() }

        val held = Held(CONTENT, closingEndsARead = false)
        val readsLate = Picked { held }
        assertStopped(readsLate, CancellationSignal()) { held.awaitRead() }

        assertEquals("The next file does not wait for them", CONTENT.size.toLong(), (write(Picked(CONTENT)) as PickedFileWritten.Kept).file.size)
        answer.countDown()
        held.goOn()
        opensLate.awaitClosed()
        readsLate.awaitClosed()
    }

    @Test
    fun aStopDoesNotWaitForWhatAProviderSaysOfAFile() = runBlocking {
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val silent = object : PickedFile {
            override fun facts(stop: CancellationSignal): PickedFacts {
                asked.countDown()
                answer.await()
                return PickedFacts(name = "Late.pdf")
            }

            override fun open(stop: CancellationSignal): InputStream = error("Not asked for")
        }
        val facts = async(Dispatchers.IO) { writer.facts(silent, stop) }
        asked.await()
        stop.cancel()
        assertNull(facts.await().name)
        answer.countDown()

        assertEquals("With no stop", "Late.pdf", writer.facts(silent, CancellationSignal()).name)
    }

    private fun assertStopped(picked: PickedFile, stop: CancellationSignal, started: () -> Unit) = runBlocking {
        val writing = async(Dispatchers.IO) { writer.write(picked, null, stop) }
        started()
        stop.cancel()
        assertSame(PickedFileWritten.Stopped, writing.await())
        assertNothingIsLeft()
    }

    @Test
    fun aStopBetweenTwoReadsLeavesNothing() {
        val picked = Picked { Endless() }
        val written = runBlocking { writer.write(picked, null, stop) { if (it > 500_000) stop.cancel() } }
        assertSame(PickedFileWritten.Stopped, written)
        picked.awaitClosed()
        assertNothingIsLeft()
    }

    /** The last moment: all of it came, and the user pressed **Stop** as it ended. */
    @Test
    fun aStopAsTheLastBytesComeLeavesNothing() {
        val written = runBlocking { writer.write(Picked(CONTENT), null, stop) { if (it == CONTENT.size.toLong()) stop.cancel() } }
        assertSame(PickedFileWritten.Stopped, written)
        assertNothingIsLeft()
    }

    /** An app looks at the free room before its first file, so before there is a folder for them: of that one Android would say 0. */
    @Test
    fun theFreeRoomIsThatOfTheStorageOfTheStreams() {
        assertFalse(records.store.folder.exists())
        val free = checkNotNull(records.store.folder.parentFile).usableSpace
        fun keeping(keepFree: Long) = PickedFileWriter(records, keys.crypto.files, usable, fileKeys, Dispatchers.IO, MOST, keepFree)

        assertRefused(PickedFileProblem.NO_ROOM, write(Picked(CONTENT), writer = keeping(free * 2)))
        assertTrue(write(Picked(CONTENT), writer = keeping(free / 2)) is PickedFileWritten.Kept)
    }

    /** A file that [give] opens, and what became of it. [closing] is what its provider does as it is closed. */
    private class Picked(private val closing: () -> Unit = {}, private val give: (CancellationSignal) -> InputStream) : PickedFile {
        constructor(content: ByteArray) : this(give = { ByteArrayInputStream(content) })

        @Volatile
        var opened = false
            private set

        private val closed = CountDownLatch(1)

        /** It is closed on the provider's thread, which nobody waits for. */
        fun awaitClosed() = assertTrue("It was never closed", closed.await(30, TimeUnit.SECONDS))

        override fun facts(stop: CancellationSignal) = error("The size was asked for before")

        override fun open(stop: CancellationSignal): InputStream {
            opened = true
            val input = give(stop)
            return object : InputStream() {
                override fun read(): Int = error("One byte at a time is slow")

                override fun read(target: ByteArray, offset: Int, length: Int): Int = input.read(target, offset, length)

                override fun close() {
                    closed.countDown()
                    input.close()
                    closing()
                }
            }
        }
    }

    private class Endless : InputStream() {
        override fun read(): Int = 1

        override fun read(target: ByteArray, offset: Int, length: Int): Int = length
    }

    /** Gives some bytes, and then [failure]. */
    private class Failing(private val after: Int, private val failure: Exception) : InputStream() {
        private var given = 0

        override fun read(): Int = throw failure

        override fun read(target: ByteArray, offset: Int, length: Int): Int = if (given >= after) throw failure else length.also { given += it }
    }

    /** Gives its first byte, and keeps the reader of the next waiting until [goOn], or until it is closed, as a pipe does. */
    private class Held(content: ByteArray, private val closingEndsARead: Boolean = true) : InputStream() {
        private val bytes = ByteArrayInputStream(content)
        private val reading = CountDownLatch(1)
        private val going = CountDownLatch(1)
        private var first = true

        @Volatile
        private var isClosed = false

        fun awaitRead() = assertTrue(reading.await(30, TimeUnit.SECONDS))

        fun goOn() = going.countDown()

        override fun read(): Int = error("One byte at a time is slow")

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (first) {
                first = false
                return bytes.read(target, offset, 1)
            }
            reading.countDown()
            // For ever, if nobody ends it.
            going.await()
            if (isClosed) throw IOException("Closed")
            return bytes.read(target, offset, length)
        }

        override fun close() {
            isClosed = true
            if (closingEndsARead) going.countDown()
        }
    }

    private companion object {
        const val MIB = 1_048_576L
        const val MOST = 4_000_000_000L
        const val KEEP_FREE = 500_000_000L
        val CONTENT = ByteArray(1_500_000) { (it % 251).toByte() }
    }
}
