package app.shkriuss.feature.shelf

import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.shelf.data.ShelfDatabase
import app.shkriuss.feature.shelf.data.ShelfMigrations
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
 * The schema of `shelf.db`, from its committed schema file, and the wipe in
 * the bytes of the real files (docs/apps/shelf/spec.md, "Data" and
 * "Deleting and the wipe").
 */
@RunWith(RobolectricTestRunner::class)
class ShelfDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), ShelfDatabase::class, ShelfDatabase.FILE_NAME)

    private val file: File = context.getDatabasePath(ShelfDatabase.FILE_NAME)

    @After
    fun deleteTheFile() {
        context.deleteDatabase(ShelfDatabase.FILE_NAME)
    }

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() {
        // The sync_ tables hold the state of sync on this phone, not records (ADR 0044).
        migrations.checkNewestFollowsRecordConventions(exceptTables = SyncTables.NAMES)
    }

    @Test
    fun everyVersionMigratesToTheNewest() {
        migrations.checkEveryVersionMigratesToNewest(ShelfMigrations.All)
    }

    @Test
    fun version1HasTheColumnsOfTheSpecification() {
        val columns = migrations.createDatabase(1).use { connection ->
            fun texts(sql: String, column: Int): List<String> = connection.prepare(sql).use { row -> buildList { while (row.step()) add(row.getText(column)) } }
            val tables = texts("SELECT name FROM sqlite_master WHERE type = 'table'", 0).filterNot { it.startsWith("sqlite_") || it.startsWith("room_") || it == "android_metadata" }
            tables.associateWith { texts("PRAGMA table_info(`$it`)", 1).toSet() }
        }
        assertEquals(setOf("place", "item", "photo", "change_counter") + SyncTables.NAMES, columns.keys)
        val record = setOf("id", "createdAt", "updatedAt", "deletedAt", "changeNumber")
        assertEquals(record + "name", columns["place"])
        assertEquals(record + setOf("name", "placeId", "spot", "pieces", "note", "photoChanges"), columns["item"])
        assertEquals(record + setOf("itemId", "position", "size", "wrappedKey"), columns["photo"])
    }

    /** A folder of another name would hide every photo from the app after an update. */
    @Test
    fun thePhotosStayWhereTheyAre() {
        val streams = StreamStore(ShelfDatabase.file(context)).folder
        assertEquals(File(context.noBackupFilesDir, "photos"), streams)
        assertEquals("shelf.db", ShelfDatabase.FILE_NAME)
    }

    @Test
    fun theConnectionThatWritesHasSecureDeleteOn() = withTheFile { database, repository, _ ->
        repository.addPlace("Storage room")
        val secureDelete = database.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA secure_delete") { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }
        assertEquals(1L, secureDelete)
    }

    @Test
    fun aWipedItemAndItsPhotoLeaveNothingInTheFiles() = withTheFile { _, repository, store ->
        val photo = store.newPhoto(repository)
        val id = repository.newItemId()
        repository.addItem(id, content("Namezebra", spot = "Spotzebra", note = "Notezebra"), listOf(photo))
        val all = listOf("Namezebra", "Spotzebra", "Notezebra", WRAPPED_KEY.toString(Charsets.ISO_8859_1))
        all.forEach { assertTrue("The test sees $it while it is there", holds(it)) }
        val undo = checkNotNull(repository.deleteItem(id))
        all.forEach { assertTrue("$it stays until the Undo ends", holds(it)) }
        repository.wipe(undo)
        all.forEach { assertFalse("$it is still in the files", holds(it)) }
        assertFalse(store.stream(photo.id).exists())
    }

    @Test
    fun aWipedPlaceAndARemovedPhotoLeaveNothingInTheFiles() = withTheFile { _, repository, store ->
        val place = checkNotNull(repository.addPlace("Placezebra"))
        val photo = store.newPhoto(repository)
        val item = repository.newItemId()
        repository.addItem(item, content(placeId = place), listOf(photo))
        val key = WRAPPED_KEY.toString(Charsets.ISO_8859_1)
        assertTrue(holds("Placezebra") && holds(key))
        repository.changeItem(item, ItemEdit(photos = PhotoEdit(removed = setOf(photo.id))), NoUndo)
        assertFalse("A removed photo has no Undo", holds(key))
        repository.wipe(checkNotNull(repository.deletePlace(place)))
        assertFalse(holds("Placezebra"))
    }

    private fun StreamStore.newPhoto(repository: ShelfRepository) = NewFile(repository.files.reserveFileId(), 5, WRAPPED_KEY).also {
        folder.mkdirs()
        stream(it.id).writeBytes(byteArrayOf(1))
        repository.files.keepNewFile(it)
    }

    private fun withTheFile(test: suspend (ShelfDatabase, ShelfRepository, StreamStore) -> Unit) = runBlocking {
        val files: DatabaseWithFiles = ShelfDatabase.file(context)
        val database = ShelfDatabase.open(files)
        val store = StreamStore(files)
        try {
            test(database, ShelfRepository(database, TestClock(), TestIdSource(), store), store)
        } finally {
            database.close()
        }
    }

    /** True if [bytes], one character for each, are in the database file or in a file that SQLite keeps beside it. */
    private fun holds(bytes: String): Boolean =
        checkNotNull(file.parentFile?.listFiles()).filter { it.name.startsWith(ShelfDatabase.FILE_NAME) }.any { bytes in it.readText(Charsets.ISO_8859_1) }
}
