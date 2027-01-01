package app.shkriuss.feature.drive

import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.drive.data.DriveDatabase
import app.shkriuss.feature.drive.data.DriveMigrations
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
 * The schema of `drive.db`, from its committed schema file, and the wipe in
 * the bytes of the real files (docs/apps/drive/spec.md, "Data" and "The
 * trash").
 */
@RunWith(RobolectricTestRunner::class)
class DriveDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), DriveDatabase::class, DriveDatabase.FILE_NAME)

    private val file: File = context.getDatabasePath(DriveDatabase.FILE_NAME)

    @After
    fun deleteTheFile() {
        context.deleteDatabase(DriveDatabase.FILE_NAME)
    }

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() = migrations.checkNewestFollowsRecordConventions()

    @Test
    fun everyVersionMigratesToTheNewest() = migrations.checkEveryVersionMigratesToNewest(DriveMigrations.All)

    @Test
    fun version1HasTheColumnsAndTheIndexesOfTheSpecification() {
        migrations.createDatabase(1).use { connection ->
            fun texts(sql: String, column: Int): Set<String> = connection.prepare(sql).use { row -> buildSet { while (row.step()) add(row.getText(column)) } }
            val tables = texts("SELECT name FROM sqlite_master WHERE type = 'table'", 0).filterNot { it.startsWith("sqlite_") || it.startsWith("room_") || it == "android_metadata" }
            assertEquals("No sync_ tables", setOf("folder", "file", "change_counter"), tables.toSet())
            val record = setOf("id", "createdAt", "updatedAt", "deletedAt", "changeNumber")
            assertEquals(record + setOf("parentId", "name", "trashedAt"), texts("PRAGMA table_info(folder)", 1))
            assertEquals(record + setOf("folderId", "name", "mimeType", "size", "modifiedAt", "trashedAt", "wrappedKey"), texts("PRAGMA table_info(file)", 1))
            val indexes = texts("SELECT name FROM sqlite_master WHERE type = 'index' AND sql IS NOT NULL", 0)
            assertEquals(
                setOf("index_folder_changeNumber", "index_folder_parentId", "index_folder_trashedAt", "index_file_changeNumber", "index_file_folderId", "index_file_trashedAt"),
                indexes,
            )
        }
    }

    /** A folder of another name would hide every file from the app after an update. */
    @Test
    fun theFilesStayWhereTheyAre() {
        assertEquals(File(context.noBackupFilesDir, "files"), StreamStore(DriveDatabase.file(context)).folder)
        assertEquals("drive.db", DriveDatabase.FILE_NAME)
    }

    @Test
    fun whatIsErasedLeavesNothingInTheFiles() = runBlocking {
        val files = DriveDatabase.file(context)
        val database = DriveDatabase.open(files)
        try {
            val store = StreamStore(files)
            val repository = DriveRepository(database, TestClock(), TestIdSource(), store)
            repository.addFolder(FIRST_LEVEL, "Folderzebra")
            val folder = database.folders().live().single().id
            val stored = NewFile(repository.files.reserveFileId(), 5, WRAPPED_KEY)
            store.folder.mkdirs()
            store.stream(stored.id).writeBytes(byteArrayOf(1))
            repository.files.keepNewFile(stored)
            repository.addFile(stored, PickedRecord(folder, "Filezebra.pdf", "application/typezebra", modifiedAt = null))
            val all = listOf("Folderzebra", "Filezebra", "typezebra", WRAPPED_KEY.toString(Charsets.ISO_8859_1))
            repository.moveToTrash(listOf(folder))
            all.forEach { assertTrue("$it stays in the trash", holds(it)) }
            repository.erase(setOf(folder))
            all.forEach { assertFalse("$it is still in the files", holds(it)) }
            assertFalse(store.stream(stored.id).exists())
            assertEquals("secure_delete is on", 1L, database.useWriterConnection { connection ->
                connection.usePrepared("PRAGMA secure_delete") { statement ->
                    check(statement.step())
                    statement.getLong(0)
                }
            })
        } finally {
            database.close()
        }
    }

    /** True if [bytes], one character for each, are in the database file or in a file that SQLite keeps beside it. */
    private fun holds(bytes: String): Boolean =
        checkNotNull(file.parentFile?.listFiles()).filter { it.name.startsWith(DriveDatabase.FILE_NAME) }.any { bytes in it.readText(Charsets.ISO_8859_1) }
}
