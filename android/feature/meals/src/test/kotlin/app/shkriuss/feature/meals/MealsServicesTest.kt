package app.shkriuss.feature.meals

import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.jpeg
import app.shkriuss.feature.meals.data.MealsDatabase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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
 * What the app class starts: the capture file of an earlier run goes, and
 * the sweep of every start wipes what a stop left deleted, removes every
 * part and every stream no record needs, and leaves alone the records of
 * an Undo that is still open (docs/apps/meals/spec.md, "Deleting and the
 * wipe", point 4).
 */
@RunWith(RobolectricTestRunner::class)
class MealsServicesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val database = memoryDatabase()
    private val clock = clockAt()
    private val ids = TestIdSource()
    private val keys by lazy { cryptoIn(temporary.newFolder()) }
    private val services by lazy { MealsServices(context, MealsDatabase.file(context), database, clock, ids, keys.crypto, MutableStateFlow(true), Dispatchers.Unconfined) }
    private val photos = File(context.noBackupFilesDir, MealsServices.PHOTOS_FOLDER)
    private val cameraFolder = File(context.noBackupFilesDir, MealsServices.CAMERA_FOLDER)

    @After
    fun close() {
        services.scope.cancel()
        database.close()
        photos.deleteRecursively()
        cameraFolder.deleteRecursively()
    }

    /** An earlier run of Meals, on the same database and the same folders. Its IDs are its own: use no other source beside it. */
    private fun earlierRun(): Phone = Phone(context.noBackupFilesDir, database)

    private fun nameOf(id: String): String? = runBlocking { database.meals().find(id)?.name }

    @Test
    fun aStartWipesWhatAStopLeftDeletedAndRemovesTheCaptureFileThePartsAndTheStreamsNoRecordNeeds() {
        // An earlier run of Meals deleted the meal and stopped before its Undo ended, while a photo was being made
        // and the camera app had written its file.
        val earlier = earlierRun()
        val photo = earlier.newPhoto()
        val soup = earlier.meal("Soup", photos = listOf(photo))
        runBlocking { earlier.repository.deleteMeal(soup) }
        earlier.store.part("made").writeBytes(ByteArray(10))
        earlier.store.stream("nobody").writeBytes(ByteArray(10))
        val capture = earlier.camera.newCapture().file
        capture.writeBytes(jpeg())
        stays { nameOf(soup) == "Soup" }

        services.start()

        eventually { nameOf(soup) == "" }
        eventually { photos.list().orEmpty().isEmpty() }
        eventually { !capture.exists() }
    }

    /** A start does its work beside the first screen: the camera can be open before it comes to the capture file. */
    @Test
    fun aStartLeavesTheCaptureFileThatTheCameraHasNow() {
        val capture = services.camera.newCapture().file

        services.start()

        // The sweep comes after the capture file, and holds the turn until it ends.
        runBlocking { services.snackbars.inTurn {} }
        assertTrue(capture.exists())
    }

    /** An update that named another folder would find none of the photos on the phone (docs/apps/meals/spec.md, "On this phone only"). */
    @Test
    fun thePhotosAreInTheFolderWhereEveryVersionKeepsThem() =
        assertEquals(File(context.noBackupFilesDir, "photos"), services.repository.store.folder)

    /** `core/photos` takes both from the app: another number or another address would show only on a phone. */
    @Test
    fun mealsAddsNoPhotoAt2GbAndItsCaptureFileHasTheAddressOfItsProvider() {
        services.onScreen(true)

        val added = runBlocking { services.adds.make(TestSource()) { MealLimits.MOST_ALL_PHOTO_BYTES } }

        assertEquals(PhotoProblem.AllFull, (added as PhotoAdded.Refused).problem)
        val capture = services.camera.newCapture()
        assertEquals("content://${context.packageName}.camera/${capture.file.name}", capture.uri.toString())
        assertEquals("An update that named another folder would leave a photo there", File(context.noBackupFilesDir, "camera"), capture.file.parentFile)
    }

    @Test
    fun aStartLeavesTheRecordsOfAnOpenUndo() {
        val repository = services.repository
        val photo = repository.reserveFileId().let { id ->
            photos.mkdirs()
            repository.store.stream(id).writeBytes(ByteArray(StreamLength.of(2_400).toInt()))
            NewFile(id, 2_400, Phone.WRAPPED_KEY).also(repository::keepNewFile)
        }
        val soup = runBlocking {
            services.repository.addMeal(NewMeal(MealKind.LUNCH, "Soup", DayTime(DEC_16, FIVE_PAST_ONE), "", listOf(photo)))
        }
        val message = runBlocking {
            services.snackbars.offer(services.snackbars.leaveCount()) { services.repository.deleteMeal(soup)?.let(MealsMessage::MealDeleted) }
        }
        assertTrue(message is MealsMessage.MealDeleted)

        services.start()

        stays { nameOf(soup) == "Soup" && services.repository.store.has(photo.id) }
        services.snackbars.endUndo()
        eventually { nameOf(soup) == "" }
        eventually { !services.repository.store.has(photo.id) }
    }

    @Test
    fun aSweepThatTheDatabaseRefusesLeavesTheMealForTheNextStart() {
        val earlier = earlierRun()
        val soup = earlier.meal("Soup")
        runBlocking { earlier.repository.deleteMeal(soup) }
        database.refuseWritesTo("meal")

        services.start()
        // The sweep holds the turn until it ends.
        runBlocking { services.snackbars.inTurn {} }
        assertEquals("Soup", nameOf(soup))

        database.acceptWritesTo("meal")
        runBlocking { services.repository.sweep(services.snackbars) }
        eventually { nameOf(soup) == "" }
    }
}
