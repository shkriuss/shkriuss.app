package app.shkriuss.feature.budget

import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.BudgetMigrations
import app.shkriuss.feature.budget.data.checkpoint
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
 * The schema of `budget.db`, from its committed schema files
 * (docs/architecture/data.md, "Migration tests"), and the two settings a
 * wipe needs: `secure_delete` on the connection that writes, and the
 * checkpoint that cuts the write-ahead file to zero
 * (docs/apps/budget/spec.md, "Deleting and the wipe", point 5). The seven
 * `sync_` tables of `core/sync-client` are there from version 1, and are
 * not records.
 */
@RunWith(RobolectricTestRunner::class)
class BudgetDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), BudgetDatabase::class, BudgetDatabase.FILE_NAME)

    private val file: File = context.getDatabasePath(BudgetDatabase.FILE_NAME)

    @After
    fun deleteTheFile() {
        context.deleteDatabase(BudgetDatabase.FILE_NAME)
    }

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() {
        // The sync_ tables hold the state of sync on this phone, not records (ADR 0044).
        migrations.checkNewestFollowsRecordConventions(exceptTables = SyncTables.NAMES)
    }

    @Test
    fun everyVersionMigratesToTheNewest() {
        migrations.checkEveryVersionMigratesToNewest(BudgetMigrations.All)
    }

    @Test
    fun version1HasTheFourTablesOfRecordsAndTheSevenOfSync() {
        val tables = migrations.createDatabase(1).use { connection ->
            connection.prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name != 'android_metadata'").use {
                buildSet { while (it.step()) add(it.getText(0)) }
            }
        }
        assertEquals(setOf("category", "entry", "month_limit", "settings", "change_counter") + SyncTables.NAMES, tables)
    }

    @Test
    fun theConnectionThatWritesHasSecureDeleteOn() = runBlocking {
        val database = BudgetDatabase.open(BudgetDatabase.file(context))
        try {
            BudgetRepository(database, clockAt(), TestIdSource()).addCategory("Food", Kind.SPENDING)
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
        val database = BudgetDatabase.open(BudgetDatabase.file(context))
        try {
            val repository = BudgetRepository(database, clockAt(), TestIdSource())
            repeat(5) { repository.addEntry(NewEntry(Kind.SPENDING, gel(1250L + it), NO_CATEGORY, DEC_16, "Bread ".repeat(16).trim())) }
            val wal = File(file.path + "-wal")
            assertTrue("The writes went into the write-ahead file", wal.length() > 0)

            assertTrue(database.checkpoint())

            assertEquals(0L, wal.length())
            assertEquals(5, database.entries().liveCount())
        } finally {
            database.close()
        }
    }
}
