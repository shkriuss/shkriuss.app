package app.shkriuss.feature.photos

import android.database.sqlite.SQLiteDatabase
import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.photos.data.PhotosDatabase
import app.shkriuss.feature.photos.data.PhotosMigrations
import app.shkriuss.feature.photos.data.PHOTOS_OF_ALBUM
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
 * The schema of `photos.db`, from its committed schema file, and the wipe in
 * the bytes of the real files (docs/apps/photos/spec.md, "Data" and "The
 * trash").
 */
@RunWith(RobolectricTestRunner::class)
class PhotosDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), PhotosDatabase::class, PhotosDatabase.FILE_NAME)

    private val file: File = context.getDatabasePath(PhotosDatabase.FILE_NAME)

    @After
    fun deleteTheFile() {
        context.deleteDatabase(PhotosDatabase.FILE_NAME)
    }

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() = migrations.checkNewestFollowsRecordConventions()

    @Test
    fun everyVersionMigratesToTheNewest() = migrations.checkEveryVersionMigratesToNewest(PhotosMigrations.All)

    @Test
    fun version1HasTheColumnsAndTheIndexesOfTheSpecification() {
        migrations.createDatabase(1).use { connection ->
            fun texts(sql: String, column: Int): Set<String> = connection.prepare(sql).use { row -> buildSet { while (row.step()) add(row.getText(column)) } }
            val tables = texts("SELECT name FROM sqlite_master WHERE type = 'table'", 0).filterNot { it.startsWith("sqlite_") || it.startsWith("room_") || it == "android_metadata" }
            assertEquals("No sync_ tables", setOf("photo", "album", "album_photo", "change_counter"), tables.toSet())
            val record = setOf("id", "createdAt", "updatedAt", "deletedAt", "changeNumber")
            assertEquals(
                "No place and no camera",
                record + setOf("name", "mimeType", "size", "takenAt", "takenFrom", "trashedAt", "wrappedKey"),
                texts("PRAGMA table_info(photo)", 1),
            )
            assertEquals(record + "name", texts("PRAGMA table_info(album)", 1))
            assertEquals(record + setOf("albumId", "photoId"), texts("PRAGMA table_info(album_photo)", 1))
            val indexes = mapOf(
                "photo" to listOf("changeNumber", "takenAt", "trashedAt", "size"),
                "album" to listOf("changeNumber"),
                "album_photo" to listOf("changeNumber", "albumId", "photoId"),
            )
            assertEquals(
                indexes.flatMap { (table, columns) -> columns.map { "index_${table}_$it" } }.toSet(),
                texts("SELECT name FROM sqlite_master WHERE type = 'index' AND sql IS NOT NULL", 0),
            )
        }
    }

    /** An open album reads its photos again after each write, also while photos are added: it must not go through all 100,000. */
    @Test
    fun anOpenAlbumReadsOnlyItsOwnPhotos() {
        migrations.createDatabase(1).close()
        // The driver of the apps cannot run EXPLAIN, so this uses the framework's SQLiteDatabase.
        val plan = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
            database.rawQuery("EXPLAIN QUERY PLAN $PHOTOS_OF_ALBUM", arrayOf(idOf(1))).use { row -> buildList { while (row.moveToNext()) add(row.getString(3)) } }
        }.joinToString("\n")
        assertTrue(plan, "index_album_photo_albumId (albumId=?)" in plan)
        assertTrue(plan, "sqlite_autoindex_photo_1 (id=?)" in plan)
    }

    /** A folder of another name would hide every photo from the app after an update. */
    @Test
    fun thePhotosStayWhereTheyAre() {
        assertEquals(File(context.noBackupFilesDir, "files"), StreamStore(PhotosDatabase.file(context)).folder)
        assertEquals("photos.db", PhotosDatabase.FILE_NAME)
    }

    @Test
    fun whatIsErasedLeavesNothingInTheFiles() = runBlocking {
        val files = PhotosDatabase.file(context)
        val database = PhotosDatabase.open(files)
        try {
            val store = StreamStore(files)
            val repository = PhotosRepository(database, TestClock(), TestIdSource(), store)
            val album = (repository.addAlbum("Albumzebra") as AlbumSaved.Done).albumId
            val stored = NewFile(repository.files.reserveFileId(), 5, WRAPPED_KEY)
            store.folder.mkdirs()
            store.stream(stored.id).writeBytes(byteArrayOf(1))
            repository.files.keepNewFile(stored)
            repository.addPhoto(stored, picked(0, album, "image/typezebra", "Photozebra.jpg"))

            val ofThePhoto = listOf("Photozebra", "typezebra", WRAPPED_KEY.toString(Charsets.ISO_8859_1))
            repository.moveToTrash(listOf(stored.id))
            ofThePhoto.forEach { assertTrue("$it stays in the trash", holds(it)) }
            val entry = database.entries().all().single()
            assertEquals(album to stored.id, entry.albumId to entry.photoId)
            repository.erase(listOf(stored.id))
            ofThePhoto.forEach { assertFalse("$it is still in the files", holds(it)) }
            assertFalse(store.stream(stored.id).exists())

            assertTrue(holds("Albumzebra"))
            repository.deleteAlbum(album)
            assertFalse("Its name is still in the files", holds("Albumzebra"))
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
        checkNotNull(file.parentFile?.listFiles()).filter { it.name.startsWith(PhotosDatabase.FILE_NAME) }.any { bytes in it.readText(Charsets.ISO_8859_1) }
}
