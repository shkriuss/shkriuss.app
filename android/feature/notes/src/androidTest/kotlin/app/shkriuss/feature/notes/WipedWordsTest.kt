package app.shkriuss.feature.notes

import android.system.ErrnoException
import android.system.Os
import androidx.room3.PooledConnection
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDevice
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.forgetDatabase
import app.shkriuss.feature.notes.data.NoteEntity
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * No word of a wiped note stays in the files of the database, with the
 * SQLite of a real Android (ADR 0042, point 6). `RewriteTest` of
 * `core/data` covers the rules on the JVM. Its SQLite is not the phone's:
 * each Android version has its own, built with its own options.
 */
class WipedWordsTest {
    private val context = TestDevice.context
    private val clock = TestClock()
    private val ids = TestIdSource()
    private val streams = File(context.noBackupFilesDir, "wiped-words-attachments")
    private lateinit var database: NotesDatabase

    @Before
    fun anEmptyDatabase() {
        forgetDatabase(context, NotesDatabase.FILE_NAME)
        database = NotesDatabase.open(NotesDatabase.file(context))
    }

    @After
    fun deleteTheDatabase() {
        database.close()
        forgetDatabase(context, NotesDatabase.FILE_NAME)
        streams.deleteRecursively()
    }

    /**
     * The writes are in an order that leaves an old copy of the note's text
     * in the database file, as in `RewriteTest`. Whether this Android's
     * SQLite leaves it too goes into the run's output.
     */
    @Test
    fun noWordOfAWipedNoteStaysInTheFilesOfTheDatabase() = runBlocking {
        val writer = RecordWriter(database, database.notes(), clock, ids)
        val notes = LENGTHS.mapIndexed { number, length ->
            writer.create { fields, change -> NoteEntity(fields, change, "", textOf(number, length), false, 0) }.record.id
        }
        for ((number, length) in EDITS) writer.update(notes[number]) { it.copy(body = textOf(number, length)) }
        writer.markDeleted(notes[WIPED])
        writer.wipe(notes[WIPED]) { it.copy(body = "") }
        asked("PRAGMA wal_checkpoint(TRUNCATE)")
        TestDevice.note("Wiped words: SQLite ${asked("SELECT sqlite_version()").single()} leaves an old copy: ${WORD in words()}")
        val before = notes.map { database.notes().find(it) }

        assertTrue(NotesRepository(database, clock, ids, NoteFileStore(streams)).sweep(NoOpenUndo))

        assertFalse("The word is in none of the files", WORD in words())
        assertTrue("The other notes are there", "word0" in words())
        assertEquals("Every note is as it was", before, notes.map { database.notes().find(it) })
        assertEquals(listOf("ok"), asked("PRAGMA integrity_check"))
    }

    /**
     * `VACUUM` first makes the new file in SQLite's temporary storage. In a
     * file there, words could stay behind. SQLite keeps a temporary table in
     * the same place, and this one is larger than its cache, so a file
     * would be open now. SQLite deletes the name of such a file at once:
     * only the list of open files shows it. Android's SQLite does not tell
     * the options it was built with, so the test has to look.
     */
    @Test
    fun sqliteKeepsWhatIsTemporaryInMemory() = runBlocking {
        val before = openFiles()
        val after = database.useWriterConnection { connection ->
            connection.executeSQL("CREATE TEMP TABLE large (content BLOB)")
            connection.executeSQL("INSERT INTO large WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 8000) SELECT randomblob(1000) FROM n")
            openFiles()
        }
        assertTrue("The list shows the database", after.any { it.endsWith(NotesDatabase.FILE_NAME) })
        assertEquals("No temporary file is open", emptyList<String>(), (after - before.toSet()).filter { it.endsWith("(deleted)") || "etilqs" in it })
    }

    /** The paths of the files that this process has open. Memory that Android lists like a file is left out. */
    private fun openFiles(): List<String> = checkNotNull(File("/proc/self/fd").list())
        .mapNotNull { number -> try { Os.readlink("/proc/self/fd/$number") } catch (_: ErrnoException) { null } }
        .filter { it.startsWith("/") && !it.startsWith("/memfd:") && !it.startsWith("/dev/") }

    private fun textOf(number: Int, length: Int): String = "word$number ".repeat(length).take(length)

    /** What the files of the database hold, as text: also the write-ahead file. */
    private fun words(): String = checkNotNull(context.getDatabasePath(NotesDatabase.FILE_NAME).parentFile?.listFiles())
        .filter { it.name.startsWith(NotesDatabase.FILE_NAME) }
        .joinToString("\n") { it.readBytes().toString(Charsets.ISO_8859_1) }

    /** The first column of each row that [sql] gives. */
    private suspend fun asked(sql: String): List<String> = database.useWriterConnection { connection: PooledConnection ->
        connection.usePrepared(sql) { statement -> buildList { while (statement.step()) add(statement.getText(0)) } }
    }

    /** No Undo is open: the sweep may wipe every deleted record. */
    private object NoOpenUndo : UndoTurns {
        override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(emptySet())
    }

    private companion object {
        /** The length of the text of each note at first. */
        val LENGTHS = listOf(341, 708, 726, 1123)

        /** Then these notes get a longer text, one after the other: the number of the note, and the length. */
        val EDITS = listOf(2 to 857, 2 to 1066, 0 to 1240)

        /** The number of the note that is wiped, and its word. */
        const val WIPED = 2
        const val WORD = "word2"
    }
}
