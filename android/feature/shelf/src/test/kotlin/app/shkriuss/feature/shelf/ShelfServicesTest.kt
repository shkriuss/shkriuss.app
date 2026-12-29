package app.shkriuss.feature.shelf

import android.app.Activity
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * What the app class starts, and what the one snackbar does with an Undo
 * (docs/apps/shelf/spec.md, "Deleting and the wipe").
 */
@RunWith(RobolectricTestRunner::class)
class ShelfServicesTest {
    /** An earlier run of Shelf, on the same database and the same folder. */
    private val earlier = TestShelf()
    private val database = earlier.database
    private val keyFolder = File(context.filesDir, "keys")
    private val keys = SoftwareKeysApp(keyFolder, ShelfServices.APP_NAME)
    private val isGateOpen = MutableStateFlow(true)
    private val databaseFile = ShelfDatabase.file(context)
    private val services = ShelfServices(context, databaseFile, database, TestClock(), TestIdSource(), keys.crypto, isGateOpen, Dispatchers.Unconfined)
    private val repository = services.repository
    private val snackbars = services.snackbars

    @After
    fun close() {
        services.scope.end()
        earlier.close()
    }

    private fun nameOf(id: String): String = database.item(id).name

    /** An item with one photo, saved in an earlier run. */
    private fun item(name: String = "Drill"): String = earlier.add(content(name), listOf(earlier.newPhoto()))

    /** A photo that is sealed with a file key of the app. */
    private suspend fun realPhoto(): NewFile = (services.adds.make(TestSource()) { 0 } as PhotoAdded.Kept).photo

    /** Deletes the item [id] as its form does. */
    private fun delete(id: String): ShelfMessage? = runBlocking {
        snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteItem(id)?.let(ShelfMessage::Deleted) }
    }

    /** The sweep holds the turn until it ends. */
    private fun awaitSweep() = runBlocking { snackbars.inTurn {} }

    private fun isUsable(): Boolean = runBlocking { services.fileKeysUsable.first() }

    @Test
    fun aStartWipesWhatAStopLeftDeletedAndRemovesWhatNoRecordNeeds() {
        val deleted = item("Drill")
        val kept = item("Tent")
        val photo = checkNotNull(earlier.find(kept)).photos.single().id
        runBlocking { earlier.repository.deleteItem(deleted) }
        earlier.store.part("made").writeBytes(ByteArray(10))
        earlier.store.stream("nobody").writeBytes(ByteArray(10))
        val capture = File(context.noBackupFilesDir, "camera/capture.jpg").apply {
            checkNotNull(parentFile).mkdirs()
            writeBytes(ByteArray(10))
        }
        services.start()
        eventually { nameOf(deleted) == "" }
        eventually { earlier.streams() == setOf(photo) }
        eventually { !capture.exists() }
        assertEquals("Tent", nameOf(kept))
    }

    @Test
    fun aStartLeavesTheCaptureFileThatTheCameraHasNow() {
        val capture = services.camera.newCapture().file
        services.start()
        awaitSweep()
        assertTrue(capture.exists())
    }

    @Test
    fun aStartLeavesTheRecordsOfAnOpenUndo() {
        val id = item()
        delete(id)
        services.start()
        stays { nameOf(id) == "Drill" && earlier.streams().size == 1 }
        snackbars.endUndo()
        eventually { nameOf(id) == "" && earlier.streams().isEmpty() }
        assertNull(snackbars.current.value)
    }

    @Test
    fun aRefusedWipeWaitsForTheNextStart() {
        val id = item()
        runBlocking { earlier.repository.deleteItem(id) }
        database.refuseWrites("item")
        services.start()
        awaitSweep()
        assertEquals("Drill", nameOf(id))
        database.acceptWrites("item")
        val other = item("Tent")
        delete(other)
        snackbars.endUndo()
        eventually { nameOf(other) == "" }
        stays { nameOf(id) == "Drill" }
        services.start()
        eventually { nameOf(id) == "" }
    }

    @Test
    fun undoBringsTheItemAndItsPhotoBack() {
        val id = item()
        val message = delete(id) as ShelfMessage.Deleted
        assertEquals(message, snackbars.current.value)
        snackbars.undo()
        eventually { repository.findNow(id)?.photos?.size == 1 }
        assertNull(snackbars.current.value)
        assertEquals(1, earlier.streams().size)
    }

    @Test
    fun aRefusedUndoOffersTheSameAgain() {
        val id = item()
        val deleted = delete(id) as ShelfMessage.Deleted
        database.refuseWrites("item")
        snackbars.undo()
        val again = snackbars.current.await { it is ShelfMessage.NotUndone } as ShelfMessage.NotUndone
        assertEquals(deleted.undo, again.undo)
        database.acceptWrites("item")
        snackbars.undo()
        eventually { repository.findNow(id) != null }
    }

    private fun ShelfRepository.findNow(id: String): Item? = runBlocking { findItem(id) }

    @Test
    fun theFileKeysMayBeUsedOnlyOnTheScreenAndWithTheGateOpen() {
        assertFalse("Not before a screen", isUsable())
        services.onScreen(true)
        assertTrue(isUsable())
        // Android starts the next screen before it stops the one that goes.
        services.onScreen(true)
        services.onScreen(false)
        assertTrue(isUsable())
        isGateOpen.value = false
        assertFalse(isUsable())
        isGateOpen.value = true
        services.onScreen(false)
        assertFalse(isUsable())
    }

    @Test
    fun aScreenThatStartsReadsTheLanguageOfThePhone() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            services.onScreen(true)
            assertEquals(Locale.GERMANY, services.language.current.value)
        } finally {
            Locale.setDefault(before)
        }
    }

    /** `core/photos` takes both from the app: another number or another address would show only on a phone. */
    @Test
    fun shelfAddsNoPhotoAtTwoGigabytesAndItsCaptureFileHasTheAddressOfItsProvider() {
        services.onScreen(true)
        val added = runBlocking { services.adds.make(TestSource()) { 2_000_000_000 } }
        assertEquals(PhotoProblem.AllFull, (added as PhotoAdded.Refused).problem)
        val capture = services.camera.newCapture()
        assertEquals("content://${context.packageName}.camera/${capture.file.name}", capture.uri.toString())
        assertEquals("An update that named another folder would leave a photo there", File(context.noBackupFilesDir, "camera"), capture.file.parentFile)
    }

    /** An update that named another folder would find none of the photos on the phone. */
    @Test
    fun theServicesKnowTheirNameAndTheFolderOfThePhotos() {
        assertEquals("shelf", ShelfServices.APP_NAME.toString())
        assertEquals(File(context.noBackupFilesDir, "photos"), repository.files.store.folder)
    }

    @Test
    fun theKeyMoveRunsAtAStartAndWhenAnUndoEnds() {
        services.onScreen(true)
        val id = runBlocking { repository.newItemId().also { repository.addItem(it, content(), listOf(realPhoto())) } }
        delete(id)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        services.start()
        stays { keys.crypto.setup.fileKeyMoveIsPending() }
        snackbars.endUndo()
        eventually { !keys.crypto.setup.fileKeyMoveIsPending() }
    }

    /** The rows of a damaged database hold keys that only the old file keys open. */
    @Test
    fun theOldFileKeysStayWhileADamagedDatabaseIsPutAside() {
        val kept = File(keyFolder, "file-key-kept")
        services.onScreen(true)
        runBlocking { repository.files.drop(listOf(realPhoto())) }
        putDamagedAside(databaseFile.context, databaseFile.name, atMillis = 1)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        services.start()
        eventually { !keys.crypto.setup.fileKeyMoveIsPending() }
        assertTrue(kept.exists())
        assertTrue(runBlocking { databaseFile.delete(databaseFile.setAside().single()) })
        services.start()
        eventually { !kept.exists() }
    }

    @Test
    fun aScreenOfAnotherAppHasNoShelf() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertThrows(IllegalStateException::class.java) { activity.shelfServices }
    }
}
