package app.shkriuss.core.data

import android.database.sqlite.SQLiteFullException
import androidx.room3.PooledConnection
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import androidx.sqlite.SQLiteStatement
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.sample.SampleDatabase
import app.shkriuss.core.data.sample.SampleNote
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.forgetDatabase
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The database file is written anew after a wipe, because `secure_delete`
 * alone can leave an old copy of a row in it (ADR 0042, point 6): when that
 * happens, when it does not, and that nothing is lost and it is tried again
 * where it cannot be done. The files are real ones.
 */
@RunWith(RobolectricTestRunner::class)
class RewriteTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val path: File = context.getDatabasePath(NAME)
    private var file = DatabaseFile(context, NAME, folders = emptyList())
    private var database = opened()
    private val clock = TestClock()
    private val ids = TestIdSource()

    @After
    fun removeAll() {
        database.close()
        forgetDatabase(context, NAME)
    }

    // What a wipe leaves, and what the checkpoint after it does.

    @Test
    fun anOldCopyThatAWipeLeavesInTheFileIsGoneAfterTheCheckpoint() = runBlocking {
        val wiped = wipedNoteWithAnOldCopy()
        val before = database.notes().all()

        assertTrue(database.checkpoint())

        assertFalse(WORD in words())
        assertEquals("Every record is as it was", before, database.notes().all())
        assertEquals("", database.notes().find(wiped)?.title)
        assertEquals("ok", text("PRAGMA integrity_check"))
        assertEquals("Room's version of the database", 2L, number("PRAGMA user_version"))
    }

    @Test
    fun theNextStartDoesWhatAStopLeftUndone() = runBlocking {
        wipedNoteWithAnOldCopy()

        startAgain()
        assertTrue("Still there after the start", WORD in words())
        assertTrue(database.checkpoint())

        assertFalse(WORD in words())
    }

    @Test
    fun aFileIsWrittenAnewOnceForEachTimeWordsWereCleared() = runBlocking {
        val id = note("one")
        assertEquals("The first time: a file of an older version holds whatever its wipes left", 1, rewritesOf { database.checkpoint() })
        assertEquals("Nothing was cleared since", 0, rewritesOf { database.checkpoint() })
        startAgain()
        assertEquals("Nor before the last start", 0, rewritesOf { database.checkpoint() })

        writer().markDeleted(id)
        writer().wipe(id) { it.copy(title = "") }

        assertEquals(1, rewritesOf { database.checkpoint() })
        assertEquals(0, rewritesOf { database.checkpoint() })
    }

    @Test
    fun onlyAWriteThatClearsWordsAsksForIt() = runBlocking {
        val id = note("one")
        val other = note("two")
        val stored = checkNotNull(database.notes().find(other))
        database.checkpoint()

        asksFor(false, "a new note") { note("three") }
        asksFor(false, "an edit") { writer().update(id) { it.copy(title = "changed") } }
        asksFor(false, "a delete that Undo can take back") { writer().markDeleted(id) }
        asksFor(false, "Undo") { writer().restore(id) }
        asksFor(false, "a wipe of a note that is not deleted") { writer().wipe(id) { it.copy(title = "") } }
        writer().markDeleted(id)
        asksFor(true, "a wipe") { writer().wipe(id) { it.copy(title = "") } }
        asksFor(false, "a wipe of a wiped note") { writer().wipe(id) { it.copy(title = "") } }

        val gone = stored.copy(title = "", record = stored.record.copy(updatedAt = clock.nowMillis() + 5, deletedAt = clock.nowMillis() + 5))
        asksFor(false, "a new note through sync") { writer().takeFromSync(stored.copy(record = stored.record.copy(id = ids.newId()))) { _, _ -> 0 } }
        asksFor(false, "a deletion of a note that is not here") { writer().takeFromSync(gone.copy(record = gone.record.copy(id = ids.newId()))) { _, _ -> 0 } }
        asksFor(true, "a deletion through sync") { writer().takeFromSync(gone) { _, _ -> 0 } }
        val third = checkNotNull(database.notes().find(note("four")))
        asksFor(true, "a deletion from a backup") { writer().takeFromBackup(third.copy(title = "", record = third.record.copy(updatedAt = clock.nowMillis() + 5, deletedAt = clock.nowMillis() + 5))) }
        val fourth = note("five")
        asksFor(true, "a deletion with the time of another record") { writer().deleteAndWipeAt(fourth, clock.nowMillis() + 5) { it.copy(title = "") } }
        asksFor(true, "an app that says so") { database.oweRewrite() }
    }

    @Test
    fun aWipeThatRollsBackAsksForNothing() = runBlocking {
        val id = note("one")
        writer().markDeleted(id)
        database.checkpoint()

        assertThrows(IllegalStateException::class.java) {
            runBlocking { writer().wipe(id) { error("The app stops here") } }
        }

        assertEquals(0, rewritesOf { database.checkpoint() })
    }

    // Where it cannot be done now.

    /** SQLite itself refuses here: no `VACUUM` runs inside a transaction. */
    @Test
    fun aRewriteThatSqliteRefusesLosesNothingAndIsTriedAgain() = runBlocking {
        wipedNoteWithAnOldCopy()
        val before = database.notes().all()

        assertEquals(0, rewritesOf { database.withWriteTransaction<Unit> { database.rewriteIfOwed() } })

        assertTrue(WORD in words())
        assertEquals(before, database.notes().all())
        assertEquals("The try ended, so it does not count", OWED, number(STATE_SQL))
        assertTrue(database.checkpoint())
        assertFalse(WORD in words())
        assertEquals(before, database.notes().all())
    }

    @Test
    fun aRewriteThatFillsThePhoneIsTriedAgainAsOftenAsItTakes() = runBlocking {
        wipedNoteWithAnOldCopy()

        repeat(5) { database.rewriteIfOwed(vacuum = { throw SQLiteFullException("The disk is full") }) }
        assertTrue(database.checkpoint())

        assertFalse(WORD in words())
    }

    @Test
    fun itDoesNotBeginWithoutTwiceTheRoomOfTheFile() = runBlocking {
        wipedNoteWithAnOldCopy()
        val bytes = path.length()

        assertEquals(0, rewritesOf { database.rewriteIfOwed(freeBytes = { 2 * bytes - 1 }) })
        val asked = mutableListOf<File>()
        assertEquals(1, rewritesOf { database.rewriteIfOwed(freeBytes = { asked += it; 2 * bytes }) })

        assertEquals("It asks for the storage of the database", listOf(path.canonicalFile), asked.map(File::getCanonicalFile))
    }

    @Test
    fun itDoesNotBeginOnAFileThatIsTooLarge() = runBlocking {
        wipedNoteWithAnOldCopy()
        val bytes = path.length()

        assertEquals(0, rewritesOf { database.rewriteIfOwed(mostBytes = bytes - 1) })
        assertEquals(1, rewritesOf { database.rewriteIfOwed(mostBytes = bytes) })
    }

    /** Damage that Room does not meet: a number in an index is wrong. The app still shows every record, and goes on. */
    @Test
    fun itLeavesAFileAloneInWhichSqliteFindsSomethingWrong() = runBlocking {
        wipedNoteWithAnOldCopy()
        val before = database.notes().all()
        val page = number("SELECT rootpage FROM sqlite_master WHERE name = 'index_sample_note_changeNumber'")
        database.close()
        // A page of an index is filled from its end: there stands a change number, or the number of its row.
        RandomAccessFile(path, "rw").use {
            it.seek(page * PAGE_BYTES - 1)
            val number = it.readUnsignedByte()
            it.seek(page * PAGE_BYTES - 1)
            it.writeByte(number + 1)
        }
        startAgain()
        assertTrue("SQLite finds it when it looks", text("PRAGMA integrity_check(1)") != "ok")

        assertEquals(0, rewritesOf { assertTrue(database.checkpoint()) })

        assertFalse("The app does not close over it", file.isDamaged.value)
        assertEquals(before, database.notes().all())
        assertEquals(OWED, number(STATE_SQL))
    }

    @Test
    fun afterThreeTriesThatTheAppDidNotOutliveItWaitsForTheNextWipe() = runBlocking {
        val id = note("one")
        writer().markDeleted(id)
        repeat(3) { tries ->
            assertThrows(AppEnds::class.java) { runBlocking { database.rewriteIfOwed(vacuum = { throw AppEnds() }) } }
            startAgain()
            assertEquals(tries + 1L, number(STATE_SQL))
        }

        assertEquals("The start does not end the app again", 0, rewritesOf { database.checkpoint() })

        writer().wipe(id) { it.copy(title = "") }
        assertEquals(1, rewritesOf { database.checkpoint() })
        assertEquals(REWRITTEN, number(STATE_SQL))
    }

    /** What is cleared while the new file is made can be in it. */
    @Test
    fun aWipeWhileTheFileIsWrittenAnewAsksForOneMore() = runBlocking {
        val id = note("one")
        writer().markDeleted(id)

        database.rewriteIfOwed(
            vacuum = {
                it.executeSQL("VACUUM")
                writer().wipe(id) { note -> note.copy(title = "") }
            },
        )

        assertEquals(1, rewritesOf { database.checkpoint() })
    }

    @Test
    fun aNumberThatNoVersionWroteCountsAsOwed() = runBlocking {
        note("one")
        for (state in listOf(-1L, 50L, Int.MAX_VALUE.toLong())) {
            database.useWriterConnection { it.executeSQL("$STATE_SQL = $state") }
            assertEquals(1, rewritesOf { database.checkpoint() })
            assertEquals(REWRITTEN, number(STATE_SQL))
        }
    }

    // What runs beside it.

    @Test
    fun aReadThatIsOpenSeesItsRecordsToItsEnd() = runBlocking {
        wipedNoteWithAnOldCopy()
        val before = database.notes().all()

        val finished = database.withReadTransaction {
            assertEquals(before, database.notes().all())
            val finished = runBlocking(Dispatchers.IO) { database.checkpoint().also { note("while the read is open") } }
            assertEquals("The read still sees what it saw at first", before, database.notes().all())
            finished
        }

        assertFalse("The write-ahead file cannot be cut while the read is open", finished)
        assertEquals("The file is written anew once", 0, rewritesOf { assertTrue(database.checkpoint()) })
        assertFalse(WORD in words())
        assertEquals(before.size + 1, database.notes().all().size)
    }

    @Test
    fun aDatabaseInMemoryHasNoFileToWriteAnew() = runBlocking {
        val memory = inMemoryTestDatabaseBuilder<SampleDatabase>(context).build()
        var isAsked = false
        try {
            memory.rewriteIfOwed(freeBytes = { Long.MAX_VALUE }, vacuum = { isAsked = true })
            assertTrue(memory.checkpoint())
        } finally {
            memory.close()
        }
        assertFalse(isAsked)
    }

    /**
     * Wipes a note in such an order of writes that an old copy of its text
     * stays in the database file, and cuts the write-ahead file without
     * more. The lengths were found by trying: the other notes grow, and the
     * page with the text is divided twice.
     */
    private suspend fun wipedNoteWithAnOldCopy(): String {
        val notes = listOf(341, 708, 726, 1123).mapIndexed { number, length -> note(textOf(number, length)) }
        for ((number, length) in listOf(2 to 857, 2 to 1066, 0 to 1240)) writer().update(notes[number]) { it.copy(title = textOf(number, length)) }
        writer().markDeleted(notes[2])
        writer().wipe(notes[2]) { it.copy(title = "") }
        assertEquals(0L, number("PRAGMA wal_checkpoint(TRUNCATE)"))
        assertTrue("SQLite leaves no old copy here any more. Find another order, or ask whether the file still has to be written anew", WORD in words())
        assertTrue("The others are there", "word0" in words() && "word3" in words())
        return notes[2]
    }

    private fun textOf(number: Int, length: Int): String = "word$number ".repeat(length).take(length)

    private suspend fun note(title: String): String = writer().create { record, change -> SampleNote(record, change, title, false) }.record.id

    private fun writer() = RecordWriter(database, database.notes(), clock, ids)

    private fun opened(): SampleDatabase = systemSqliteDatabaseBuilder<SampleDatabase>(file).addCallback(SecureDelete).build()

    /** As after a stop of the app: a new look at the file, and a new database. */
    private fun startAgain() {
        database.close()
        file = DatabaseFile(context, NAME, folders = emptyList())
        database = opened()
    }

    /** How often the file is written anew in [work]: SQLite raises this number each time. Nothing else here changes a table. */
    private suspend fun rewritesOf(work: suspend () -> Unit): Int {
        val before = number("PRAGMA schema_version")
        work()
        return (number("PRAGMA schema_version") - before).toInt()
    }

    private suspend fun asksFor(asks: Boolean, name: String, write: suspend () -> Any?) {
        write()
        assertEquals("$name asks for a new file", if (asks) OWED else REWRITTEN, number(STATE_SQL))
        assertTrue(database.checkpoint())
    }

    private suspend fun number(sql: String): Long = asked(sql) { it.getLong(0) }

    private suspend fun text(sql: String): String = asked(sql) { it.getText(0) }

    private suspend fun <T> asked(sql: String, value: (SQLiteStatement) -> T): T =
        database.useWriterConnection { connection: PooledConnection -> connection.usePrepared(sql) { check(it.step()); value(it) } }

    /** What the database file holds, as text. */
    private fun words(): String = path.readBytes().toString(Charsets.ISO_8859_1)

    /** Nothing of the app runs after this, as after a stop. */
    private class AppEnds : Error()

    private companion object {
        const val NAME = "anew.db"
        const val WORD = "word2"
        const val PAGE_BYTES = 4096L
    }
}
