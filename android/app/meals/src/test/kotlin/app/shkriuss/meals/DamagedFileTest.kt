package app.shkriuss.meals

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.data.MealsDatabase
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file. Nor does the start delete
     * the stream of a photo, as the sweep would with an empty database.
     */
    @Test
    @Config(application = DamagedMealsApp::class)
    fun theAppStartsOnADamagedFileAndAsks() {
        ActivityScenario.launch(MealsActivity::class.java).use {
            compose.waitForText(words(R.string.meals_damaged_title))
            compose.onNodeWithText(words(R.string.meals_damaged_body)).assertExists()
            compose.onNodeWithText(words(R.string.meals_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.meals_damaged_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertArrayEquals((context as DamagedMealsApp).damaged, context.getDatabasePath(MealsDatabase.FILE_NAME).readBytes())
        assertEquals(1, File(context.noBackupFilesDir, MealsServices.PHOTOS_FOLDER).list()?.size)
    }

    /**
     * `meals.db` is gone, and the stream of a photo is not. SQLite would
     * start a new database, and the sweep of this start would then delete
     * the stream.
     */
    @Test
    @Config(application = LostMealsApp::class)
    fun theAppStartsWithoutItsFileAndAsks() {
        ActivityScenario.launch(MealsActivity::class.java).use {
            compose.waitForText(words(R.string.meals_lost_title))
            compose.onNodeWithText(words(R.string.meals_lost_body)).assertExists()
            compose.onNodeWithText(words(R.string.meals_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.meals_lost_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertFalse(context.getDatabasePath(MealsDatabase.FILE_NAME).exists())
        assertEquals(1, File(context.noBackupFilesDir, MealsServices.PHOTOS_FOLDER).list()?.size)
    }

    /**
     * `meals.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = MealsAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() {
        ActivityScenario.launch(MealsActivity::class.java).use {
            compose.waitForText(words(R.string.meals_lost_title))
            compose.onNodeWithText(words(R.string.meals_lost_changes_body)).assertExists()
            compose.onNodeWithText(words(R.string.meals_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.meals_lost_changes_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        val file = context.getDatabasePath(MealsDatabase.FILE_NAME)
        assertFalse(file.exists())
        assertArrayEquals((context as MealsAppWithOnlyChanges).left, File("${file.path}-wal").readBytes())
    }

    /** `meals.db` is gone, and so is all else of it. Without a word, Meals would start as on a new phone. */
    @Test
    @Config(application = MealsAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() {
        ActivityScenario.launch(MealsActivity::class.java).use {
            compose.waitForText(words(R.string.meals_lost_title))
            compose.onNodeWithText(words(R.string.meals_lost_nothing_body)).assertExists()
            compose.onNodeWithText(words(R.string.meals_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.meals_lost_nothing_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertFalse(context.getDatabasePath(MealsDatabase.FILE_NAME).exists())
    }

    @Test
    @Config(application = UnlockedMealsApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() {
        putDamagedAside(context, MealsDatabase.FILE_NAME, THE_DAY_BEFORE)
        ActivityScenario.launch(MealsActivity::class.java).use {
            compose.tap(R.string.meals_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
            compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
            compose.tap(SecurityR.string.sec_damaged_delete_confirm)
            compose.waitForGone(hasText(words(SecurityR.string.sec_damaged_section)))
        }

        assertEquals(0, File(context.noBackupFilesDir, "shk-damaged").listFiles().orEmpty().size)
    }

    private companion object {
        /** 15 November 2026, 12:00 UTC. */
        const val THE_DAY_BEFORE = 1_794_744_000_000L
    }
}

/** Meals' app class on a phone whose `meals.db` is damaged: it opens the file as `MealsApp` does. */
class DamagedMealsApp : UnlockedAppForTests(MealsServices.APP_NAME), MealsTestApp {
    /** The bytes of the damaged file. */
    lateinit var damaged: ByteArray
        private set

    override val test: TestMeals by lazy {
        val file = MealsDatabase.file(this)
        damaged = writeDamaged(file)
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
    /** The bytes of the write-ahead file. */
    lateinit var left: ByteArray
        private set

    override val test: TestMeals by lazy {
        left = loseAllButChanges(this, MealsDatabase.FILE_NAME).readBytes()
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
