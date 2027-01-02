package app.shkriuss.feature.notes

import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.changeNumberProblems
import app.shkriuss.feature.notes.data.NotesDatabase
import app.shkriuss.feature.notes.data.NotesMigrations
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The schema of `notes.db`, from its committed schema files, each step
 * between its versions (docs/architecture/data.md, "Migration tests"), and
 * the two settings a wipe needs: `secure_delete` on the connection that
 * writes, and the checkpoint that cuts the write-ahead file to zero
 * (docs/apps/notes/spec.md, "Removing a file, and the wipe", point 4).
 * Version 2 adds the seven `sync_` tables of `core/sync-client`, which are
 * not records.
 */
@RunWith(RobolectricTestRunner::class)
class NotesDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), NotesDatabase::class, NotesDatabase.FILE_NAME)

    private val file: File = context.getDatabasePath(NotesDatabase.FILE_NAME)

    @After
    fun deleteTheFile() {
        context.deleteDatabase(NotesDatabase.FILE_NAME)
    }

    @Test
    fun from1To2KeepsEveryRecordItsRecordFieldsItsChangeNumberAndTheCounter() {
        migrations.createDatabase(1).use(::insertVersion1Rows)

        val (rows, problems, counter) = migrations.runMigrationsAndValidate(2, listOf(NotesMigrations.From1To2)).use { connection ->
            Triple(readRecords(connection), changeNumberProblems(connection, exceptTables = SyncTables.NAMES), readCounter(connection))
        }

        assertEquals(
            listOf(
                "${RecordFields(TRIP, 90, 200, null)} 2 Trip Passport 1 1",
                "${RecordFields(GONE, 95, 300, 300)} 4   0 0",
                "${RecordFields(TICKET, 100, 100, null)} 1 $TRIP ticket.jpg image/jpeg 2400 53484b0104",
                "${RecordFields(OLD, 96, 300, 300)} 3 $GONE   0 ",
            ),
            rows,
        )
        assertEquals(emptyList<String>(), problems)
        assertEquals("The migration leaves the counter as it was", 4L, counter)
    }

    @Test
    fun theSyncTablesStartEmptySoSyncIsOff() {
        migrations.createDatabase(1).use(::insertVersion1Rows)
        val counts = migrations.runMigrationsAndValidate(2, listOf(NotesMigrations.From1To2)).use { connection ->
            SyncTables.NAMES.associateWith { table -> connection.prepare("SELECT COUNT(*) FROM $table").use { it.step(); it.getLong(0) } }
        }
        assertEquals(SyncTables.NAMES.associateWith { 0L }, counts)
    }

    /**
     * The old `notes.db`, opened by Notes' own [NotesDatabase.open], as after an
     * update: it fails if Notes stops registering a step.
     */
    @Test
    fun notesOpensTheMigratedDatabase() {
        migrations.createDatabase(1).use(::insertVersion1Rows)
        val database = NotesDatabase.open(NotesDatabase.file(context))
        try {
            assertEquals(listOf(TRIP, GONE), runBlocking { database.notes().every() }.map { it.record.id })
            assertEquals(listOf(TICKET, OLD), runBlocking { database.attachments().every() }.map { it.record.id })
        } finally {
            database.close()
        }
    }

    /** Under another name, an update would find no note, or no file, and delete every file as one that nothing needs. */
    @Test
    fun theNamesOnThePhoneNeverChange() {
        assertEquals("notes.db", NotesDatabase.file(context).name)
        assertEquals("attachments", NotesServices.ATTACHMENTS_FOLDER)
    }

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() {
        // The sync_ tables hold the state of sync on this phone, not records (ADR 0044).
        migrations.checkNewestFollowsRecordConventions(exceptTables = SyncTables.NAMES)
    }

    @Test
    fun everyVersionMigratesToTheNewest() {
        migrations.checkEveryVersionMigratesToNewest(NotesMigrations.All)
    }

    @Test
    fun theConnectionThatWritesHasSecureDeleteOn() = runBlocking {
        val database = NotesDatabase.open(NotesDatabase.file(context))
        try {
            NotesRepository(database, TestClock(THE_TIME), TestIdSource(), NoteFileStore(File(context.filesDir, "attachments"))).apply {
                save(reserveNoteId(), "Trip", "Passport")
            }
            val secureDelete = database.useWriterConnection { connection ->
                connection.usePrepared("PRAGMA secure_delete") { statement ->
                    check(statement.step())
                    statement.getLong(0)
                }
            }
            assertEquals(1L, secureDelete)
        } finally {
            database.close()
        }
    }

    @Test
    fun theCheckpointCutsTheWriteAheadFileToZero() = runBlocking {
        val database = NotesDatabase.open(NotesDatabase.file(context))
        try {
            val repository = NotesRepository(database, TestClock(THE_TIME), TestIdSource(), NoteFileStore(File(context.filesDir, "attachments")))
            repeat(5) { repository.save(repository.reserveNoteId(), "Trip $it", "Passport ".repeat(200)) }
            val wal = File(file.path + "-wal")
            assertTrue("The writes went into the write-ahead file", wal.length() > 0)

            assertTrue(database.checkpoint())

            assertEquals(0L, wal.length())
            assertEquals(5, repository.shownCount())
        } finally {
            database.close()
        }
    }

    /**
     * A wipe finds nothing to clear in a note whose words were taken out by
     * hand, so it does not ask for the file to be written anew. The delete
     * has to: an old copy of the words can stay in the file (ADR 0042,
     * point 6).
     */
    @Test
    fun theFileIsWrittenAnewAfterANoteThatWasEmptiedByHandIsDeleted() = runBlocking {
        val database = NotesDatabase.open(NotesDatabase.file(context))
        try {
            val repository = NotesRepository(database, TestClock(THE_TIME), TestIdSource(), NoteFileStore(File(context.filesDir, "attachments")))
            suspend fun emptied() = repository.reserveNoteId().also {
                repository.save(it, "", "Passport")
                repository.save(it, "", "")
            }
            suspend fun timesWrittenAnew(work: suspend () -> Unit): Long {
                val before = database.timesWrittenAnew()
                work()
                return database.timesWrittenAnew() - before
            }
            val closed = emptied()
            val deleted = emptied()
            val deletedBeforeAStop = emptied()
            repository.sweep(NoUndo)
            assertEquals("Nothing was cleared since", 0L, timesWrittenAnew { repository.sweep(NoUndo) })

            assertEquals("Notes deletes it as it closes", 1L, timesWrittenAnew { assertTrue(repository.deleteIfEmpty(closed)) })
            assertEquals("The user deletes it", 1L, timesWrittenAnew { repository.wipe(checkNotNull(repository.deleteNote(deleted))) })
            repository.deleteNote(deletedBeforeAStop)
            assertEquals("Notes stopped before the Undo ended", 1L, timesWrittenAnew { repository.sweep(NoUndo) })
        } finally {
            database.close()
        }
    }

    /** SQLite raises this number each time it writes the whole file anew. */
    private suspend fun NotesDatabase.timesWrittenAnew(): Long = useWriterConnection { connection ->
        connection.usePrepared("PRAGMA schema_version") { statement ->
            check(statement.step())
            statement.getLong(0)
        }
    }

    /**
     * A note with a file, and a deleted, wiped note with its deleted, wiped
     * file, as version 1 stored them, and the counter after their writes.
     * The file's wrapped key is cut to its header here: the migration
     * copies no byte of it.
     */
    private fun insertVersion1Rows(connection: SQLiteConnection) {
        connection.execSQL(
            "INSERT INTO note (id, createdAt, updatedAt, deletedAt, changeNumber, title, body, pinned, fileChanges) VALUES " +
                "('$TRIP', 90, 200, NULL, 2, 'Trip', 'Passport', 1, 1), ('$GONE', 95, 300, 300, 4, '', '', 0, 0)",
        )
        connection.execSQL(
            "INSERT INTO attachment (id, createdAt, updatedAt, deletedAt, changeNumber, noteId, name, mimeType, size, wrappedKey) VALUES " +
                "('$TICKET', 100, 100, NULL, 1, '$TRIP', 'ticket.jpg', 'image/jpeg', 2400, X'53484B0104'), " +
                "('$OLD', 96, 300, 300, 3, '$GONE', '', '', 0, X'')",
        )
        connection.execSQL("INSERT INTO ${ChangeCounter.TABLE} (id, lastNumber) VALUES (1, 4)")
    }

    private fun readRecords(connection: SQLiteConnection): List<String> = buildList {
        connection.prepare("SELECT id, createdAt, updatedAt, deletedAt, changeNumber, title, body, pinned, fileChanges FROM note ORDER BY changeNumber").use {
            while (it.step()) add("${fieldsOf(it)} ${it.getLong(4)} ${it.getText(5)} ${it.getText(6)} ${it.getLong(7)} ${it.getLong(8)}")
        }
        connection.prepare(
            "SELECT id, createdAt, updatedAt, deletedAt, changeNumber, noteId, name, mimeType, size, lower(hex(wrappedKey)) " +
                "FROM attachment ORDER BY changeNumber",
        ).use {
            while (it.step()) {
                add("${fieldsOf(it)} ${it.getLong(4)} ${it.getText(5)} ${it.getText(6)} ${it.getText(7)} ${it.getLong(8)} ${it.getText(9)}")
            }
        }
    }

    private fun fieldsOf(statement: SQLiteStatement): RecordFields =
        RecordFields(statement.getText(0), statement.getLong(1), statement.getLong(2), if (statement.isNull(3)) null else statement.getLong(3))

    private fun readCounter(connection: SQLiteConnection): Long =
        connection.prepare(ChangeCounter.READ_SQL).use { statement ->
            check(statement.step())
            statement.getLong(0)
        }

    private companion object {
        const val TRIP = "44444444-4444-4444-8444-000000000001"
        const val GONE = "44444444-4444-4444-8444-000000000002"
        const val TICKET = "44444444-4444-4444-8444-000000000003"
        const val OLD = "44444444-4444-4444-8444-000000000004"
    }
}
