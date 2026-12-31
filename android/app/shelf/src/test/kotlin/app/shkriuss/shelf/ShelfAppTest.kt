package app.shkriuss.shelf

import android.app.Application
import android.database.SQLException
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.shelf.ItemContent
import app.shkriuss.feature.shelf.NO_PLACE
import app.shkriuss.feature.shelf.ShelfRepository
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real [ShelfApp], with its own file, folder and threads: that its start connects them, and harms nothing when the database is damaged or lost. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ShelfAppTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val photos = File(context.noBackupFilesDir, ShelfDatabase.PHOTOS_FOLDER)
    private var started: ShelfApp? = null

    @After
    fun close() = stop()

    /** Android starts Shelf, and this waits until the work of the start is done. */
    private fun start(): ShelfApp {
        val app = instrumentation.newApplication(javaClass.classLoader, ShelfApp::class.java.name, context) as ShelfApp
        started = app
        val jobs = app.shelf.scope.coroutineContext.job
        val before = jobs.children.toSet()
        // Only the start's own jobs. The key move waits for as long as the app lives, and with a damaged or lost database the
        // sweep leaves a job behind that cuts the write-ahead file again after 1, 5 and 30 seconds. While this turn lasts,
        // the sweep waits, so the start's jobs are there and the other one is not.
        val ofTheStart = runBlocking {
            app.shelf.snackbars.inTurn {
                instrumentation.callApplicationOnCreate(app)
                (jobs.children.toSet() - before).toList()
            }
        }
        runBlocking { withTimeout(60_000) { ofTheStart.joinAll() } }
        return app
    }

    private fun stop() {
        started?.let { app ->
            runBlocking { app.shelf.scope.coroutineContext.job.cancelAndJoin() }
            app.shelf.database.close()
        }
        started = null
    }

    @Test
    fun itsStartWipesWhatAStopLeftDeletedAndKeepsTheRest() {
        val (kept, deleted) = leaveAnItemDeleted()
        val items = start().shelf.database.items()
        assertEquals("", runBlocking { items.find(deleted) }?.name)
        assertEquals("Drill", runBlocking { items.find(kept) }?.name)
        assertEquals("The photo of the kept item", 1, photos.list()?.size)
    }

    /** The files as a stop left them: an item with a photo that is not deleted, and one whose Undo was still open. */
    private fun leaveAnItemDeleted(): Pair<String, String> {
        val file = ShelfDatabase.file(context)
        val database = ShelfDatabase.open(file)
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repository = ShelfRepository(database, Clock.System, IdSource.RandomUuid, StreamStore(file), background)
        return runBlocking {
            val (kept, deleted) = List(2) { repository.newItemId().also { id -> repository.addItem(id, DRILL, listOf(repository.newPhoto())) } }
            checkNotNull(repository.deleteItem(deleted))
            background.coroutineContext.job.cancelAndJoin()
            kept to deleted
        }.also { database.close() }
    }

    private fun ShelfRepository.newPhoto(): NewFile {
        val id = files.reserveFileId()
        photos.mkdirs()
        files.store.stream(id).writeBytes(ByteArray(StreamLength.of(5).toInt()))
        return NewFile(id, 5, ByteArray(65) { byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04).getOrElse(it) { 1 } }).also(files::keepNewFile)
    }

    /** An empty database in the place of the damaged one would make the sweep of the start delete every photo. */
    @Test
    fun aStartOnADamagedDatabaseChangesNeitherTheFileNorAPhoto() {
        val bytes = writeDamaged(ShelfDatabase.file(context))
        val stream = File(photos, "11111111-1111-4111-8111-111111111111")
        photos.mkdirs()
        stream.writeBytes(byteArrayOf(1, 2, 3))
        val app = start()
        assertTrue(app.shelf.databaseFile.isDamaged.value)
        assertArrayEquals(bytes, context.getDatabasePath(ShelfDatabase.FILE_NAME).readBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3), stream.readBytes())
        assertThrows(SQLException::class.java) { runBlocking { app.shelf.repository.findItem("any") } }

        // "Start empty" is the answer to a question that the screens will ask. The next start puts the file aside, with the photos.
        assertTrue(runBlocking { app.shelf.databaseFile.startEmpty() })
        stop()
        val next = start()
        assertEquals(emptyList<Any>(), runBlocking { next.shelf.database.items().changedSince(0, 10) })
        assertEquals(1, runBlocking { next.shelf.databaseFile.setAside() }.size)
        assertTrue("The photo went aside too, and was not deleted", context.noBackupFilesDir.walk().any { it.name == stream.name && photos !in it.parents() })
    }

    private fun File.parents(): Sequence<File> = generateSequence(parentFile) { it.parentFile }

    @Test
    fun aStartWithoutTheDatabaseFileDeletesNoPhoto() {
        val stream = loseDatabase(context, ShelfDatabase.PHOTOS_FOLDER)
        val bytes = stream.readBytes()
        start()
        assertArrayEquals(bytes, stream.readBytes())
    }

    private companion object {
        val DRILL = ItemContent("Drill", NO_PLACE, spot = "", pieces = 1, note = "")
    }
}
