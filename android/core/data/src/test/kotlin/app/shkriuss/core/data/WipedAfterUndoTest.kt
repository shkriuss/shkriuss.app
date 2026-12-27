package app.shkriuss.core.data

import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.sample.SampleDatabase
import app.shkriuss.core.data.sample.SampleNote
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.forgetDatabase
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The parts of `core/data` that an app that wipes needs, all together on a
 * real database file (docs/architecture/data.md, "What an app that wipes
 * needs"): once an Undo ended, no file of the database holds what was
 * deleted, and what a pressed Undo brought back is whole.
 */
@RunWith(RobolectricTestRunner::class)
class WipedAfterUndoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val path: File = context.getDatabasePath(NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val database = systemSqliteDatabaseBuilder<SampleDatabase>(DatabaseFile(context, NAME, folders = emptyList()))
        .addCallback(SecureDelete)
        .build()
    private val writer = RecordWriter(database, database.notes(), TestClock(), TestIdSource())
    private val snackbars = UndoSnackbars(
        SampleUndo(database, writer, WriteAheadFile(scope, checkpoint = { database.checkpoint() }, wait = { delay(it / 20) })),
        scope,
        Dispatchers.IO,
    )

    @After
    fun removeAll() {
        scope.cancel()
        database.close()
        forgetDatabase(context, NAME)
    }

    @Test
    fun afterAnUndoEndedNoFileHoldsTheContentAndWhatUndoBroughtBackIsWhole() = runBlocking {
        val passport = note("passport")
        val ticket = note("ticket")
        val visa = note("visa")
        assertTrue(database.checkpoint())
        assertEquals(setOf("passport", "ticket", "visa"), held())

        delete(passport)
        snackbars.undo()
        delete(ticket)
        // Its snackbar takes the place of the ticket's, whose Undo ends.
        delete(visa)
        untilAllWorkEnded()

        assertEquals("The visa's Undo is open", setOf("passport", "visa"), held())
        snackbars.endUndo()
        untilAllWorkEnded()

        assertEquals(setOf("passport"), held())
        assertEquals(textOf("passport"), database.notes().find(passport)?.title)
        assertEquals(listOf(passport), database.notes().live().map { it.record.id })
    }

    @Test
    fun aReadThatOutlastsTheWipeKeepsTheContentOnlyUntilItEnds() = runBlocking {
        val passport = note("passport")
        assertTrue(database.checkpoint())
        val began = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val read = scope.launch {
            database.withReadTransaction {
                database.notes().all()
                began.complete(Unit)
                release.await()
            }
        }
        began.await()

        delete(passport)
        snackbars.endUndo()
        withTimeout(10_000) { while (database.notes().find(passport)?.title != "") delay(5) }
        assertTrue("The read still sees it", held().isNotEmpty())
        assertFalse("Its Undo is over all the same", snackbars.undoMayBringBack(passport))

        release.complete(Unit)
        read.join()
        untilAllWorkEnded()
        assertEquals(emptySet<String>(), held())
    }

    private suspend fun note(word: String): String = writer.create { record, change -> SampleNote(record, change, textOf(word), false) }.record.id

    private suspend fun delete(id: String) {
        checkNotNull(snackbars.offer(snackbars.leaveCount(), id) { writer.markDeleted(id)?.let { Deleted(id, it.changeNumber) } })
    }

    /** The words that a file of the database holds. */
    private fun held(): Set<String> {
        val files = checkNotNull(path.parentFile?.listFiles()).filter { it.name.startsWith(NAME) }.map { it.readBytes().toString(Charsets.ISO_8859_1) }
        return setOf("passport", "ticket", "visa").filterTo(HashSet()) { word -> files.any { word in it } }
    }

    private suspend fun untilAllWorkEnded() = withTimeout(30_000) {
        while (true) scope.coroutineContext.job.children.toList().ifEmpty { return@withTimeout }.joinAll()
    }

    /** The one Undo of these tests, which is also the message that offers it: a deleted note. */
    private data class Deleted(val id: String, val changeNumber: Long)

    private class SampleUndo(
        private val database: SampleDatabase,
        private val writer: RecordWriter<SampleNote>,
        private val writeAhead: WriteAheadFile,
    ) : AppUndo<Deleted, Deleted> {
        override fun undoOf(message: Deleted): Deleted = message

        override fun idsOf(undo: Deleted): Set<String> = setOf(undo.id)

        override fun couldNotUndo(undo: Deleted): Deleted = undo

        override val couldNotChange: Deleted get() = error("Nothing is refused here")

        override val wipesAgainAtNextUndo: Boolean = false

        override suspend fun undo(undo: Deleted) = database.withWriteTransaction<Unit> {
            if (isUnchanged(undo)) writer.restore(undo.id)
        }

        override suspend fun wipe(undo: Deleted, whenWiped: () -> Unit) {
            database.withWriteTransaction<Unit> {
                if (isUnchanged(undo)) writer.wipe(undo.id) { it.copy(title = "") }
                whenWiped()
            }
            writeAhead.checkpointOrRetry()
        }

        override suspend fun afterUndo(undo: Deleted) = Unit

        private suspend fun isUnchanged(undo: Deleted): Boolean = database.notes().find(undo.id)?.changeNumber == undo.changeNumber
    }

    private companion object {
        const val NAME = "undone.db"

        /** Longer than a page of the database, so that a wipe also frees whole pages. */
        fun textOf(word: String): String = "$word ".repeat(2_000)
    }
}
