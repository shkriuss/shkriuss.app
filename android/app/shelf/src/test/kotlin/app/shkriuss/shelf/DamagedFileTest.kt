package app.shkriuss.shelf

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.ShelfServices
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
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
 * Shelf on a phone whose `shelf.db` is damaged (docs/apps/water/spec.md, "A
 * damaged file"), and Settings with a file that was put aside. The work of
 * a start runs first, as in `ShelfApp`: the sweep must leave everything as
 * the fault left it ([FaultyShelfApp]). What the two answers do is in the
 * tests of `core/data` and `core/security`: here the start of the app that
 * follows them would end the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DamagedFileTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val check by lazy {
        DamagedFileCheck(compose, ShelfActivity::class.java, ShelfDatabase.FILE_NAME, fileFolder = ShelfDatabase.PHOTOS_FOLDER, settings = R.string.shelf_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file. Nor does the start delete
     * the stream of a photo, as the sweep would with an empty database.
     */
    @Test
    @Config(application = DamagedShelfApp::class)
    fun theAppStartsOnADamagedFileAndAsks() {
        check.aDamagedFileStays(R.string.shelf_damaged_title, R.string.shelf_damaged_body, R.string.shelf_damaged_start_empty)
        assertTheStreamStays()
    }

    /**
     * `shelf.db` is gone, and the stream of a photo is not. SQLite would
     * start a new database, and the sweep of this start would then delete
     * the stream.
     */
    @Test
    @Config(application = LostShelfApp::class)
    fun theAppStartsWithoutItsFileAndAsks() {
        check.theFilesOfALostDatabaseStay(R.string.shelf_lost_title, R.string.shelf_lost_body, R.string.shelf_lost_start_empty)
        assertTheStreamStays()
    }

    /**
     * `shelf.db` is gone, and its write-ahead file is not. SQLite would
     * start a new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = ShelfAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.shelf_lost_title, R.string.shelf_lost_changes_body, R.string.shelf_lost_changes_start_empty)

    /** `shelf.db` is gone, and so is all else of it. Without a word, Shelf would start as on a new phone. */
    @Test
    @Config(application = ShelfAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.shelf_lost_title, R.string.shelf_lost_nothing_body, R.string.shelf_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedShelfApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()

    /** The stream of the photo has the bytes that it had before the app started. */
    private fun assertTheStreamStays() {
        val app = ApplicationProvider.getApplicationContext<FaultyShelfApp>()
        val stream = checkNotNull(app.stream) { "The app class of this test leaves no stream" }
        assertArrayEquals("the stream changed", app.streamBytes, stream.readBytes())
    }
}

/**
 * Shelf's app class after a fault of the phone's storage, which [makeFault]
 * makes. Then it opens `shelf.db` as `ShelfApp` does, and runs the work of
 * a start to its end, as `ShelfApp` begins it: the sweep, which deletes
 * every stream that no item needs.
 */
abstract class FaultyShelfApp : UnlockedAppForTests(ShelfServices.APP_NAME), ShelfTestApp {
    /** The stream of a photo that the fault left, or null if it left none. */
    var stream: File? = null
        private set

    /** What [stream] held before the start. */
    var streamBytes: ByteArray? = null
        private set

    override val test: TestShelf by lazy {
        stream = makeFault()
        streamBytes = stream?.readBytes()
        val file = ShelfDatabase.file(this)
        TestShelf(this, database = ShelfDatabase.open(file), databaseFile = file)
    }

    /** Leaves the storage as the fault does. Returns the stream of a photo, if one is left. */
    protected abstract fun makeFault(): File?

    override fun onCreate() {
        super.onCreate()
        val services = test.services
        val jobs = services.scope.coroutineContext.job
        val before = jobs.children.toSet()
        // Only the start's own jobs: those that they leave behind, such as the key move, can run for as long as the app does.
        // While this turn lasts, the sweep waits, so the start's jobs are there and no other is.
        val ofTheStart = runBlocking {
            services.snackbars.inTurn {
                services.start()
                (jobs.children.toSet() - before).toList()
            }
        }
        runBlocking { withTimeout(START_MILLIS) { ofTheStart.joinAll() } }
    }

    private companion object {
        const val START_MILLIS = 60_000L
    }
}

/** Shelf's app class on a phone whose `shelf.db` is damaged, beside the stream of a photo. */
class DamagedShelfApp : FaultyShelfApp() {
    override fun makeFault(): File {
        writeDamaged(ShelfDatabase.file(this))
        val stream = File(noBackupFilesDir, "${ShelfDatabase.PHOTOS_FOLDER}/${UUID.randomUUID()}")
        checkNotNull(stream.parentFile).mkdirs()
        return stream.apply { writeBytes(byteArrayOf(1, 2, 3)) }
    }
}

/** Shelf's app class on a phone that lost `shelf.db`, but not the stream of a photo. */
class LostShelfApp : FaultyShelfApp() {
    override fun makeFault(): File = loseDatabase(this, ShelfDatabase.PHOTOS_FOLDER)
}

/** Shelf's app class on a phone that lost `shelf.db`, but not its write-ahead file. */
class ShelfAppWithOnlyChanges : FaultyShelfApp() {
    override fun makeFault(): File? {
        loseAllButChanges(this, ShelfDatabase.FILE_NAME)
        return null
    }
}

/** Shelf's app class on a phone that lost `shelf.db` and all else of it, after an earlier start. */
class ShelfAppWithNothingLeft : FaultyShelfApp() {
    override fun makeFault(): File? {
        loseEverything(this, ShelfDatabase.FILE_NAME)
        return null
    }
}
