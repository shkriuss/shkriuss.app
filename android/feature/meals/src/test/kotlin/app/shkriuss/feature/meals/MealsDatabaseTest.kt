package app.shkriuss.feature.meals

import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.MealsMigrations
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The schema of `meals.db`, from its committed schema files
 * (docs/architecture/data.md, "Migration tests"), and the two settings a
 * wipe needs: `secure_delete` on the connection that writes, and the
 * checkpoint that cuts the write-ahead file to zero
 * (docs/apps/meals/spec.md, "Deleting and the wipe", point 5). The seven
 * `sync_` tables of `core/sync-client` are there from version 1, and are
 * not records.
 */
@RunWith(RobolectricTestRunner::class)
class MealsDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), MealsDatabase::class, MealsDatabase.FILE_NAME)

    @get:Rule
    val temporary = TemporaryFolder()

    private val file: File = context.getDatabasePath(MealsDatabase.FILE_NAME)

    @After
    fun deleteTheFile() {
        context.deleteDatabase(MealsDatabase.FILE_NAME)
    }

    private fun repositoryOn(database: MealsDatabase) =
        MealsRepository(database, clockAt(), TestIdSource(), StreamStore(MealsDatabase.file(PhoneContext(context, temporary.newFolder()))))

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() {
        // The sync_ tables hold the state of sync on this phone, not records (ADR 0044).
        migrations.checkNewestFollowsRecordConventions(exceptTables = SyncTables.NAMES)
    }

    @Test
    fun everyVersionMigratesToTheNewest() {
        migrations.checkEveryVersionMigratesToNewest(MealsMigrations.All)
    }

    @Test
    fun version1HasTheTwoTablesOfRecordsAndTheSevenOfSync() {
        val tables = migrations.createDatabase(1).use { connection ->
            connection.prepare(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name != 'android_metadata'",
            ).use {
                buildSet { while (it.step()) add(it.getText(0)) }
            }
        }
        assertEquals(setOf("meal", "photo", "change_counter") + SyncTables.NAMES, tables)
    }

    @Test
    fun theConnectionThatWritesHasSecureDeleteOn() = runBlocking {
        val database = MealsDatabase.open(MealsDatabase.file(context))
        try {
            repositoryOn(database).addMeal(NewMeal(MealKind.LUNCH, "Khachapuri", DayTime(DEC_16, FIVE_PAST_ONE), ""))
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
        val database = MealsDatabase.open(MealsDatabase.file(context))
        try {
            val repository = repositoryOn(database)
            repeat(5) { repository.addMeal(NewMeal(MealKind.LUNCH, "Khachapuri ".repeat(8).trim(), DayTime(DEC_16, FIVE_PAST_ONE + it), "")) }
            val wal = File(file.path + "-wal")
            assertTrue("The writes went into the write-ahead file", wal.length() > 0)

            assertTrue(database.checkpoint())

            assertEquals(0L, wal.length())
            assertEquals(5, database.meals().shownCount())
        } finally {
            database.close()
        }
    }
}
