package app.shkriuss.feature.drive

import android.content.SharedPreferences
import android.os.CancellationSignal
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFile
import app.shkriuss.core.photos.files.PickedFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.feature.drive.data.FileHead
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The adding of picked files with real keys, and its line (docs/apps/drive/spec.md,
 * "Adding files" and "The line of adding"). The user may delete the
 * originals once Drive says that they were added.
 */
@RunWith(RobolectricTestRunner::class)
class DriveAddsTest {
    private val drive = TestDrive()
    private val keys = SoftwareKeysApp(File(context.filesDir, "keys"), DriveServices.APP_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isUsable = MutableStateFlow(true)

    /** False: the phone refuses each write of the phone-only file. */
    @Volatile
    private var phoneStores = true
    private val preferences = context.getSharedPreferences(DriveOnPhone.FILE, 0)
    private val phone = DriveOnPhone(object : SharedPreferences by preferences {
        override fun edit(): SharedPreferences.Editor {
            val editor = preferences.edit()
            return object : SharedPreferences.Editor by editor {
                override fun putInt(key: String?, value: Int) = also { editor.putInt(key, value) }

                override fun commit(): Boolean = phoneStores && editor.commit()
            }
        }
    })

    private val told = CopyOnWriteArrayList<Int>()
    private val ends = CopyOnWriteArrayList<Adding?>()
    private val waits = CopyOnWriteArrayList<Long>()
    private val adds: DriveAdds = addsNow()

    /** Another run of Drive on the same phone. */
    private fun addsNow(mostBytes: Long = 1_000, work: CoroutineContext = Dispatchers.IO): DriveAdds {
        val files = drive.repository.files
        var self: DriveAdds? = null
        return DriveAdds(
            drive.repository,
            PickedFileWriter(files, keys.crypto.files, isUsable, Mutex(), Dispatchers.IO, mostBytes, keepFree = 0),
            phone,
            isUsable,
            scope,
            work,
            PickedNames(noName = { "File" }, typeOfEnding = { ending -> "text/plain".takeIf { ending == "txt" } }),
            allAdded = { told += it },
            ended = { ends += self?.state?.value },
            wait = { waits += it },
        ).also { self = it }
    }

    @After
    fun close() {
        scope.end()
        drive.close()
    }

    private fun DriveAdds.pick(files: List<PickedFile>, folderId: String) = add(FilesPicked(files), folderId)

    private fun DriveAdds.awaitEnd(): Adding? {
        eventually({ "${state.value}" }) { !isBusy }
        return state.value
    }

    private fun assertNothingIsLeft() {
        assertFalse(drive.repository.files.hasNewFiles())
        assertEquals("One stream for each file", drive.repository.folder(FIRST_LEVEL).now()?.files?.size, drive.streams().size)
    }

    /** A file whose read waits until [goOn]. */
    private class Held(name: String = "held.pdf") : PickedFile {
        private val facts = PickedFacts(name = name, size = 5)
        private val reading = CountDownLatch(1)
        private val going = CountDownLatch(1)

        fun awaitRead() = assertTrue(reading.await(30, TimeUnit.SECONDS))

        fun goOn() = going.countDown()

        override fun facts(stop: CancellationSignal): PickedFacts = facts

        override fun open(stop: CancellationSignal): InputStream {
            reading.countDown()
            check(going.await(60, TimeUnit.SECONDS))
            return ByteArrayInputStream(ByteArray(5))
        }
    }

    @Test
    fun theFilesAreAddedInTheirOrderAndTheLineGoes() {
        val trips = drive.folder("Trips")
        drive.clock.stepEachRead = 1
        adds.pick(listOf(Picked("b.pdf", byteArrayOf(1, 2, 3)), Picked("a.pdf"), Picked("B.PDF")), trips)
        assertNull(adds.awaitEnd())
        eventually { told == listOf(3) }

        val files = checkNotNull(drive.repository.folder(trips).now()).files.sortedBy { it.createdAt }
        assertEquals(listOf("b.pdf", "a.pdf", "B (2).PDF"), files.map { it.name })
        val reader = StreamReader(drive.repository.files, keys.crypto, isUsable, Dispatchers.IO)
        assertArrayEquals(byteArrayOf(1, 2, 3), runBlocking { reader.open(files.first().id).use { it.readBytes() } })
        assertEquals(1, drive.cuts)
        eventually { phone.adding() == 0 && ends.size == 1 }
        assertFalse(drive.repository.files.hasNewFiles())
    }

    @Test
    fun whatThePickerSaysBecomesTheRecord() {
        fun add(facts: PickedFacts): FileHead {
            val before = drive.repository.folder(FIRST_LEVEL).now()!!.files.map { it.id }
            adds.pick(listOf(Picked(facts)), FIRST_LEVEL)
            adds.awaitEnd()
            return drive.repository.folder(FIRST_LEVEL).now()!!.files.single { it.id !in before }
        }
        add(PickedFacts(" a/b.txt", "Image/PNG", 5, 1_234)).let { assertEquals(listOf("a_b.txt", "image/png", 5L, 1_234L), listOf(it.name, it.mimeType, it.size, it.modifiedAt)) }
        add(PickedFacts("c.txt", "application/octet-stream", null, 0)).let { assertEquals(listOf("c.txt", "text/plain", 5L, null), listOf(it.name, it.mimeType, it.size, it.modifiedAt)) }
        add(PickedFacts(modifiedAt = RecordTimes.LAST_MILLIS + 1)).let { assertEquals(listOf("File", DriveTypes.ANY, null), listOf(it.name, it.mimeType, it.modifiedAt)) }
        assertNull(add(PickedFacts("d", modifiedAt = -1)).modifiedAt)
    }

    @Test
    fun theLineSaysWhereItIs() {
        val held = Held("second.pdf")
        adds.pick(listOf(Picked("first.pdf"), held, Picked("third.pdf")), FIRST_LEVEL)
        held.awaitRead()
        val line = checkNotNull(adds.state.value)
        assertEquals(listOf(3, 1), listOf(line.asked, line.added))
        assertEquals(FileBeingAdded(number = 2, name = "second.pdf", size = 5, written = 0), line.now)
        assertEquals("Kept before the first file", 3, phone.adding())
        adds.close()
        assertEquals("There is no Close yet", line, adds.state.value)
        held.goOn()
        assertNull(adds.awaitEnd())
    }

    @Test
    fun anotherPickWaitsBehindTheFirst() {
        val held = Held("1.pdf")
        drive.clock.stepEachRead = 1
        adds.pick(listOf(held, Picked("2.pdf")), FIRST_LEVEL)
        held.awaitRead()
        adds.pick(listOf(Picked("3.pdf")), FIRST_LEVEL)
        assertEquals(3, adds.state.value?.asked)
        eventually({ "If Drive stops now, two more are missing" }) { phone.adding() == 3 }
        held.goOn()
        assertNull(adds.awaitEnd())
        eventually { told == listOf(3) }
        assertEquals(listOf("1.pdf", "2.pdf", "3.pdf"), drive.repository.folder(FIRST_LEVEL).now()!!.files.sortedBy { it.createdAt }.map { it.name })
    }

    /** It comes after the last file, while the phone makes sure that the files of the first are stored. */
    @Test
    fun aPickThatComesDuringTheFlushIsAddedToo() {
        val flushing = CountDownLatch(1)
        val going = CountDownLatch(1)
        drive.isCut = {
            flushing.countDown()
            going.await(60, TimeUnit.SECONDS)
        }
        adds.pick(listOf(Picked("1.pdf")), FIRST_LEVEL)
        assertTrue(flushing.await(30, TimeUnit.SECONDS))
        assertEquals("Adding 1 of 1", listOf(1, 1), adds.state.value?.let { listOf(it.now?.number, it.asked) })
        adds.pick(listOf(Picked("2.pdf")), FIRST_LEVEL)
        going.countDown()
        assertNull(adds.awaitEnd())
        eventually { told == listOf(2) }
        assertEquals(listOf("1.pdf", "2.pdf"), drive.names())
        assertEquals("Each flushed before the line goes", 2, drive.cuts)
    }

    @Test
    fun theLineSaysThatAPickHadTooManyFiles() {
        isUsable.value = false
        adds.add(FilesPicked(listOf(Picked("a.pdf")), tooMany = 200), FIRST_LEVEL)
        assertEquals(listOf(1, 200), adds.state.value?.let { listOf(it.asked, it.tooManyPicked) })
        adds.stop()
        assertEquals(200, adds.awaitEnd()?.tooManyPicked)
    }

    @Test
    fun aFileThatIsNotAddedSaysWhyAndTheNextIsTried() {
        val picked = listOf(
            Picked("large.pdf", ByteArray(1_001)),
            Picked(PickedFacts("short.pdf", size = 6)),
            Picked(PickedFacts(), open = { throw IOException("gone") }),
            Picked("added.pdf"),
        )
        adds.pick(picked, FIRST_LEVEL)
        val line = checkNotNull(adds.awaitEnd())
        assertEquals(
            listOf(NotAdded("large.pdf", AddProblem.TOO_LARGE), NotAdded("short.pdf", AddProblem.INCOMPLETE), NotAdded("File", AddProblem.NOT_READ)),
            line.notAdded,
        )
        assertEquals(1, line.added)
        assertEquals(listOf("added.pdf"), drive.names())
        assertNothingIsLeft()
        assertEquals("Only the line says it", emptyList<Int>(), told)
        assertEquals("Until the line goes", 4, phone.adding())
        adds.close()
        assertNull(adds.state.value)
        eventually { phone.adding() == 0 }
    }

    @Test
    fun aFileThatTheDatabaseRefusesLeavesNothing() {
        drive.database.refuseWrites("file")
        adds.pick(listOf(Picked("a.pdf")), FIRST_LEVEL)
        assertEquals(listOf(NotAdded("a.pdf", AddProblem.NOT_STORED)), adds.awaitEnd()?.notAdded)
        assertNothingIsLeft()
        assertEquals("Nothing to flush", 0, drive.cuts)
    }

    @Test
    fun withTooManyFilesNoneIsRead() {
        drive.file("a.pdf")
        fillDrive()
        adds.pick(listOf(Picked(PickedFacts("more.pdf"), open = { error("It was read") })), FIRST_LEVEL)
        assertEquals(listOf(NotAdded("more.pdf", AddProblem.TOO_MANY)), adds.awaitEnd()?.notAdded)
    }

    private fun fillDrive() = drive.database.sql(
        "INSERT INTO file (id, createdAt, updatedAt, deletedAt, changeNumber, folderId, name, mimeType, size, modifiedAt, trashedAt, wrappedKey) " +
            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 49999) " +
            "SELECT 'x' || i, createdAt, updatedAt, deletedAt, 1000000 + i, folderId, name, mimeType, size, modifiedAt, trashedAt, wrappedKey FROM n, file",
    )

    @Test
    fun stopKeepsWhatWasAddedAndDropsTheRest() {
        val held = Held()
        adds.pick(listOf(Picked("first.pdf"), held, Picked("third.pdf")), FIRST_LEVEL)
        held.awaitRead()
        adds.stop()
        val line = checkNotNull(adds.awaitEnd())
        assertTrue(line.isStopped)
        assertEquals("Stopped. 1 of 3 files were added.", listOf(1, 3, 0), listOf(line.added, line.asked, line.notAdded.size))
        assertEquals(listOf("first.pdf"), drive.names())
        assertEquals("What was added is flushed after a Stop too", 1, drive.cuts)
        held.goOn()
        assertNothingIsLeft()
        assertEquals(emptyList<Int>(), told)
        adds.stop()
        assertEquals("A Stop that comes late does nothing", line, adds.state.value)
    }

    /** The whole file is there by then, and only its record is missing. */
    @Test
    fun aStopRightBeforeTheRecordDropsTheFile() {
        lateinit var stopped: DriveAdds
        // Each step of the adding comes through here, also the one after the last byte.
        val steps = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = Dispatchers.IO.dispatch(context) {
                if (drive.repository.files.hasNewFiles()) stopped.stop()
                block.run()
            }
        }
        stopped = addsNow(work = steps)
        stopped.pick(listOf(Picked("a.pdf")), FIRST_LEVEL)
        assertEquals(listOf(true, 0), stopped.awaitEnd()?.let { listOf(it.isStopped, it.added) })
        assertEquals(emptyList<String>(), drive.names())
        assertNothingIsLeft()
    }

    /** All of it is added by then, and the line says both. */
    @Test
    fun aStopDuringTheFlushTakesNothingBack() {
        val flushing = CountDownLatch(1)
        val going = CountDownLatch(1)
        drive.isCut = {
            flushing.countDown()
            going.await(60, TimeUnit.SECONDS)
        }
        adds.pick(listOf(Picked("a.pdf")), FIRST_LEVEL)
        assertTrue(flushing.await(30, TimeUnit.SECONDS))
        adds.stop()
        going.countDown()
        assertEquals(Adding(asked = 1, added = 1, isStopped = true), adds.awaitEnd())
        assertEquals(listOf("a.pdf"), drive.names())
    }

    /** What the user picks after a Stop is not what was stopped. */
    @Test
    fun aPickRightAfterAStopIsAdded() {
        val held = Held()
        adds.pick(listOf(held), FIRST_LEVEL)
        held.awaitRead()
        adds.stop()
        adds.pick(listOf(Picked("next.pdf")), FIRST_LEVEL)
        held.goOn()
        assertEquals(listOf(1, 2), adds.awaitEnd()?.let { listOf(it.added, it.asked) })
        assertEquals(listOf("next.pdf"), drive.names())
    }

    @Test
    fun theNextFileWaitsUntilDriveMayUseItsKeys() {
        isUsable.value = false
        var isAsked = false
        val picked = object : PickedFile by Picked("a.pdf") {
            override fun facts(stop: CancellationSignal): PickedFacts = PickedFacts("a.pdf").also { isAsked = true }
        }
        adds.pick(listOf(picked), FIRST_LEVEL)
        stays { adds.isBusy && !isAsked }
        assertEquals("Kept also while it waits", 1, phone.adding())
        isUsable.value = true
        assertNull(adds.awaitEnd())
        assertEquals(listOf("a.pdf"), drive.names())

        isUsable.value = false
        isAsked = false
        adds.pick(listOf(picked), FIRST_LEVEL)
        stays { adds.isBusy }
        adds.stop()
        assertEquals("A Stop ends the wait", true, adds.awaitEnd()?.isStopped)
        assertFalse("The storage app is not asked any more", isAsked)
        assertEquals(listOf("a.pdf"), drive.names())
    }

    /** Without the number nobody would hear of it if Android stopped Drive now. */
    @Test
    fun ifTheNumberCannotBeKeptNoFileIsAdded() {
        phoneStores = false
        adds.pick(listOf(Picked(PickedFacts("a.pdf"), open = { error("It was read") })), FIRST_LEVEL)
        assertEquals(listOf(NotAdded("a.pdf", AddProblem.NOT_STORED)), adds.awaitEnd()?.notAdded)
    }

    @Test
    fun afterAStopOfDriveTheLineSaysThatSomeMayBeMissing() {
        phone.keepAdding(300)
        val next = addsNow()
        runBlocking { next.lookForInterrupted() }
        assertEquals(Adding(interrupted = 300), next.state.value)

        // It stays while other files are added, and after them.
        next.pick(listOf(Picked("a.pdf")), FIRST_LEVEL)
        eventually { told == listOf(1) }
        assertEquals(Adding(interrupted = 300), next.awaitEnd())
        assertEquals(300, phone.adding())
        runBlocking { next.lookForInterrupted() }
        assertEquals("Only the first look counts", Adding(interrupted = 300), next.state.value)
        next.close()
        assertNull(next.state.value)
        eventually { phone.adding() == 0 }
        val last = addsNow()
        runBlocking { last.lookForInterrupted() }
        assertNull(last.state.value)
    }

    /** The number on the phone is that of this run by then. */
    @Test
    fun aSecondPickDoesNotTakeTheFirstForAStopOfDrive() {
        val refused = Picked("large.pdf", ByteArray(1_001))
        adds.pick(listOf(refused), FIRST_LEVEL)
        adds.awaitEnd()
        adds.pick(listOf(refused), FIRST_LEVEL)
        val line = checkNotNull(adds.awaitEnd())
        assertEquals(listOf(2, 2, 0), listOf(line.asked, line.notAdded.size, line.interrupted))
        assertEquals(2, phone.adding())
    }

    /** The user can be faster than the start of Drive. */
    @Test
    fun aPickBeforeTheLookStillHearsOfTheStop() {
        phone.keepAdding(7)
        val next = addsNow()
        next.pick(listOf(Picked("a.pdf")), FIRST_LEVEL)
        assertEquals(Adding(interrupted = 7), next.awaitEnd())
    }

    @Test
    fun aFlushThatFailsIsTriedAgainAndThenTheLineSaysIt() {
        drive.isCut = { drive.cuts == 2 }
        adds.pick(listOf(Picked("a.pdf")), FIRST_LEVEL)
        assertNull(adds.awaitEnd())
        assertEquals(listOf(1_000L), waits)

        drive.isCut = { false }
        adds.pick(listOf(Picked("b.pdf")), FIRST_LEVEL)
        val line = checkNotNull(adds.awaitEnd())
        assertTrue(line.isNotConfirmed)
        assertEquals(listOf(1_000L, 1_000L, 5_000L), waits)
        assertEquals("The snackbar would say that the originals can go", listOf(1), told)
        assertEquals(listOf("a.pdf", "b.pdf"), drive.names())
    }

    @Test
    fun whatHadToWaitGoesOnAfterEachEnd() {
        adds.pick(listOf(Picked("a.pdf")), FIRST_LEVEL)
        eventually { ends.size == 1 }
        adds.pick(listOf(Picked("large.pdf", ByteArray(1_001))), FIRST_LEVEL)
        eventually { ends.size == 2 }
        assertEquals("The line says already that it ended", false, ends.last()?.isRunning)
    }

    @Test
    fun anEmptyPickDoesNothing() {
        adds.pick(emptyList(), FIRST_LEVEL)
        assertNull(adds.state.value)
    }
}
