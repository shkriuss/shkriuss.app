package app.shkriuss.feature.photos

import android.app.Activity
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.TrashTimes
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.feature.photos.data.PhotosDatabase
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What the app class starts, and how the parts of Photos work together: the adding, the one snackbar, the trash and the file key move. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosServicesTest {
    /** An earlier run of Photos, on the same database and the same folder. */
    private val earlier = TestPhotos()
    private val database = earlier.database
    private val clock = TestClock()
    private val keyFolder = File(context.filesDir, "keys")
    private val keys = SoftwareKeysApp(keyFolder, PhotosServices.APP_NAME)
    private val isGateOpen = MutableStateFlow(true)
    private val databaseFile = PhotosDatabase.file(context)
    private val services = PhotosServices(context, databaseFile, database, clock, NewIds(), keys.crypto, isGateOpen, Dispatchers.IO)
    private val repository = services.repository
    private val snackbars = services.snackbars

    /** Other `id`s than those of the earlier run. */
    private class NewIds : IdSource {
        private var count = 0

        @Synchronized
        override fun newId(): String = idOf(1_000 + ++count)
    }

    @After
    fun close() {
        services.scope.end()
        earlier.close()
    }

    /** Moves the photo [id] to the trash as its square does. */
    private fun trash(id: String): PhotosMessage? = runBlocking {
        snackbars.offer(snackbars.leaveCount(), deleting = null) { repository.moveToTrash(listOf(id))?.let(PhotosMessage::Trashed) }
    }

    private fun isUsable(): Boolean = runBlocking { services.fileKeysUsable.first() }

    /** Adds [files], and waits until all is over that follows: a look at the trash, and the move of the file keys. */
    private fun add(vararg files: Picked) {
        val jobs = services.scope.coroutineContext.job.children
        val before = jobs.toSet()
        services.adds.add(FilesPicked(files.toList()), null)
        eventually { jobs.all { it in before } }
    }

    @Test
    fun aStartRemovesWhatNoRecordNeedsAndTellsOfAStopWhilePhotosWereAdded() {
        val kept = earlier.photo()
        earlier.store.part(idOf(1)).writeBytes(ByteArray(10))
        earlier.store.stream(idOf(2)).writeBytes(ByteArray(10))
        services.phone.keepAdding(300)
        services.start()
        eventually { earlier.streams() == setOf(kept) }
        assertEquals(300, services.adds.state.value?.interrupted)
    }

    @Test
    fun photosAreAddedAndTheSnackbarSaysSoOnceTheLineIsGone() {
        services.onScreen(true)
        add(Picked("a.jpg"), Picked("b.mp4", byteArrayOf(2), "video/mp4"), Picked("c.jpg"))
        assertEquals(PhotosMessage.Added(added = 2, hereAlready = 1), snackbars.current.await { it != null })
        assertNull(services.adds.state.value)
        val first = repository.timeline().now().single { !it.isVideo }
        assertArrayEquals(ByteArray(5) { 1 }, runBlocking { services.reader.open(first.id).use { it.readBytes() } })
    }

    /** The middle square of each, as soon as it is added, and never one of a photo that is not here. */
    @Test
    fun anAddedPhotoGetsItsThumbnailWhichGoesWithIt() {
        services.onScreen(true)
        add(Picked("a.jpg", jpeg(800, 600)), Picked("copy.jpg", jpeg(800, 600)), Picked("b.jpg", jpeg(100, 50)), Picked("none.jpg"))
        val ids = earlier.timeline().associateBy { earlier.row(it).name }
        val folder = repository.files.store.thumbnails.folder
        assertEquals(setOf(ids["a.jpg"], ids["b.jpg"]), folder.list()?.toSet())
        val sizes = listOf("a.jpg", "b.jpg", "none.jpg").map { name ->
            val photo = earlier.row(checkNotNull(ids[name]))
            runBlocking { services.thumbnails.of(photo.record.id, photo.size, photo.mimeType, pixels = 1_000) }?.let { it.width to it.height }
        }
        assertEquals(listOf(360 to 360, 50 to 50, null), sizes)

        runBlocking {
            repository.moveToTrash(listOfNotNull(ids["a.jpg"]))
            repository.erase(listOfNotNull(ids["a.jpg"]))
        }
        assertEquals(listOf(ids["b.jpg"]), folder.list()?.toList())
        File(folder, idOf(7)).writeBytes(byteArrayOf(1))
        services.start()
        eventually { folder.list()?.toList() == listOf(ids["b.jpg"]) }
    }

    /** What the app gives for a name and for a type that the picker does not say: both are in resources and lists of Android. */
    @Test
    fun aPhotoOfWhichNothingIsSaidGetsItsNameAndItsType() {
        services.onScreen(true)
        add(Picked(PickedFacts(mimeType = "image/jpeg"), byteArrayOf(1)), Picked(PickedFacts("a.JPG"), byteArrayOf(2)))
        assertEquals(mapOf("Photo" to "image/jpeg", "a.JPG" to "image/jpeg"), earlier.timeline().map(earlier::row).associate { it.name to it.mimeType })
    }

    @Test
    fun aVideoLargerThanTheLimitIsRefusedByWhatItsStorageAppSays() {
        services.onScreen(true)
        services.adds.add(FilesPicked(listOf(Picked(PickedFacts("a.mp4", "video/mp4", size = 4_000_000_001)))), null)
        assertEquals(AddProblem.TOO_LARGE, services.adds.state.await { it?.isRunning == false }?.notAdded?.single()?.problem)
    }

    // The snackbar

    @Test
    fun undoBringsPhotosBackOnceAndOnlyWhileItShows() {
        val id = earlier.photo()
        val message = trash(id) as PhotosMessage.Trashed
        assertEquals(message, snackbars.current.value)
        snackbars.undo()
        eventually { earlier.timeline() == listOf(id) }
        assertNull(snackbars.current.value)

        trash(id)
        snackbars.endUndo()
        assertNull(snackbars.current.value)
        snackbars.undo()
        stays { earlier.inTrash() == listOf(id) }
        assertNull("It stays in the trash", earlier.row(id).record.deletedAt)
    }

    @Test
    fun aRefusedUndoOffersTheSameAgain() {
        val trips = earlier.album("Trips")
        val id = earlier.photo(album = trips)
        val message = runBlocking {
            snackbars.offer(snackbars.leaveCount(), deleting = null) { repository.removeFromAlbum(trips, listOf(id))?.let(PhotosMessage::Removed) }
        } as PhotosMessage.Removed
        database.refuseWrites("album_photo")
        snackbars.undo()
        val again = snackbars.current.await { it is PhotosMessage.NotUndone } as PhotosMessage.NotUndone
        assertEquals(message.undo, again.undo)
        database.acceptWrites("album_photo")
        snackbars.undo()
        eventually { earlier.inAlbum(trips) == listOf(id) }
    }

    @Test
    fun anUndoThatCannotBeWrittenAfterALeaveIsOver() {
        val id = earlier.photo()
        trash(id)
        database.refuseWrites("photo")
        // The press counts, and then the app leaves before its write ran.
        val began = CountDownLatch(1)
        val going = CountDownLatch(1)
        services.scope.launch {
            snackbars.inTurn {
                began.countDown()
                check(going.await(60, TimeUnit.SECONDS))
            }
        }
        eventually { began.count == 0L }
        snackbars.undo()
        snackbars.endUndo()
        going.countDown()
        assertEquals(PhotosMessage.NotChanged, snackbars.current.await { it != null })
        assertEquals(listOf(id), earlier.inTrash())
    }

    // The keys, the trash and the start

    @Test
    fun theFileKeysMayBeUsedOnlyOnTheScreenAndWithTheGateOpen() {
        assertFalse("Not before a screen", isUsable())
        services.onScreen(true)
        assertTrue(isUsable())
        // Android starts the next screen before it stops the one that goes.
        services.onScreen(true)
        assertTrue(isUsable())
        services.onScreen(false)
        assertTrue(isUsable())
        isGateOpen.value = false
        assertFalse(isUsable())
        isGateOpen.value = true
        services.onScreen(false)
        assertFalse(isUsable())
    }

    /** A start, a screen that comes, and the end of the adding each look. */
    @Test
    fun whatIsTooOldInTheTrashIsErased() {
        services.phone.keepTrash(TrashTimes(seen = clock.nowMillis, from = 0))
        fun old(number: Int) = earlier.takePhoto(idOf(number), trashedAt = 0)
        old(1)
        services.start()
        eventually { earlier.inTrash().isEmpty() }
        old(2)
        stays { earlier.inTrash() == listOf(idOf(2)) }
        services.onScreen(true)
        eventually { earlier.inTrash().isEmpty() }
        old(3)
        add(Picked("a.jpg"))
        eventually { earlier.inTrash().isEmpty() }
    }

    @Test
    fun theKeyMoveRunsAtAStartAndWaitsForAnUndo() {
        services.onScreen(true)
        add(Picked("a.jpg"))
        trash(earlier.timeline().single())
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        services.start()
        stays { keys.crypto.setup.fileKeyMoveIsPending() }
        snackbars.endUndo()
        eventually { !keys.crypto.setup.fileKeyMoveIsPending() }
    }

    /** What was picked last is stored before anything is erased or sealed again, and then both go on by themselves. */
    @Test
    fun theTrashAndTheKeyMoveWaitWhilePhotosAreAdded() {
        services.onScreen(true)
        add(Picked("old.jpg"), Picked("a.jpg", byteArrayOf(2)))
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        services.phone.keepTrash(TrashTimes(seen = clock.nowMillis, from = 0))
        database.sql("UPDATE photo SET trashedAt = 0 WHERE name = 'old.jpg'")
        val old = earlier.inTrash()
        val reading = CountDownLatch(1)
        val going = CountDownLatch(1)
        val held = Picked(PickedFacts("held.jpg", "image/jpeg"), open = {
            reading.countDown()
            check(going.await(60, TimeUnit.SECONDS))
            ByteArrayInputStream(ByteArray(5))
        })
        services.adds.add(FilesPicked(listOf(held)), null)
        assertTrue(reading.await(30, TimeUnit.SECONDS))

        runBlocking { services.trash.look() }
        assertEquals(old, earlier.inTrash())
        // Its key is sealed by the old keys, and its record is not written yet: with them it would be lost.
        val move = services.scope.launch { services.keyMove.run() }
        stays { move.isActive && keys.crypto.setup.fileKeyMoveIsPending() }

        going.countDown()
        eventually { earlier.inTrash().isEmpty() && !keys.crypto.setup.fileKeyMoveIsPending() }
    }

    /** The rows of a damaged database hold keys that only the old file keys open. */
    @Test
    fun theOldFileKeysStayWhileADamagedDatabaseIsPutAside() {
        val kept = File(keyFolder, "file-key-kept")
        services.onScreen(true)
        add(Picked("a.jpg"))
        putDamagedAside(databaseFile.context, databaseFile.name, atMillis = 1)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        services.start()
        eventually { !keys.crypto.setup.fileKeyMoveIsPending() }
        assertTrue(kept.exists())
        assertTrue(runBlocking { databaseFile.delete(databaseFile.setAside().single()) })
        services.start()
        eventually { !kept.exists() }
    }

    /** An update that named another folder or file would find none of the photos on the phone, or ask again what was asked. */
    @Test
    fun theServicesKnowTheirNameTheFolderOfThePhotosAndThePhoneOnlyFile() {
        assertEquals("photos", PhotosServices.APP_NAME.toString())
        assertEquals(File(context.noBackupFilesDir, "files"), repository.files.store.folder)
        services.phone.keepOriginalsShown()
        assertEquals(1, context.getSharedPreferences("app.shkriuss.photos", 0).getInt("originals", 0))
    }

    @Test
    fun aScreenOfAnotherAppHasNoPhotos() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertThrows(IllegalStateException::class.java) { activity.photosServices }
    }
}
