package app.shkriuss.water

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.water.R
import app.shkriuss.feature.water.WaterServices
import app.shkriuss.feature.water.data.WaterDatabase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Water on a phone whose `water.db` is damaged (docs/apps/water/spec.md, "A
 * damaged file"), and Settings with a file that was put aside. What the
 * two answers do is in the tests of `core/data` and `core/security`: here
 * the start of the app that follows them would end the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DamagedFileTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val check by lazy {
        DamagedFileCheck(compose, WaterActivity::class.java, WaterDatabase.FILE_NAME, fileFolder = null, settings = R.string.water_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file.
     */
    @Test
    @Config(application = DamagedWaterApp::class)
    fun theAppStartsOnADamagedFileAndAsks() =
        check.aDamagedFileStays(R.string.water_damaged_title, R.string.water_damaged_body, R.string.water_damaged_start_empty)

    /**
     * `water.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = WaterAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.water_lost_title, R.string.water_lost_body, R.string.water_lost_start_empty)

    /** `water.db` is gone, and so is all else of it. Without a word, Water would start as on a new phone. */
    @Test
    @Config(application = WaterAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.water_lost_title, R.string.water_lost_nothing_body, R.string.water_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedWaterApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()
}

/** Water's app class on a phone whose `water.db` is damaged: it opens the file as `WaterApp` does. */
class DamagedWaterApp : UnlockedAppForTests(WaterServices.APP_NAME), WaterTestApp {
    override val test: TestWater by lazy {
        val file = WaterDatabase.file(this)
        writeDamaged(file)
        TestWater(this, database = WaterDatabase.open(file), databaseFile = file)
    }
}

/** Water's app class on a phone that lost `water.db`, but not its write-ahead file: it opens the file as `WaterApp` does. */
class WaterAppWithOnlyChanges : UnlockedAppForTests(WaterServices.APP_NAME), WaterTestApp {
    override val test: TestWater by lazy {
        loseAllButChanges(this, WaterDatabase.FILE_NAME)
        val file = WaterDatabase.file(this)
        TestWater(this, database = WaterDatabase.open(file), databaseFile = file)
    }
}

/** Water's app class on a phone that lost `water.db` and all else of it, after an earlier start: it opens the file as `WaterApp` does. */
class WaterAppWithNothingLeft : UnlockedAppForTests(WaterServices.APP_NAME), WaterTestApp {
    override val test: TestWater by lazy {
        loseEverything(this, WaterDatabase.FILE_NAME)
        val file = WaterDatabase.file(this)
        TestWater(this, database = WaterDatabase.open(file), databaseFile = file)
    }
}
