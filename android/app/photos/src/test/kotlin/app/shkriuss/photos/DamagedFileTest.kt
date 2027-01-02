package app.shkriuss.photos

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.PhotosServices
import app.shkriuss.feature.photos.data.PhotosDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Photos on a phone whose `photos.db` is damaged (docs/apps/water/spec.md, "A
 * damaged file"), and Settings with a file that was put aside. The work of
 * a start runs first, as in `PhotosApp`: the sweep must leave everything as
 * the fault left it ([FaultyPhotosApp]). What the two answers do is in the
 * tests of `core/data` and `core/security`: here the start of the app that
 * follows them would end the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DamagedFileTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val check by lazy {
        DamagedFileCheck(compose, PhotosActivity::class.java, PhotosDatabase.FILE_NAME, fileFolder = PhotosDatabase.FILES_FOLDER, settings = R.string.photos_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file. Nor does the start delete
     * the stream of a file, as the sweep would with an empty database.
     */
    @Test
    @Config(application = DamagedPhotosApp::class)
    fun theAppStartsOnADamagedFileAndAsks() {
        check.aDamagedFileStays(R.string.photos_damaged_title, R.string.photos_damaged_body, R.string.photos_damaged_start_empty)
        assertTheStreamStays()
    }

    /**
     * `photos.db` is gone, and the stream of a file is not. SQLite would
     * start a new database, and the sweep of this start would then delete
     * the stream.
     */
    @Test
    @Config(application = LostPhotosApp::class)
    fun theAppStartsWithoutItsFileAndAsks() {
        check.theFilesOfALostDatabaseStay(R.string.photos_lost_title, R.string.photos_lost_body, R.string.photos_lost_start_empty)
        assertTheStreamStays()
    }

    /**
     * `photos.db` is gone, and its write-ahead file is not. SQLite would
     * start a new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = PhotosAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.photos_lost_title, R.string.photos_lost_changes_body, R.string.photos_lost_changes_start_empty)

    /** `photos.db` is gone, and so is all else of it. Without a word, Photos would start as on a new phone. */
    @Test
    @Config(application = PhotosAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.photos_lost_title, R.string.photos_lost_nothing_body, R.string.photos_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedPhotosApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()

    /** The stream of the file has the bytes that it had before the app started. */
    private fun assertTheStreamStays() {
        val app = ApplicationProvider.getApplicationContext<FaultyPhotosApp>()
        val stream = checkNotNull(app.stream) { "The app class of this test leaves no stream" }
        assertArrayEquals("the stream changed", app.streamBytes, stream.readBytes())
    }
}

/**
 * Photos' app class after a fault of the phone's storage, which [makeFault]
 * makes. Then it opens `photos.db` as `PhotosApp` does, and runs the work of
 * a start to its end, as `PhotosApp` begins it: the sweep, which deletes
 * every stream that no record needs.
 */
abstract class FaultyPhotosApp : UnlockedAppForTests(PhotosServices.APP_NAME), PhotosTestApp {
    /** The stream of a file that the fault left, or null if it left none. */
    var stream: File? = null
        private set

    /** What [stream] held before the start. */
    var streamBytes: ByteArray? = null
        private set

    override val test: TestPhotos by lazy {
        stream = makeFault()
        streamBytes = stream?.readBytes()
        val file = PhotosDatabase.file(this)
        TestPhotos(this, database = PhotosDatabase.open(file), databaseFile = file)
    }

    /** Leaves the storage as the fault does. Returns the stream of a file, if one is left. */
    protected abstract fun makeFault(): File?

    override fun onCreate() {
        super.onCreate()
        test.services.start()
        runBlocking { withTimeout(START_MILLIS) { checkNotNull(test.services.workOfTheStart).join() } }
    }

    private companion object {
        const val START_MILLIS = 60_000L
    }
}

/** Photos' app class on a phone whose `photos.db` is damaged, beside the stream of a file. */
class DamagedPhotosApp : FaultyPhotosApp() {
    override fun makeFault(): File {
        writeDamaged(PhotosDatabase.file(this))
        val stream = File(noBackupFilesDir, "${PhotosDatabase.FILES_FOLDER}/${UUID.randomUUID()}")
        checkNotNull(stream.parentFile).mkdirs()
        return stream.apply { writeBytes(byteArrayOf(1, 2, 3)) }
    }
}

/** Photos' app class on a phone that lost `photos.db`, but not the stream of a file. */
class LostPhotosApp : FaultyPhotosApp() {
    override fun makeFault(): File = loseDatabase(this, PhotosDatabase.FILES_FOLDER)
}

/** Photos' app class on a phone that lost `photos.db`, but not its write-ahead file. */
class PhotosAppWithOnlyChanges : FaultyPhotosApp() {
    override fun makeFault(): File? {
        loseAllButChanges(this, PhotosDatabase.FILE_NAME)
        return null
    }
}

/** Photos' app class on a phone that lost `photos.db` and all else of it, after an earlier start. */
class PhotosAppWithNothingLeft : FaultyPhotosApp() {
    override fun makeFault(): File? {
        loseEverything(this, PhotosDatabase.FILE_NAME)
        return null
    }
}
