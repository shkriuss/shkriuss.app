package app.shkriuss.repairs

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsServices
import app.shkriuss.feature.repairs.data.RepairsDatabase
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
 * Repairs on a phone whose `repairs.db` is damaged or lost
 * (docs/apps/water/spec.md, "A damaged file"), and Settings with a file
 * that was put aside. The work of a start runs first, as in `RepairsApp`:
 * the sweep must leave everything as the fault left it ([FaultyRepairsApp]).
 * What the two answers do is in the tests of `core/data` and
 * `core/security`: here the start of the app that follows them would end
 * the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DamagedFileTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val check by lazy {
        DamagedFileCheck(
            compose,
            RepairsActivity::class.java,
            RepairsDatabase.FILE_NAME,
            fileFolder = RepairsDatabase.PHOTOS_FOLDER,
            settings = R.string.repairs_settings,
        )
    }

    /** Nothing of Repairs' own shows, and neither the start nor a no to "Start empty?" changes a byte of the file, or of a photo. */
    @Test
    @Config(application = DamagedRepairsApp::class)
    fun repairsStartsOnADamagedFileAndAsks() {
        check.aDamagedFileStays(R.string.repairs_damaged_title, R.string.repairs_damaged_body, R.string.repairs_damaged_start_empty)
        assertTheStreamStays()
    }

    /** `repairs.db` is gone, and the stream of a photo is not. With a new, empty database the sweep would delete it. */
    @Test
    @Config(application = LostRepairsApp::class)
    fun repairsStartsWithoutItsFileAndAsks() {
        check.theFilesOfALostDatabaseStay(R.string.repairs_lost_title, R.string.repairs_lost_body, R.string.repairs_lost_start_empty)
        assertTheStreamStays()
    }

    /** `repairs.db` is gone, and its write-ahead file is not. SQLite would delete that with a new database. */
    @Test
    @Config(application = RepairsAppWithOnlyChanges::class)
    fun repairsStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.repairs_lost_title, R.string.repairs_lost_changes_body, R.string.repairs_lost_changes_start_empty)

    /** `repairs.db` is gone, and so is all else of it. Without a word, Repairs would start as on a new phone. */
    @Test
    @Config(application = RepairsAppWithNothingLeft::class)
    fun repairsStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.repairs_lost_title, R.string.repairs_lost_nothing_body, R.string.repairs_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedRepairsApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()

    /** The stream of the photo has the bytes that it had before Repairs started. */
    private fun assertTheStreamStays() {
        val app = ApplicationProvider.getApplicationContext<FaultyRepairsApp>()
        val stream = checkNotNull(app.stream) { "The app class of this test leaves no stream" }
        assertArrayEquals("the stream changed", app.streamBytes, stream.readBytes())
    }
}

/**
 * Repairs' app class after a fault of the phone's storage, which
 * [makeFault] makes. Then it opens `repairs.db` as `RepairsApp` does, and
 * runs the work of a start to its end: the sweep, which deletes every
 * stream that no entry needs, and the reminders.
 */
abstract class FaultyRepairsApp : UnlockedAppForTests(RepairsServices.APP_NAME), RepairsTestApp {
    /** The stream of a photo that the fault left, or null if it left none. */
    var stream: File? = null
        private set

    /** What [stream] held before the start. */
    var streamBytes: ByteArray? = null
        private set

    override val test: RepairsForTests<FaultyRepairsApp> by lazy {
        stream = makeFault()
        streamBytes = stream?.readBytes()
        val file = RepairsDatabase.file(this)
        RepairsForTests(this, database = RepairsDatabase.open(file), databaseFile = file)
    }

    /** Leaves the storage as the fault does. Returns the stream of a photo, if one is left. */
    protected abstract fun makeFault(): File?

    override fun onCreate() {
        super.onCreate()
        runBlocking { withTimeout(WAIT_MILLIS) { test.services.start().join() } }
        test.notify.start()
    }
}

/** Repairs' app class on a phone whose `repairs.db` is damaged, beside the stream of a photo. */
class DamagedRepairsApp : FaultyRepairsApp() {
    override fun makeFault(): File {
        writeDamaged(RepairsDatabase.file(this))
        val stream = File(noBackupFilesDir, "${RepairsDatabase.PHOTOS_FOLDER}/${UUID.randomUUID()}")
        checkNotNull(stream.parentFile).mkdirs()
        return stream.apply { writeBytes(byteArrayOf(1, 2, 3)) }
    }
}

/** Repairs' app class on a phone that lost `repairs.db`, but not the stream of a photo. */
class LostRepairsApp : FaultyRepairsApp() {
    override fun makeFault(): File = loseDatabase(this, RepairsDatabase.PHOTOS_FOLDER)
}

/** Repairs' app class on a phone that lost `repairs.db`, but not its write-ahead file. */
class RepairsAppWithOnlyChanges : FaultyRepairsApp() {
    override fun makeFault(): File? {
        loseAllButChanges(this, RepairsDatabase.FILE_NAME)
        return null
    }
}

/** Repairs' app class on a phone that lost `repairs.db` and all else of it, after an earlier start. */
class RepairsAppWithNothingLeft : FaultyRepairsApp() {
    override fun makeFault(): File? {
        loseEverything(this, RepairsDatabase.FILE_NAME)
        return null
    }
}
