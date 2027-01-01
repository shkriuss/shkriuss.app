package app.shkriuss.core.photos.files

import android.app.Application
import android.content.SharedPreferences
import android.database.SQLException
import android.os.CancellationSignal
import android.os.OperationCanceledException
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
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
 * The adding of picked files with real keys, and its line ("Adding files"
 * and "The line of adding" in docs/apps/drive/spec.md). The user may delete
 * the originals once the app says that they are added, or here already.
 */
@RunWith(RobolectricTestRunner::class)
class FileAddsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftwareKeysApp(File(context.filesDir, "keys"), AppName.of("test"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isUsable = MutableStateFlow(true)
    private val fileKeys = Mutex()
    private val app = TestApp()

    /** False: the phone refuses each write of the phone-only file. */
    @Volatile
    private var phoneStores = true
    private val preferences = context.getSharedPreferences("test", 0)
    private val phone = FilesOnPhone(object : SharedPreferences by preferences {
        override fun edit(): SharedPreferences.Editor {
            val editor = preferences.edit()
            return object : SharedPreferences.Editor by editor {
                override fun putInt(key: String?, value: Int) = also { editor.putInt(key, value) }

                override fun commit(): Boolean = phoneStores && editor.commit()
            }
        }
    })

    private val told = CopyOnWriteArrayList<Pair<Int, Int>>()
    private val ends = CopyOnWriteArrayList<Adding?>()
    private val waits = CopyOnWriteArrayList<Long>()
    private val adds: FileAdds<String, Row> = addsNow()

    /** What the app stores of a file: its name, where it is, and what the look found in it. */
    private data class Row(val name: String, val place: String, val found: String? = null)

    /** An app that keeps its records in memory, in the order in which they were written. */
    private class TestApp : FilesToAdd<String, Row> {
        val records = TestRecords()
        val rows = CopyOnWriteArrayList<Pair<NewFile, Row>>()
        val names: List<String> get() = rows.map { it.second.name }

        @Volatile
        var flushes = 0

        /** What each question is answered with. */
        @Volatile
        var problem: (Row) -> AddProblem? = { null }

        @Volatile
        var looking: suspend (Row, NewContent, CancellationSignal) -> Looked<Row> = { row, _, _ -> Looked.Add(row) }

        @Volatile
        var writing: () -> Boolean = { true }

        @Volatile
        var flushing: () -> Boolean = { true }

        @Volatile
        var finishing: suspend (Row) -> Unit = {}

        override fun recordOf(facts: PickedFacts, place: String) = Row(FileNames.ofPicked(facts.name, "File"), place)

        override fun nameOf(record: Row): String = record.name

        override suspend fun problemOf(record: Row): AddProblem? = problem(record)

        override suspend fun look(record: Row, content: NewContent, stop: CancellationSignal): Looked<Row> = looking(record, content, stop)

        override suspend fun write(file: NewFile, record: Row): Boolean {
            if (!writing()) return false
            records.save(file)
            rows += file to record
            return true
        }

        override suspend fun added(file: NewFile, record: Row) = finishing(record)

        override suspend fun drop(file: NewFile) {
            records.held -= file.id
            records.store.remove(file.id)
            records.releaseFileId(file.id)
        }

        override suspend fun flush(): Boolean {
            flushes++
            return flushing()
        }
    }

    /** Another run of the app on the same phone. */
    private fun addsNow(work: CoroutineContext = Dispatchers.IO): FileAdds<String, Row> {
        var self: FileAdds<String, Row>? = null
        return FileAdds(
            app,
            PickedFileWriter(app.records, keys.crypto.files, isUsable, fileKeys, Dispatchers.IO, mostBytes = 1_000, keepFree = 0),
            phone,
            isUsable,
            scope,
            work,
            allAdded = { added, hereAlready -> told += added to hereAlready },
            ended = { ends += self?.state?.value },
            wait = { waits += it },
        ).also { self = it }
    }

    /** A write that began runs to its end, also in a scope that is over. */
    @After
    fun close() {
        val job = scope.coroutineContext.job
        runBlocking { withTimeout(30_000) { job.cancelAndJoin() } }
    }

    private fun FileAdds<String, Row>.pick(vararg files: PickedFile, place: String = "") = add(FilesPicked(files.toList()), place)

    private fun FileAdds<String, Row>.awaitEnd(): Adding? {
        eventually({ "${state.value}" }) { !isBusy }
        return state.value
    }

    private fun eventually(message: () -> String = { "It did not happen" }, condition: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end, message)
            Thread.sleep(2)
        }
    }

    /** Fails if [condition] becomes false within 300 milliseconds: for what must not happen on another thread. */
    private fun stays(condition: () -> Boolean) {
        val end = System.nanoTime() + 300_000_000
        while (System.nanoTime() < end) {
            check(condition()) { "It changed" }
            Thread.sleep(2)
        }
    }

    private fun assertNothingIsLeft() {
        assertFalse(app.records.hasNewFiles())
        assertEquals("One stream for each record", app.rows.map { it.first.id }.toSet(), app.records.store.list().orEmpty().map { it.name }.toSet())
    }

    /** A picked file with [content], of which its provider says [facts]. */
    private class Picked(
        private val facts: PickedFacts,
        private val content: ByteArray = ByteArray(5) { 1 },
        private val open: () -> InputStream = { ByteArrayInputStream(content) },
    ) : PickedFile {
        constructor(name: String, content: ByteArray = ByteArray(5) { 1 }) : this(PickedFacts(name = name, size = content.size.toLong()), content)

        override fun facts(stop: CancellationSignal): PickedFacts = facts

        override fun open(stop: CancellationSignal): InputStream = open.invoke()
    }

    /** Something that waits in the middle until [goOn]. */
    private class Gate {
        private val reached = CountDownLatch(1)
        private val going = CountDownLatch(1)

        fun hold() {
            reached.countDown()
            check(going.await(60, TimeUnit.SECONDS))
        }

        fun awaitReached() = assertTrue(reached.await(30, TimeUnit.SECONDS))

        fun goOn() = going.countDown()
    }

    /** A file whose read waits at [gate]. */
    private fun held(name: String, gate: Gate) = Picked(PickedFacts(name = name, size = 5), open = {
        gate.hold()
        ByteArrayInputStream(ByteArray(5))
    })

    @Test
    fun theFilesAreAddedInTheirOrderAndTheLineGoes() {
        adds.pick(Picked("b.pdf", byteArrayOf(1, 2, 3)), Picked("a.pdf"), Picked(PickedFacts()), place = "Trips")
        assertNull(adds.awaitEnd())
        eventually { told == listOf(3 to 0) }

        assertEquals(listOf("b.pdf", "a.pdf", "File").map { Row(it, "Trips") }, app.rows.map { it.second })
        val reader = StreamReader(app.records, keys.crypto, isUsable, Dispatchers.IO)
        assertArrayEquals(byteArrayOf(1, 2, 3), runBlocking { reader.open(app.rows.first().first.id).use { it.readBytes() } })
        assertEquals(1, app.flushes)
        eventually { phone.adding() == 0 && ends.size == 1 }
        assertNothingIsLeft()
    }

    @Test
    fun theLineSaysWhereItIs() {
        val gate = Gate()
        adds.pick(Picked("first.pdf"), held("second.pdf", gate), Picked("third.pdf"))
        gate.awaitReached()
        val line = checkNotNull(adds.state.value)
        assertEquals(Adding(asked = 3, added = 1, now = FileBeingAdded(number = 2, name = "second.pdf", size = 5, written = 0)), line)
        assertEquals("Kept before the first file", 3, phone.adding())
        adds.close()
        assertEquals("There is no Close yet", line, adds.state.value)

        val looking = Gate()
        app.looking = { row, _, _ -> Looked.Add(row).also { looking.hold() } }
        gate.goOn()
        looking.awaitReached()
        assertEquals("All of it is written", 5L, adds.state.value?.now?.written)
        looking.goOn()
        assertNull(adds.awaitEnd())
    }

    @Test
    fun anotherPickWaitsBehindTheFirst() {
        val gate = Gate()
        adds.pick(held("1.pdf", gate), Picked("2.pdf"), place = "a")
        gate.awaitReached()
        adds.pick(Picked("3.pdf"), place = "b")
        assertEquals(3, adds.state.value?.asked)
        eventually({ "If the app stops now, two more are missing" }) { phone.adding() == 3 }
        gate.goOn()
        assertNull(adds.awaitEnd())
        eventually { told == listOf(3 to 0) }
        assertEquals(listOf(Row("1.pdf", "a"), Row("2.pdf", "a"), Row("3.pdf", "b")), app.rows.map { it.second })
    }

    /** It comes after the last file, while the phone makes sure that the files of the first are stored. */
    @Test
    fun aPickThatComesDuringTheFlushIsAddedToo() {
        val gate = Gate()
        app.flushing = { true.also { gate.hold() } }
        adds.pick(Picked("1.pdf"))
        gate.awaitReached()
        assertEquals("Adding 1 of 1", listOf(1, 1), adds.state.value?.let { listOf(it.now?.number, it.asked) })
        adds.pick(Picked("2.pdf"))
        gate.goOn()
        assertNull(adds.awaitEnd())
        eventually { told == listOf(2 to 0) }
        assertEquals(listOf("1.pdf", "2.pdf"), app.names)
        assertEquals("Each flushed before the line goes", 2, app.flushes)
    }

    @Test
    fun theLineSaysThatAPickHadTooManyFiles() {
        isUsable.value = false
        adds.add(FilesPicked(listOf(Picked("a.pdf")), tooMany = 200), "")
        assertEquals(listOf(1, 200), adds.state.value?.let { listOf(it.asked, it.tooManyPicked) })
        isUsable.value = true
        assertEquals(Adding(asked = 1, added = 1, tooManyPicked = 200), adds.awaitEnd())
        assertEquals(emptyList<Pair<Int, Int>>(), told)
    }

    @Test
    fun aFileThatIsNotAddedSaysWhyAndTheNextIsTried() {
        app.problem = { row -> AddProblem.WRONG_TYPE.takeIf { row.name == "a.txt" } }
        adds.pick(
            Picked("large.pdf", ByteArray(1_001)),
            Picked(PickedFacts("short.pdf", size = 6)),
            Picked(PickedFacts(), open = { throw IOException("gone") }),
            Picked(PickedFacts("a.txt"), open = { error("It was read") }),
            Picked("added.pdf"),
        )
        val line = checkNotNull(adds.awaitEnd())
        val refused = listOf(
            NotAdded("large.pdf", AddProblem.TOO_LARGE),
            NotAdded("short.pdf", AddProblem.INCOMPLETE),
            NotAdded("File", AddProblem.NOT_READ),
            NotAdded("a.txt", AddProblem.WRONG_TYPE),
        )
        assertEquals(Adding(asked = 5, added = 1, notAdded = refused), line)
        assertEquals(listOf("added.pdf"), app.names)
        assertNothingIsLeft()
        assertEquals("Only the line says it", emptyList<Pair<Int, Int>>(), told)
        assertEquals("Until the line goes", 5, phone.adding())
        adds.close()
        assertNull(adds.state.value)
        eventually { phone.adding() == 0 }
    }

    @Test
    fun eachReasonOfTheWriterHasItsOwnWords() {
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        keys.phoneLocked = true
        adds.pick(Picked("a.pdf"))
        assertEquals(listOf(NotAdded("a.pdf", AddProblem.KEYS_NOT_USABLE)), adds.awaitEnd()?.notAdded)
        adds.close()
        keys.phoneLocked = false
        app.records.store.folder.apply { deleteRecursively() }.writeBytes(byteArrayOf(1))
        adds.pick(Picked("b.pdf"))
        assertEquals(listOf(NotAdded("b.pdf", AddProblem.NOT_STORED)), adds.awaitEnd()?.notAdded)
        adds.close()
        val full = FileAdds(
            app,
            PickedFileWriter(app.records, keys.crypto.files, isUsable, fileKeys, Dispatchers.IO, mostBytes = 1_000, keepFree = 1) { 0 },
            phone,
            isUsable,
            scope,
            Dispatchers.IO,
            allAdded = { _, _ -> },
            ended = {},
        )
        full.pick(Picked("c.pdf"))
        assertEquals(listOf(NotAdded("c.pdf", AddProblem.NO_ROOM)), full.awaitEnd()?.notAdded)
    }

    /** The database can refuse each of the questions to the app. */
    @Test
    fun aFileThatTheDatabaseRefusesLeavesNothing() {
        val refusals = listOf<() -> Unit>(
            { app.problem = { throw SQLException("full") } },
            { app.looking = { _, _, _ -> throw SQLException("full") } },
            { app.writing = { throw SQLException("full") } },
        )
        refusals.forEach { refuse ->
            refuse()
            adds.pick(Picked("a.pdf"))
            assertEquals(listOf(NotAdded("a.pdf", AddProblem.NOT_STORED)), adds.awaitEnd()?.notAdded)
            assertNothingIsLeft()
            assertEquals("Nothing to flush", 0, app.flushes)
            adds.close()
            app.problem = { null }
            app.looking = { row, _, _ -> Looked.Add(row) }
        }
    }

    /** Too many can be there only by then, as after a restore. */
    @Test
    fun aFileThatIsOneTooManyLeavesNothing() {
        app.writing = { false }
        adds.pick(Picked("a.pdf"))
        assertEquals(listOf(NotAdded("a.pdf", AddProblem.TOO_MANY)), adds.awaitEnd()?.notAdded)
        assertNothingIsLeft()
    }

    // The look of the app into a whole file

    @Test
    fun whatTheLookFindsGoesIntoTheRecord() {
        app.looking = { row, content, _ ->
            val bytes = ByteArray(content.size.toInt())
            content.open().use { it.readAt(0, bytes, 0, bytes.size) }
            Looked.Add(row.copy(found = bytes.decodeToString()))
        }
        adds.pick(Picked("a.pdf", "at noon".toByteArray()))
        assertNull(adds.awaitEnd())
        assertEquals(listOf(Row("a.pdf", "", found = "at noon")), app.rows.map { it.second })
    }

    /** The user hears of both, and only after the flush: what the app wrote about the file that is here counts as well. */
    @Test
    fun aFileThatIsHereAlreadyIsNotAddedAndCounted() {
        app.looking = { row, _, _ -> if (row.name == "copy.pdf") Looked.HereAlready else Looked.Add(row) }
        adds.pick(Picked("copy.pdf"), Picked("new.pdf"), Picked("copy.pdf"))
        assertNull(adds.awaitEnd())
        eventually { told == listOf(1 to 2) }
        assertEquals(listOf("new.pdf"), app.names)
        assertNothingIsLeft()

        adds.pick(Picked("copy.pdf"))
        assertNull(adds.awaitEnd())
        eventually { told == listOf(1 to 2, 0 to 1) }
        assertEquals("Flushed also if nothing is new", 2, app.flushes)

        app.flushing = { false }
        adds.pick(Picked("copy.pdf"))
        assertEquals("Keep the originals for now", Adding(asked = 1, hereAlready = 1, isNotConfirmed = true), adds.awaitEnd())
        assertEquals(2, told.size)
    }

    @Test
    fun aFileThatTheLookRefusesSaysWhy() {
        app.looking = { row, content, _ -> if (content.size == 0L) Looked.Refuse(AddProblem.EMPTY) else Looked.Add(row) }
        adds.pick(Picked("empty.pdf", ByteArray(0)), Picked("a.pdf"))
        assertEquals(Adding(asked = 2, added = 1, notAdded = listOf(NotAdded("empty.pdf", AddProblem.EMPTY))), adds.awaitEnd())
        assertNothingIsLeft()
    }

    /** It can take long, as the comparison of two films does. */
    @Test
    fun aStopDuringTheLookEndsIt() {
        val answers = listOf(Looked.Add(Row("a.pdf", "")), Looked.Refuse(AddProblem.EMPTY))
        answers.forEach { answer ->
            val gate = Gate()
            app.looking = { _, _, stop ->
                gate.hold()
                eventually { stop.isCanceled }
                answer
            }
            adds.pick(Picked("a.pdf"), Picked("b.pdf"))
            gate.awaitReached()
            adds.stop()
            gate.goOn()
            assertEquals(Adding(asked = 2, isStopped = true), adds.awaitEnd())
            assertNothingIsLeft()
            adds.close()
        }
        assertEquals(emptyList<String>(), app.names)
    }

    /** The app may end its look with what the signal throws, or meet an error as its reads end. */
    @Test
    fun aLookThatFailsAfterAStopIsAStop() {
        val failures = listOf(OperationCanceledException(), CancellationException(), IOException("closed"), SQLException("closed"))
        failures.forEach { failure ->
            val gate = Gate()
            app.looking = { _, _, stop ->
                gate.hold()
                eventually { stop.isCanceled }
                throw failure
            }
            adds.pick(Picked("a.pdf"))
            gate.awaitReached()
            adds.stop()
            gate.goOn()
            assertEquals("$failure", Adding(asked = 1, isStopped = true), adds.awaitEnd())
            assertNothingIsLeft()
            adds.close()
        }
    }

    /** An app can cancel a read of its look at a lock, or after a time limit. The other files must not wait for ever then. */
    @Test
    fun aLookThatFailsIsToldAndTheNextFileIsAdded() {
        val failures = listOf(OperationCanceledException(), CancellationException(), IOException("The storage fails"), SQLException("full"))
        failures.forEach { failure ->
            app.looking = { row, _, _ -> if (row.name == "a.pdf") throw failure else Looked.Add(row) }
            adds.pick(Picked("a.pdf"), Picked("b.pdf"))
            assertEquals("$failure", Adding(asked = 2, added = 1, notAdded = listOf(NotAdded("a.pdf", AddProblem.NOT_STORED))), adds.awaitEnd())
            adds.close()
        }
        assertEquals(List(failures.size) { "b.pdf" }, app.names)
    }

    /** What the app wrote about the file that is here stays, so the line counts it, and it is flushed. */
    @Test
    fun aStopDoesNotTakeBackThatAFileIsHereAlready() {
        val gate = Gate()
        app.looking = { _, _, _ -> Looked.HereAlready.also { gate.hold() } }
        adds.pick(Picked("a.pdf"))
        gate.awaitReached()
        adds.stop()
        gate.goOn()
        assertEquals(Adding(asked = 1, hereAlready = 1, isStopped = true), adds.awaitEnd())
        assertEquals(1, app.flushes)
    }

    /** A lock during the write does not stop the file, and so not the look: only the next one waits. */
    @Test
    fun theLookRunsAlsoWhileTheAppIsLocked() {
        app.looking = { row, content, _ ->
            isUsable.value = false
            Looked.Add(row.copy(found = content.open().use { "${it.size}" }))
        }
        adds.pick(Picked("a.pdf"), Picked("b.pdf"))
        eventually { app.rows.map { it.second } == listOf(Row("a.pdf", "", found = "5")) }
        stays { adds.isBusy && app.rows.size == 1 }
        adds.stop()
        assertEquals(1, adds.awaitEnd()?.added)
    }

    // Stop

    /** Two large pictures do not fit into memory: one whose thumbnail is made, and the next one, whose time is read. */
    @Test
    fun theNextFileIsReadOnlyAfterTheAppIsDoneWithTheLast() {
        val done = CopyOnWriteArrayList<String>()
        val gate = Gate()
        app.finishing = { row -> done += row.name.also { if (it == "first.pdf") gate.hold() } }
        app.looking = { row, _, _ -> Looked.Add(row.copy(found = done.toString())) }
        app.writing = { app.rows.size < 2 }
        adds.pick(Picked("first.pdf"), Picked("second.pdf"), Picked("third.pdf"))
        gate.awaitReached()
        stays { adds.state.value?.now?.number == 1 && app.names == listOf("first.pdf") }
        gate.goOn()

        assertEquals(listOf(NotAdded("third.pdf", AddProblem.TOO_MANY)), adds.awaitEnd()?.notAdded)
        assertEquals(listOf("[]", "[first.pdf]"), app.rows.map { it.second.found })
        assertEquals("Not for one that is not added", listOf("first.pdf", "second.pdf"), done)
        assertNothingIsLeft()
    }

    /** It can be a picture that keeps Android busy. Its work goes on, and the file stays. */
    @Test
    fun aStopDoesNotWaitForWhatTheAppMakesOfTheFile() {
        val gate = Gate()
        app.finishing = { gate.hold() }
        adds.pick(Picked("first.pdf"), Picked("second.pdf"))
        gate.awaitReached()
        adds.stop()
        assertEquals(Adding(asked = 2, added = 1, isStopped = true), adds.awaitEnd())
        assertEquals(listOf("first.pdf"), app.names)
        assertNothingIsLeft()
        gate.goOn()
    }

    /** Nothing that fails there may take the file away: its record is written. */
    @Test
    fun aFileStaysAddedIfTheAppCanMakeNothingOfIt() {
        app.finishing = { throw CancellationException("The thumbnail was given up") }
        adds.pick(Picked("first.pdf"), Picked("second.pdf"))
        assertNull(adds.awaitEnd())
        eventually { told == listOf(2 to 0) }
        assertEquals(listOf("first.pdf", "second.pdf"), app.names)
        assertNothingIsLeft()
    }

    @Test
    fun stopKeepsWhatWasAddedAndDropsTheRest() {
        val gate = Gate()
        adds.pick(Picked("first.pdf"), held("held.pdf", gate), Picked("third.pdf"))
        gate.awaitReached()
        adds.stop()
        val line = adds.awaitEnd()
        assertEquals("Stopped. 1 of 3 files were added.", Adding(asked = 3, added = 1, isStopped = true), line)
        assertEquals(listOf("first.pdf"), app.names)
        assertEquals("What was added is flushed after a Stop too", 1, app.flushes)
        gate.goOn()
        assertNothingIsLeft()
        assertEquals(emptyList<Pair<Int, Int>>(), told)
        adds.stop()
        assertEquals("A Stop that comes late does nothing", line, adds.state.value)
    }

    /** A provider that is stopped says nothing, and what the app would judge then is not the file. */
    @Test
    fun aStopWhileTheProviderIsAskedIsNoRefusal() {
        app.problem = { AddProblem.WRONG_TYPE }
        val gate = Gate()
        val slow = object : PickedFile by Picked("a.pdf") {
            override fun facts(stop: CancellationSignal): PickedFacts = PickedFacts("a.pdf").also { gate.hold() }
        }
        adds.pick(slow)
        gate.awaitReached()
        adds.stop()
        assertEquals(Adding(asked = 1, isStopped = true), adds.awaitEnd())
        gate.goOn()
    }

    /** The user no longer wants it, so why it would not have been added is no news. */
    @Test
    fun aRefusalAfterAStopIsAStop() {
        val gate = Gate()
        app.problem = { AddProblem.TOO_MANY.also { gate.hold() } }
        adds.pick(Picked("a.pdf"))
        gate.awaitReached()
        adds.stop()
        gate.goOn()
        assertEquals(Adding(asked = 1, isStopped = true), adds.awaitEnd())
    }

    /** The whole file is there by then, and only its record is missing. */
    @Test
    fun aStopRightBeforeTheRecordDropsTheFile() {
        lateinit var stopped: FileAdds<String, Row>
        // Each step of the adding comes through here, also the one after the last byte.
        val steps = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = Dispatchers.IO.dispatch(context) {
                if (app.records.held.isNotEmpty()) stopped.stop()
                block.run()
            }
        }
        stopped = addsNow(work = steps)
        stopped.pick(Picked("a.pdf"))
        assertEquals(Adding(asked = 1, isStopped = true), stopped.awaitEnd())
        assertEquals(emptyList<String>(), app.names)
        assertNothingIsLeft()
    }

    /** All of it is added by then, and the line says both. */
    @Test
    fun aStopDuringTheFlushTakesNothingBack() {
        val gate = Gate()
        app.flushing = { true.also { gate.hold() } }
        adds.pick(Picked("a.pdf"))
        gate.awaitReached()
        adds.stop()
        gate.goOn()
        assertEquals(Adding(asked = 1, added = 1, isStopped = true), adds.awaitEnd())
        assertEquals(listOf("a.pdf"), app.names)
    }

    /** What the user picks after a Stop is not what was stopped. */
    @Test
    fun aPickRightAfterAStopIsAdded() {
        val gate = Gate()
        adds.pick(held("held.pdf", gate))
        gate.awaitReached()
        adds.stop()
        adds.pick(Picked("next.pdf"))
        gate.goOn()
        assertEquals(listOf(1, 2), adds.awaitEnd()?.let { listOf(it.added, it.asked) })
        assertEquals(listOf("next.pdf"), app.names)
    }

    @Test
    fun theNextFileWaitsUntilTheAppMayUseItsKeys() {
        isUsable.value = false
        var isAsked = false
        val picked = object : PickedFile by Picked("a.pdf") {
            override fun facts(stop: CancellationSignal): PickedFacts = PickedFacts("a.pdf").also { isAsked = true }
        }
        adds.pick(picked)
        stays { adds.isBusy && !isAsked }
        assertEquals("Kept also while it waits", 1, phone.adding())
        isUsable.value = true
        assertNull(adds.awaitEnd())
        assertEquals(listOf("a.pdf"), app.names)

        isUsable.value = false
        isAsked = false
        adds.pick(picked)
        stays { adds.isBusy }
        adds.stop()
        assertEquals("A Stop ends the wait", true, adds.awaitEnd()?.isStopped)
        assertFalse("The provider is not asked any more", isAsked)
        assertEquals(listOf("a.pdf"), app.names)
    }

    // What the phone keeps, and the flush

    /** Without the number nobody would hear of it if Android stopped the app now. */
    @Test
    fun ifTheNumberCannotBeKeptNoFileIsAdded() {
        phoneStores = false
        adds.pick(Picked(PickedFacts("a.pdf"), open = { error("It was read") }))
        assertEquals(listOf(NotAdded("a.pdf", AddProblem.NOT_STORED)), adds.awaitEnd()?.notAdded)
    }

    @Test
    fun afterAStopOfTheAppTheLineSaysThatSomeMayBeMissing() {
        phone.keepAdding(300)
        val next = addsNow()
        runBlocking { next.lookForInterrupted() }
        assertEquals(Adding(interrupted = 300), next.state.value)

        // It stays while other files are added, and after them.
        next.pick(Picked("a.pdf"))
        eventually { told == listOf(1 to 0) }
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
    fun aSecondPickDoesNotTakeTheFirstForAStopOfTheApp() {
        val refused = Picked("large.pdf", ByteArray(1_001))
        adds.pick(refused)
        adds.awaitEnd()
        adds.pick(refused)
        val line = checkNotNull(adds.awaitEnd())
        assertEquals(listOf(2, 2, 0), listOf(line.asked, line.notAdded.size, line.interrupted))
        assertEquals(2, phone.adding())
    }

    /** The user can be faster than the start of the app. */
    @Test
    fun aPickBeforeTheLookStillHearsOfTheStop() {
        phone.keepAdding(7)
        val next = addsNow()
        next.pick(Picked("a.pdf"))
        assertEquals(Adding(interrupted = 7), next.awaitEnd())
    }

    @Test
    fun aFlushThatFailsIsTriedAgainAndThenTheLineSaysIt() {
        app.flushing = { app.flushes == 2 }
        adds.pick(Picked("a.pdf"))
        assertNull(adds.awaitEnd())
        assertEquals(listOf(1_000L), waits)

        app.flushing = { false }
        adds.pick(Picked("b.pdf"))
        assertEquals(Adding(asked = 1, added = 1, isNotConfirmed = true), adds.awaitEnd())
        assertEquals(listOf(1_000L, 1_000L, 5_000L), waits)
        adds.close()
        app.flushing = { throw SQLException("full") }
        adds.pick(Picked("c.pdf"))
        assertEquals("The database may say so itself", Adding(asked = 1, added = 1, isNotConfirmed = true), adds.awaitEnd())
        assertEquals("The snackbar would say that the originals can go", listOf(1 to 0), told)
        assertEquals(listOf("a.pdf", "b.pdf", "c.pdf"), app.names)
    }

    @Test
    fun whatHadToWaitGoesOnAfterEachEnd() {
        adds.pick(Picked("a.pdf"))
        eventually { ends.size == 1 }
        adds.pick(Picked("large.pdf", ByteArray(1_001)))
        eventually { ends.size == 2 }
        assertEquals("The line says already that it ended", false, ends.last()?.isRunning)
    }

    @Test
    fun anEmptyPickDoesNothing() {
        adds.pick()
        assertNull(adds.state.value)
    }
}
