package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.NoSuchFileException
import java.nio.file.StandardOpenOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A file that is read from any place, as a player and the reader of a PDF
 * do, with real keys. `SeekableStreamTest` of `core/crypto` shows that each
 * place gives the same bytes as a read from the start, and what is refused.
 */
@RunWith(RobolectricTestRunner::class)
class OpenPlacesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val keys by lazy { SoftwareKeysApp(File(temporary.newFolder(), "shk-keys"), AppName.of("test")) }
    private val records by lazy { TestRecords() }
    private val usable = MutableStateFlow(true)
    private val reader by lazy { StreamReader(records, keys.crypto, usable, Dispatchers.IO) }

    private val file by lazy {
        val written = runBlocking { NewFileWriter(records, keys.crypto.files, usable, Mutex()).write { it.write(CONTENT) } }
        (written as FileWritten.Kept).file.also(records::save)
    }
    private val stream by lazy { records.store.stream(file.id) }

    private fun open(): OpenPlaces = runBlocking { reader.openAtAnyPlace(file.id, file.size) }

    private fun state(): FileState = runBlocking { reader.stateOf(file.id, file.size) }

    private fun OpenPlaces.bytesAt(position: Int, length: Int): ByteArray {
        val target = ByteArray(length)
        return target.copyOf(readAt(position.toLong(), target, 0, length).coerceAtLeast(0))
    }

    private fun part(from: Int, length: Int) = CONTENT.copyOfRange(from, minOf(from + length, CONTENT.size))

    private fun damageTheMiddle() = stream.writeBytes(stream.readBytes().also { it[MIDDLE] = (it[MIDDLE] + 1).toByte() })

    @Test
    fun eachPlaceGivesItsBytesInAnyOrder() {
        open().use { places ->
            assertEquals(file.size, places.size)
            for (position in listOf(CONTENT.size - 10, MIDDLE, 0, FIRST_SEGMENT - 5, 1_234_567, FIRST_SEGMENT, 3)) {
                assertArrayEquals("From $position, over the edge of two segments too", part(position, 5_000), places.bytesAt(position, 5_000))
            }
            val target = ByteArray(6) { 9 }
            assertEquals(2, places.readAt(7, target, offset = 3, length = 2))
            assertArrayEquals(byteArrayOf(9, 9, 9, CONTENT[7], CONTENT[8], 9), target)
            assertEquals("Nothing was asked for", 0, places.readAt(7, target, 0, 0))
            assertEquals("At the end", -1, places.readAt(file.size, target, 0, 6))
            assertEquals("After the end", -1, places.readAt(file.size + 100, target, 0, 6))
        }
    }

    /** What comes before the damage plays. What comes after it is read too, if the player jumps there. */
    @Test
    fun aDamagedPlaceIsRefusedAndTheRestIsRead() {
        damageTheMiddle()
        assertEquals("Its length says nothing of it", FileState.READY, state())
        val places = open()

        assertEquals("As much as there is before the damage", 100, places.bytesAt(FIRST_SEGMENT - 100, 5_000).size)
        assertEquals("A read before the damage met it", FileState.DAMAGED, state())
        assertThrows(BlobException::class.java) { places.bytesAt(FIRST_SEGMENT, 10) }
        assertThrows(BlobException::class.java) { places.bytesAt(MIDDLE, 10) }
        assertArrayEquals(part(CONTENT.size - 500, 500), places.bytesAt(CONTENT.size - 500, 500))
    }

    @Test
    fun damageThatAReadMeetsStaysUntilAnotherStreamMovesIn() {
        val whole = stream.readBytes()
        damageTheMiddle()
        val before = open()
        stream.delete()
        stream.writeBytes(whole)
        reader.streamMovedIn(file.id)

        assertThrows("It still reads the stream of before", BlobException::class.java) { before.bytesAt(MIDDLE, 10) }
        assertEquals("That says nothing of the new one", FileState.READY, state())
        assertArrayEquals(part(MIDDLE, 10), open().bytesAt(MIDDLE, 10))

        damageTheMiddle()
        assertThrows(BlobException::class.java) { open().bytesAt(MIDDLE, 10) }
        assertEquals(FileState.DAMAGED, state())
    }

    /** A cut video would otherwise show as one that ends early. */
    @Test
    fun aStreamOfAnotherLengthDoesNotOpenAndIsDamaged() {
        val opened = Channels()
        val whole = stream.readBytes()
        listOf(whole.copyOf(whole.size - 1), whole.copyOf(whole.size + 1)).forEach { changed ->
            stream.writeBytes(changed)
            assertThrows(BlobException::class.java) { runBlocking { reader.openAtAnyPlace(file.id, file.size, opened::open) } }
            assertFalse("Nothing stays open", opened.last.isOpen)
            assertEquals(FileState.DAMAGED, state())
        }
    }

    /** As with the first bytes of a stream: its length says nothing of them. */
    @Test
    fun aStreamWhoseStartIsDamagedDoesNotOpenAndIsDamaged() {
        stream.writeBytes(stream.readBytes().also { it[0] = (it[0] + 1).toByte() })
        assertEquals(FileState.READY, state())
        assertThrows(BlobException::class.java) { open() }
        assertEquals(FileState.DAMAGED, state())
    }

    /** A storage that fails for a moment is no damage: the file must not say that it is lost. */
    @Test
    fun aReadThatTheStorageFailsIsNoDamageAndCanBeTriedAgain() {
        val opened = Channels()
        opened.fails = true
        val refused = assertThrows(IOException::class.java) { runBlocking { reader.openAtAnyPlace(file.id, file.size, opened::open) } }
        assertFalse("$refused", refused is BlobException)
        assertFalse("Nothing stays open", opened.last.isOpen)

        opened.fails = false
        val places = runBlocking { reader.openAtAnyPlace(file.id, file.size, opened::open) }
        opened.fails = true
        val failed = assertThrows(IOException::class.java) { places.bytesAt(MIDDLE, 10) }
        assertFalse("$failed", failed is BlobException)
        assertEquals(FileState.READY, state())

        opened.fails = false
        assertArrayEquals(part(MIDDLE, 10), places.bytesAt(MIDDLE, 10))
    }

    @Test
    fun aFileThatIsGoneDoesNotOpen() {
        stream.delete()
        assertThrows(NoSuchFileException::class.java) { open() }
        records.saved -= file.id
        assertThrows(FileNotFoundException::class.java) { open() }
    }

    /** A video goes on after the app locked and opened again: the file key was opened before, as for a copy. A new one waits. */
    @Test
    fun aFileOpensOnlyWhileTheAppMayUseItsKeys() = runBlocking {
        file
        usable.value = false
        val opening = async(Dispatchers.IO) { reader.openAtAnyPlace(file.id, file.size) }
        delay(100)
        assertFalse(opening.isCompleted)

        usable.value = true

        assertArrayEquals(part(MIDDLE, 10), opening.await().use { it.bytesAt(MIDDLE, 10) })
    }

    @Test
    fun severalThreadsReadOneFile() = runBlocking {
        open().use { places ->
            List(8) { thread ->
                async(Dispatchers.IO) {
                    repeat(40) { round ->
                        val position = (thread * 7_919 + round * 104_729) % CONTENT.size
                        assertArrayEquals("From $position", part(position, 3_000), places.bytesAt(position, 3_000))
                    }
                }
            }.awaitAll()
        }
        Unit
    }

    @Test
    fun aClosedFileGivesNothingAndClosesItsStream() {
        val opened = Channels()
        val places = runBlocking { reader.openAtAnyPlace(file.id, file.size, opened::open) }
        places.bytesAt(0, 10)
        assertTrue(opened.last.isOpen)
        places.close()
        assertFalse(opened.last.isOpen)
        assertThrows(ClosedChannelException::class.java) { places.bytesAt(0, 10) }
        assertEquals(FileState.READY, state())
    }

    /** The user closes a video while it loads. */
    @Test
    fun aFileThatIsClosedWhileItIsReadIsNotDamaged() = runBlocking {
        val opened = Channels()
        val places = reader.openAtAnyPlace(file.id, file.size, opened::open)
        opened.hold = CountDownLatch(1)
        val reading = async(Dispatchers.IO) { runCatching { places.bytesAt(MIDDLE, 10) }.exceptionOrNull() }
        opened.awaitHeld()
        places.close()
        opened.hold?.countDown()

        val failed = reading.await()
        assertTrue("$failed", failed is IOException && failed !is BlobException)
        assertEquals(FileState.READY, state())
    }

    /** The caller never gets such a file, so it cannot close it. */
    @Test
    fun aFileWhoseCallerGoesWhileItOpensIsClosed() = runBlocking {
        val opened = Channels().apply { hold = CountDownLatch(1) }
        val opening = async(Dispatchers.IO) { reader.openAtAnyPlace(file.id, file.size, opened::open) }
        opened.awaitHeld()
        opening.cancel()
        opened.hold?.countDown()
        opening.join()

        assertFalse(opened.last.isOpen)
    }

    /** Opens stream files, keeps the last one for a test to look at, and fails their reads on demand. */
    private class Channels {
        lateinit var last: SeekableByteChannel
            private set

        @Volatile
        var fails = false

        /** Every read waits for it. */
        @Volatile
        var hold: CountDownLatch? = null

        private val held = CountDownLatch(1)

        fun awaitHeld() = assertTrue(held.await(30, TimeUnit.SECONDS))

        fun open(file: File): SeekableByteChannel {
            val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
            last = object : SeekableByteChannel by channel {
                override fun read(target: ByteBuffer): Int {
                    hold?.let {
                        held.countDown()
                        it.await()
                    }
                    return if (fails) throw IOException("The storage failed") else channel.read(target)
                }
            }
            return last
        }
    }

    private companion object {
        /** The plaintext bytes of the first segment of a stream: the later ones hold 40 bytes more. */
        const val FIRST_SEGMENT = 1_048_520

        /** A place in the second of three segments, in the file and in its stream. */
        const val MIDDLE = 1_500_000
        val CONTENT = ByteArray(2_500_000) { (it % 251).toByte() }
    }
}
