package app.shkriuss.feature.reminders

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.systemSqliteDatabaseBuilder
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.changeNumberProblems
import app.shkriuss.feature.reminders.data.RemindersDatabase
import app.shkriuss.feature.reminders.data.RemindersMigrations
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The schema of `reminders.db`, from its committed schema files, and each
 * step between its versions (docs/architecture/data.md, "Migration
 * tests"). Version 2 adds the seven `sync_` tables of `core/sync-client`,
 * which are not records.
 */
@RunWith(RobolectricTestRunner::class)
class RemindersDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), RemindersDatabase::class)

    @Test
    fun from1To2KeepsEveryRecordItsRecordFieldsItsChangeNumberAndTheCounter() {
        migrations.createDatabase(1).use(::insertVersion1Rows)

        val (rows, problems, counter) = migrations.runMigrationsAndValidate(2, listOf(RemindersMigrations.From1To2)).use { connection ->
            Triple(readRecords(connection), changeNumberProblems(connection, exceptTables = SyncTables.NAMES), readCounter(connection))
        }

        assertEquals(
            listOf(
                "${RecordFields(PILLS, 100, 200, null)} 3 Pills 20400 540 1 0",
                "${RecordFields(GYM, 110, 300, 300)} 5 Gym 20405 1110 2 21",
            ),
            rows,
        )
        assertEquals(emptyList<String>(), problems)
        assertEquals("The migration leaves the counter as it was", 5L, counter)
    }

    @Test
    fun theSyncTablesStartEmptySoSyncIsOff() {
        migrations.createDatabase(1).use(::insertVersion1Rows)
        val counts = migrations.runMigrationsAndValidate(2, listOf(RemindersMigrations.From1To2)).use { connection ->
            SyncTables.NAMES.associateWith { table -> connection.prepare("SELECT COUNT(*) FROM $table").use { it.step(); it.getLong(0) } }
        }
        assertEquals(SyncTables.NAMES.associateWith { 0L }, counts)
    }

    @Test
    fun remindersOpensTheMigratedDatabase() {
        migrations.createDatabase(1).use(::insertVersion1Rows)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = systemSqliteDatabaseBuilder<RemindersDatabase>(context, migrations.databaseName)
            .addMigrations(*RemindersMigrations.All.toTypedArray())
            .build()
        try {
            val reminders = runBlocking { database.reminders().all() }
            assertEquals(listOf(PILLS, GYM), reminders.map { it.record.id })
        } finally {
            database.close()
        }
    }

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() {
        // The sync_ tables hold the state of sync on this phone, not records (ADR 0044).
        migrations.checkNewestFollowsRecordConventions(exceptTables = SyncTables.NAMES)
    }

    @Test
    fun everyVersionMigratesToTheNewest() {
        migrations.checkEveryVersionMigratesToNewest(RemindersMigrations.All)
    }

    /** Two reminders, one deleted, as version 1 stored them, and the counter after their writes. */
    private fun insertVersion1Rows(connection: SQLiteConnection) {
        connection.execSQL(
            "INSERT INTO reminder (id, createdAt, updatedAt, deletedAt, changeNumber, title, day, minuteOfDay, repeat, weekdays) VALUES " +
                "('$PILLS', 100, 200, NULL, 3, 'Pills', 20400, 540, 1, 0), ('$GYM', 110, 300, 300, 5, 'Gym', 20405, 1110, 2, 21)",
        )
        connection.execSQL("INSERT INTO ${ChangeCounter.TABLE} (id, lastNumber) VALUES (1, 5)")
    }

    private fun readRecords(connection: SQLiteConnection): List<String> = buildList {
        connection.prepare(
            "SELECT id, createdAt, updatedAt, deletedAt, changeNumber, title, day, minuteOfDay, repeat, weekdays FROM reminder ORDER BY changeNumber",
        ).use {
            while (it.step()) {
                val fields = RecordFields(it.getText(0), it.getLong(1), it.getLong(2), if (it.isNull(3)) null else it.getLong(3))
                add("$fields ${it.getLong(4)} ${it.getText(5)} ${it.getLong(6)} ${it.getLong(7)} ${it.getLong(8)} ${it.getLong(9)}")
            }
        }
    }

    private fun readCounter(connection: SQLiteConnection): Long =
        connection.prepare(ChangeCounter.READ_SQL).use { statement ->
            check(statement.step())
            statement.getLong(0)
        }

    private companion object {
        const val PILLS = "33333333-3333-4333-8333-000000000001"
        const val GYM = "33333333-3333-4333-8333-000000000002"
    }
}
