package app.shkriuss.meals

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.data.MealsDatabase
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
 * Meals on a phone whose `meals.db` is damaged (docs/apps/water/spec.md, "A
 * damaged file"), and Settings with a file that was put aside. The work of
 * a start runs first, as in `MealsApp`: the sweep must leave everything as
 * the fault left it ([FaultyMealsApp]). What the two answers do is in the
 * tests of `core/data` and `core/security`: here the start of the app that
 * follows them would end the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DamagedFileTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val check by lazy {
        DamagedFileCheck(compose, MealsActivity::class.java, MealsDatabase.FILE_NAME, fileFolder = MealsServices.PHOTOS_FOLDER, settings = R.string.meals_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file. Nor does the start delete
     * the stream of a photo, as the sweep would with an empty database.
     */
    @Test
    @Config(application = DamagedMealsApp::class)
    fun theAppStartsOnADamagedFileAndAsks() {
        check.aDamagedFileStays(R.string.meals_damaged_title, R.string.meals_damaged_body, R.string.meals_damaged_start_empty)
        assertTheStreamStays()
    }

    /**
     * `meals.db` is gone, and the stream of a photo is not. SQLite would
     * start a new database, and the sweep of this start would then delete
     * the stream.
     */
    @Test
    @Config(application = LostMealsApp::class)
    fun theAppStartsWithoutItsFileAndAsks() {
        check.theFilesOfALostDatabaseStay(R.string.meals_lost_title, R.string.meals_lost_body, R.string.meals_lost_start_empty)
        assertTheStreamStays()
    }

    /**
     * `meals.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = MealsAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.meals_lost_title, R.string.meals_lost_changes_body, R.string.meals_lost_changes_start_empty)

    /** `meals.db` is gone, and so is all else of it. Without a word, Meals would start as on a new phone. */
    @Test
    @Config(application = MealsAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.meals_lost_title, R.string.meals_lost_nothing_body, R.string.meals_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedMealsApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()

    /** The stream of the photo has the bytes that it had before the app started. */
    private fun assertTheStreamStays() {
        val app = ApplicationProvider.getApplicationContext<FaultyMealsApp>()
        val stream = checkNotNull(app.stream) { "The app class of this test leaves no stream" }
        assertArrayEquals("the stream changed", app.streamBytes, stream.readBytes())
    }
}

/**
 * Meals' app class after a fault of the phone's storage, which [makeFault]
 * makes. Then it opens `meals.db` as `MealsApp` does, and runs the work of
 * a start to its end, as `MealsApp` begins it: the sweep, which deletes
 * every stream that no meal needs.
 */
abstract class FaultyMealsApp : UnlockedAppForTests(MealsServices.APP_NAME), MealsTestApp {
    /** The stream of a photo that the fault left, or null if it left none. */
    var stream: File? = null
        private set

    /** What [stream] held before the start. */
    var streamBytes: ByteArray? = null
        private set

    /** What the work of the services goes through. */
    private val gate = DatabaseGate()

    override val test: TestMeals by lazy {
        stream = makeFault()
        streamBytes = stream?.readBytes()
        val file = MealsDatabase.file(this)
        TestMeals(this, database = MealsDatabase.open(file), work = CountedWork(gate), databaseFile = file)
    }

    /** Leaves the storage as the fault does. Returns the stream of a photo, if one is left. */
    protected abstract fun makeFault(): File?

    override fun onCreate() {
        super.onCreate()
        val jobs = test.services.scope.coroutineContext.job
        val before = jobs.children.toSet()
        // Held until the jobs of the start are known: a job that they start, such as a later try of a checkpoint, is not waited for.
        gate.close()
        val withoutEnd = test.services.start()
        val ofTheStart = jobs.children.toSet() - before - withoutEnd
        check(ofTheStart.isNotEmpty()) { "The start has no work" }
        gate.open()
        runBlocking { withTimeout(START_MILLIS) { ofTheStart.joinAll() } }
    }

    private companion object {
        const val START_MILLIS = 20_000L
    }
}

/** Meals' app class on a phone whose `meals.db` is damaged, beside the stream of a photo. */
class DamagedMealsApp : FaultyMealsApp() {
    override fun makeFault(): File {
        writeDamaged(MealsDatabase.file(this))
        val stream = File(noBackupFilesDir, "${MealsServices.PHOTOS_FOLDER}/${UUID.randomUUID()}")
        checkNotNull(stream.parentFile).mkdirs()
        return stream.apply { writeBytes(byteArrayOf(1, 2, 3)) }
    }
}

/** Meals' app class on a phone that lost `meals.db`, but not the stream of a photo. */
class LostMealsApp : FaultyMealsApp() {
    override fun makeFault(): File = loseDatabase(this, MealsServices.PHOTOS_FOLDER)
}

/** Meals' app class on a phone that lost `meals.db`, but not its write-ahead file. */
class MealsAppWithOnlyChanges : FaultyMealsApp() {
    override fun makeFault(): File? {
        loseAllButChanges(this, MealsDatabase.FILE_NAME)
        return null
    }
}

/** Meals' app class on a phone that lost `meals.db` and all else of it, after an earlier start. */
class MealsAppWithNothingLeft : FaultyMealsApp() {
    override fun makeFault(): File? {
        loseEverything(this, MealsDatabase.FILE_NAME)
        return null
    }
}
