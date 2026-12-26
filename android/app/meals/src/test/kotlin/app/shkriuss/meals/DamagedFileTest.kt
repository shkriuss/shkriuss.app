package app.shkriuss.meals

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Meals on a phone whose `meals.db` is damaged (docs/apps/water/spec.md, "A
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
        DamagedFileCheck(compose, MealsActivity::class.java, MealsDatabase.FILE_NAME, fileFolder = MealsServices.PHOTOS_FOLDER, settings = R.string.meals_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file. Nor does the start delete
     * the stream of a photo, as the sweep would with an empty database.
     */
    @Test
    @Config(application = DamagedMealsApp::class)
    fun theAppStartsOnADamagedFileAndAsks() =
        check.aDamagedFileStays(R.string.meals_damaged_title, R.string.meals_damaged_body, R.string.meals_damaged_start_empty)

    /**
     * `meals.db` is gone, and the stream of a photo is not. SQLite would
     * start a new database, and the sweep of this start would then delete
     * the stream.
     */
    @Test
    @Config(application = LostMealsApp::class)
    fun theAppStartsWithoutItsFileAndAsks() =
        check.theFilesOfALostDatabaseStay(R.string.meals_lost_title, R.string.meals_lost_body, R.string.meals_lost_start_empty)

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
}

/** Meals' app class on a phone whose `meals.db` is damaged: it opens the file as `MealsApp` does. */
class DamagedMealsApp : UnlockedAppForTests(MealsServices.APP_NAME), MealsTestApp {
    override val test: TestMeals by lazy {
        val file = MealsDatabase.file(this)
        writeDamaged(file)
        File(noBackupFilesDir, MealsServices.PHOTOS_FOLDER).mkdirs()
        File(noBackupFilesDir, "${MealsServices.PHOTOS_FOLDER}/${UUID.randomUUID()}").writeBytes(byteArrayOf(1))
        TestMeals(this, database = MealsDatabase.open(file), databaseFile = file)
    }
}

/** Meals' app class on a phone that lost `meals.db`, but not the stream of a photo: it opens the file as `MealsApp` does. */
class LostMealsApp : UnlockedAppForTests(MealsServices.APP_NAME), MealsTestApp {
    override val test: TestMeals by lazy {
        loseDatabase(this, MealsServices.PHOTOS_FOLDER)
        val file = MealsDatabase.file(this)
        TestMeals(this, database = MealsDatabase.open(file), databaseFile = file)
    }
}

/** Meals' app class on a phone that lost `meals.db`, but not its write-ahead file: it opens the file as `MealsApp` does. */
class MealsAppWithOnlyChanges : UnlockedAppForTests(MealsServices.APP_NAME), MealsTestApp {
    override val test: TestMeals by lazy {
        loseAllButChanges(this, MealsDatabase.FILE_NAME)
        val file = MealsDatabase.file(this)
        TestMeals(this, database = MealsDatabase.open(file), databaseFile = file)
    }
}

/** Meals' app class on a phone that lost `meals.db` and all else of it, after an earlier start: it opens the file as `MealsApp` does. */
class MealsAppWithNothingLeft : UnlockedAppForTests(MealsServices.APP_NAME), MealsTestApp {
    override val test: TestMeals by lazy {
        loseEverything(this, MealsDatabase.FILE_NAME)
        val file = MealsDatabase.file(this)
        TestMeals(this, database = MealsDatabase.open(file), databaseFile = file)
    }
}
