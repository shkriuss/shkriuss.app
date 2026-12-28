package app.shkriuss.feature.calendar

import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarDatabase
import app.shkriuss.feature.calendar.data.CalendarMigrations
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The schema of `calendar.db`, from its committed schema file, and the wipe
 * in the bytes of the real files (docs/architecture/data.md, "Migration
 * tests", and docs/apps/calendar/spec.md, "Deleting and the wipe").
 */
@RunWith(RobolectricTestRunner::class)
class CalendarDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), CalendarDatabase::class, CalendarDatabase.FILE_NAME)

    private val file: File = context.getDatabasePath(CalendarDatabase.FILE_NAME)

    @After
    fun deleteTheFile() {
        context.deleteDatabase(CalendarDatabase.FILE_NAME)
    }

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() {
        // The sync_ tables hold the state of sync on this phone, not records (ADR 0044).
        migrations.checkNewestFollowsRecordConventions(exceptTables = SyncTables.NAMES)
    }

    @Test
    fun everyVersionMigratesToTheNewest() {
        migrations.checkEveryVersionMigratesToNewest(CalendarMigrations.All)
    }

    @Test
    fun version1HasTheFourTablesOfRecordsAndTheSevenOfSync() {
        val tables = migrations.createDatabase(1).use { connection ->
            connection.prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name != 'android_metadata'").use {
                buildSet { while (it.step()) add(it.getText(0)) }
            }
        }
        assertEquals(setOf("calendar", "event", "occurrence", "settings", "change_counter") + SyncTables.NAMES, tables)
    }

    @Test
    fun theConnectionThatWritesHasSecureDeleteOn() = withTheFile { database, repository ->
        repository.addCalendar("Work", CalendarColour.BLUE)
        val secureDelete = database.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA secure_delete") { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }
        assertEquals(1L, secureDelete)
    }

    @Test
    fun aWipedEventLeavesNoWordInTheFiles() = withTheFile { _, repository ->
        repository.addEvent(newEvent("Titlezebra", STANDUP, place = "Placezebra", note = "Notezebra"))
        val event = TestIdSource.idNumber(1)
        repository.changeDate(event, day("2026-11-19"), EventEdit(wasAllDay = false, note = "Datezebra"))
        assertTrue("The test sees the words while they are there", holds("Titlezebra") && holds("Datezebra"))
        val undo = checkNotNull(repository.deleteEvent(event))
        assertTrue("They stay until the Undo ends", holds("Titlezebra"))
        repository.wipe(undo)
        listOf("Titlezebra", "Placezebra", "Notezebra", "Datezebra").forEach { assertFalse("$it is still in the files", holds(it)) }
    }

    @Test
    fun theWordsOfACancelledDateLeaveTheFilesWhenTheUndoEnds() = withTheFile { _, repository ->
        repository.addEvent(newEvent("Standup", STANDUP))
        val event = TestIdSource.idNumber(1)
        repository.changeDate(event, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Datezebra"))
        val deleted = repository.deleteDate(event, day("2026-11-19")) as DateDelete.Deleted
        assertTrue("The write-ahead file still has the row as it was", holds("Datezebra"))
        repository.wipe(deleted.undo)
        assertFalse(holds("Datezebra"))
    }

    /** No wipe notes that these words were cleared, so the delete has to: an old copy of them can stay in the database file (ADR 0042, point 6). */
    @Test
    fun theFileIsWrittenAnewAfterADateWasCancelled() = withTheFile { database, repository ->
        repository.addEvent(newEvent("Standup", STANDUP))
        val event = TestIdSource.idNumber(1)
        repository.changeDate(event, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Datezebra"))
        assertTrue(repository.sweep())
        val before = database.timesWrittenAnew()
        assertTrue(repository.sweep())
        assertEquals("Nothing was cleared since", before, database.timesWrittenAnew())
        val deleted = repository.deleteDate(event, day("2026-11-19")) as DateDelete.Deleted
        repository.wipe(deleted.undo)
        assertEquals(before + 1, database.timesWrittenAnew())
    }

    @Test
    fun theDatesThatASaveDeletesLeaveTheFilesRightAfterIt() = withTheFile { _, repository ->
        repository.addEvent(newEvent("Standup", STANDUP))
        val event = TestIdSource.idNumber(1)
        repository.changeDate(event, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Datezebra"))
        val daily = EventEdit(wasAllDay = false, timing = STANDUP.copy(repeat = null))
        val asks = repository.changeEvent(event, daily) as Saved.AsksFirst
        assertEquals(Saved.Stored, repository.changeEvent(event, daily, asks.dates))
        assertFalse(holds("Datezebra"))
    }

    @Test
    fun aCalendarThatIsWipedLeavesItsName() = withTheFile { _, repository ->
        val calendar = checkNotNull(repository.addCalendar("Namezebra", CalendarColour.BLUE))
        repository.wipe(checkNotNull(repository.deleteCalendar(calendar.id, emptySet())))
        assertFalse(holds("Namezebra"))
    }

    /** SQLite raises this number each time it writes the whole file anew. */
    private suspend fun CalendarDatabase.timesWrittenAnew(): Long = useWriterConnection { connection ->
        connection.usePrepared("PRAGMA schema_version") { statement ->
            check(statement.step())
            statement.getLong(0)
        }
    }

    private fun withTheFile(test: suspend (CalendarDatabase, CalendarRepository) -> Unit) = runBlocking {
        val database = CalendarDatabase.open(CalendarDatabase.file(context))
        try {
            test(database, CalendarRepository(database, clockAt(), TestIdSource()))
        } finally {
            database.close()
        }
    }

    /** True if [word] is in the bytes of the database file or of a file that SQLite keeps beside it. */
    private fun holds(word: String): Boolean =
        checkNotNull(file.parentFile?.listFiles()).filter { it.name.startsWith(CalendarDatabase.FILE_NAME) }.any { word in it.readText(Charsets.ISO_8859_1) }
}
