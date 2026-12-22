package app.shkriuss.feature.water

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.changeNumberProblems
import app.shkriuss.feature.water.data.WaterDatabase
import app.shkriuss.feature.water.data.WaterMigrations
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The schema of `water.db`, from its committed schema files, and each
 * step between its versions (docs/architecture/data.md, "Migration
 * tests"). Version 2 adds the seven `sync_` tables of `core/sync-client`,
 * which are not records.
 */
@RunWith(RobolectricTestRunner::class)
class WaterDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), WaterDatabase::class, WaterDatabase.FILE_NAME)

    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun from1To2KeepsEveryRecordItsRecordFieldsItsChangeNumberAndTheCounter() {
        migrations.createDatabase(1).use(::insertVersion1Rows)

        val (rows, problems, counter) = migrations.runMigrationsAndValidate(2, listOf(WaterMigrations.From1To2)).use { connection ->
            Triple(readRecords(connection), changeNumberProblems(connection, exceptTables = SyncTables.NAMES), readCounter(connection))
        }

        assertEquals(
            listOf(
                "intake ${RecordFields(DRINK, 100, 200, null)} 3 250 20400 600",
                "intake ${RecordFields(DELETED_DRINK, 110, 300, 300)} 5 500 20401 610",
                "goal ${RecordFields(GOAL, 120, 120, null)} 6 2500 20400",
                "settings ${RecordFields(SETTINGS, 130, 400, null)} 7 1 250 300 500 1 60 480 1320",
            ),
            rows,
        )
        assertEquals(emptyList<String>(), problems)
        assertEquals("The migration leaves the counter as it was", 7L, counter)
    }

    @Test
    fun theSyncTablesStartEmptySoSyncIsOff() {
        migrations.createDatabase(1).use(::insertVersion1Rows)
        val counts = migrations.runMigrationsAndValidate(2, listOf(WaterMigrations.From1To2)).use { connection ->
            SyncTables.NAMES.associateWith { table -> connection.prepare("SELECT COUNT(*) FROM $table").use { it.step(); it.getLong(0) } }
        }
        assertEquals(SyncTables.NAMES.associateWith { 0L }, counts)
    }

    /**
     * The old `water.db`, opened by Water's own [WaterDatabase.open], as
     * after an update: it fails if Water stops registering a step.
     */
    @Test
    fun waterOpensTheMigratedDatabaseAndSyncIsOffThere() {
        migrations.createDatabase(1).use(::insertVersion1Rows)
        val database = WaterDatabase.open(WaterDatabase.file(context))
        try {
            val drinks = runBlocking { database.intake().all() }
            assertEquals(listOf(DRINK, DELETED_DRINK), drinks.map { it.record.id })
            val clock = TestClock(NOW)
            val sync = SyncClient(
                database,
                WaterSyncContent(database, clock, TestIdSource()) {},
                SyncKeys.ofSealer(SoftwareKeysApp(temporary.newFolder(), WaterServices.APP_NAME).crypto.records),
                clock,
                temporary.newFolder(),
            )
            assertFalse("Sync is off after the update", runBlocking { sync.isOn() })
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
        migrations.checkEveryVersionMigratesToNewest(WaterMigrations.All)
    }

    /** Two drinks, one deleted, a goal and a settings record, as version 1 stored them, and the counter after their writes. */
    private fun insertVersion1Rows(connection: SQLiteConnection) {
        connection.execSQL(
            "INSERT INTO intake (id, createdAt, updatedAt, deletedAt, changeNumber, amountMl, day, minuteOfDay) VALUES " +
                "('$DRINK', 100, 200, NULL, 3, 250, 20400, 600), ('$DELETED_DRINK', 110, 300, 300, 5, 500, 20401, 610)",
        )
        connection.execSQL(
            "INSERT INTO goal (id, createdAt, updatedAt, deletedAt, changeNumber, amountMl, fromDay) VALUES ('$GOAL', 120, 120, NULL, 6, 2500, 20400)",
        )
        connection.execSQL(
            "INSERT INTO settings (id, createdAt, updatedAt, deletedAt, changeNumber, unit, cup1Ml, cup2Ml, cup3Ml, remindersOn, " +
                "intervalMinutes, fromMinute, untilMinute) VALUES ('$SETTINGS', 130, 400, NULL, 7, 1, 250, 300, 500, 1, 60, 480, 1320)",
        )
        connection.execSQL("INSERT INTO ${ChangeCounter.TABLE} (id, lastNumber) VALUES (1, 7)")
    }

    private fun fieldsOf(statement: androidx.sqlite.SQLiteStatement) = RecordFields(
        id = statement.getText(0),
        createdAt = statement.getLong(1),
        updatedAt = statement.getLong(2),
        deletedAt = if (statement.isNull(3)) null else statement.getLong(3),
    )

    private fun readRecords(connection: SQLiteConnection): List<String> = buildList {
        val fields = "id, createdAt, updatedAt, deletedAt, changeNumber"
        connection.prepare("SELECT $fields, amountMl, day, minuteOfDay FROM intake ORDER BY changeNumber").use {
            while (it.step()) add("intake ${fieldsOf(it)} ${it.getLong(4)} ${it.getLong(5)} ${it.getLong(6)} ${it.getLong(7)}")
        }
        connection.prepare("SELECT $fields, amountMl, fromDay FROM goal ORDER BY changeNumber").use {
            while (it.step()) add("goal ${fieldsOf(it)} ${it.getLong(4)} ${it.getLong(5)} ${it.getLong(6)}")
        }
        connection.prepare(
            "SELECT $fields, unit, cup1Ml, cup2Ml, cup3Ml, remindersOn, intervalMinutes, fromMinute, untilMinute FROM settings ORDER BY changeNumber",
        ).use {
            while (it.step()) add("settings ${fieldsOf(it)} " + (4..12).joinToString(" ") { column -> it.getLong(column).toString() })
        }
    }

    private fun readCounter(connection: SQLiteConnection): Long =
        connection.prepare(ChangeCounter.READ_SQL).use { statement ->
            check(statement.step())
            statement.getLong(0)
        }

    private companion object {
        const val DRINK = "22222222-2222-4222-8222-000000000001"
        const val DELETED_DRINK = "22222222-2222-4222-8222-000000000002"
        const val GOAL = "22222222-2222-4222-8222-000000000003"
        const val SETTINGS = "22222222-2222-4222-8222-000000000004"
        const val NOW = 1_700_000_000_000
    }
}
