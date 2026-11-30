package app.shkriuss.feature.tasks

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.systemSqliteDatabaseBuilder
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.changeNumberProblems
import app.shkriuss.feature.tasks.data.TasksDatabase
import app.shkriuss.feature.tasks.data.TasksMigrations
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The schema of `tasks.db`, from its committed schema files, and each step
 * between its versions (docs/architecture/data.md, "Migration tests").
 * Version 2 adds the seven `sync_` tables of `core/sync-client`, which are
 * not records.
 */
@RunWith(RobolectricTestRunner::class)
class TasksDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), TasksDatabase::class)

    @Test
    fun from1To2KeepsEveryRecordItsRecordFieldsItsChangeNumberAndTheCounter() {
        migrations.createDatabase(1).use(::insertVersion1Rows)

        val (rows, problems, counter) = migrations.runMigrationsAndValidate(2, listOf(TasksMigrations.From1To2)).use { connection ->
            Triple(readRecords(connection), changeNumberProblems(connection, exceptTables = SyncTables.NAMES), readCounter(connection))
        }

        assertEquals(
            listOf(
                "${RecordFields(HOME, 90, 90, null)} 1 Home",
                "${RecordFields(PILLS, 100, 200, null)} 3 $HOME Pills 20773 1 0 20773 540 null",
                "${RecordFields(BANK, 110, 300, 300)} 5  Call the bank 20773 0 0 null null 1782000000000",
            ),
            rows,
        )
        assertEquals(emptyList<String>(), problems)
        assertEquals("The migration leaves the counter as it was", 5L, counter)
    }

    @Test
    fun theSyncTablesStartEmptySoSyncIsOff() {
        migrations.createDatabase(1).use(::insertVersion1Rows)
        val counts = migrations.runMigrationsAndValidate(2, listOf(TasksMigrations.From1To2)).use { connection ->
            SyncTables.NAMES.associateWith { table -> connection.prepare("SELECT COUNT(*) FROM $table").use { it.step(); it.getLong(0) } }
        }
        assertEquals(SyncTables.NAMES.associateWith { 0L }, counts)
    }

    @Test
    fun tasksOpensTheMigratedDatabase() {
        migrations.createDatabase(1).use(::insertVersion1Rows)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = systemSqliteDatabaseBuilder<TasksDatabase>(context, migrations.databaseName)
            .addMigrations(*TasksMigrations.All.toTypedArray())
            .build()
        try {
            assertEquals(listOf(HOME), runBlocking { database.lists().all() }.map { it.record.id })
            assertEquals(listOf(PILLS, BANK), runBlocking { database.tasks().all() }.map { it.record.id }.sorted())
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
        migrations.checkEveryVersionMigratesToNewest(TasksMigrations.All)
    }

    /** A list, a task in it and a deleted, done task in Inbox, as version 1 stored them, and the counter after their writes. */
    private fun insertVersion1Rows(connection: SQLiteConnection) {
        connection.execSQL("INSERT INTO task_list (id, createdAt, updatedAt, deletedAt, changeNumber, name) VALUES ('$HOME', 90, 90, NULL, 1, 'Home')")
        connection.execSQL(
            "INSERT INTO task (id, createdAt, updatedAt, deletedAt, changeNumber, listId, title, dueDay, repeat, weekdays, repeatFrom, " +
                "remindMinute, doneAt) VALUES " +
                "('$PILLS', 100, 200, NULL, 3, '$HOME', 'Pills', 20773, 1, 0, 20773, 540, NULL), " +
                "('$BANK', 110, 300, 300, 5, '', 'Call the bank', 20773, 0, 0, NULL, NULL, 1782000000000)",
        )
        connection.execSQL("INSERT INTO ${ChangeCounter.TABLE} (id, lastNumber) VALUES (1, 5)")
    }

    private fun readRecords(connection: SQLiteConnection): List<String> = buildList {
        connection.prepare("SELECT id, createdAt, updatedAt, deletedAt, changeNumber, name FROM task_list ORDER BY changeNumber").use {
            while (it.step()) add("${fieldsOf(it)} ${it.getLong(4)} ${it.getText(5)}")
        }
        connection.prepare(
            "SELECT id, createdAt, updatedAt, deletedAt, changeNumber, listId, title, dueDay, repeat, weekdays, repeatFrom, remindMinute, doneAt " +
                "FROM task ORDER BY changeNumber",
        ).use {
            while (it.step()) {
                val numbers = (7..12).joinToString(" ") { column -> if (it.isNull(column)) "null" else it.getLong(column).toString() }
                add("${fieldsOf(it)} ${it.getLong(4)} ${it.getText(5)} ${it.getText(6)} $numbers")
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
        const val HOME = "33333333-3333-4333-8333-000000000001"
        const val PILLS = "33333333-3333-4333-8333-000000000002"
        const val BANK = "33333333-3333-4333-8333-000000000003"
    }
}
