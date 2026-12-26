package app.shkriuss.budget

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.budget.BudgetServices
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.data.BudgetDatabase
import java.io.File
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
 * Budget on a phone whose `budget.db` is damaged (docs/apps/water/spec.md, "A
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
     * "Start empty?" changes a byte of the file.
     */
    @Test
    @Config(application = DamagedBudgetApp::class)
    fun theAppStartsOnADamagedFileAndAsks() {
        ActivityScenario.launch(BudgetActivity::class.java).use {
            compose.waitForText(words(R.string.budget_damaged_title))
            compose.onNodeWithText(words(R.string.budget_damaged_body)).assertExists()
            compose.onNodeWithText(words(R.string.budget_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.budget_damaged_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertArrayEquals((context as DamagedBudgetApp).damaged, context.getDatabasePath(BudgetDatabase.FILE_NAME).readBytes())
    }

    /**
     * `budget.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = BudgetAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() {
        ActivityScenario.launch(BudgetActivity::class.java).use {
            compose.waitForText(words(R.string.budget_lost_title))
            compose.onNodeWithText(words(R.string.budget_lost_body)).assertExists()
            compose.onNodeWithText(words(R.string.budget_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.budget_lost_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        val file = context.getDatabasePath(BudgetDatabase.FILE_NAME)
        assertFalse(file.exists())
        assertArrayEquals((context as BudgetAppWithOnlyChanges).left, File("${file.path}-wal").readBytes())
    }

    /** `budget.db` is gone, and so is all else of it. Without a word, Budget would start as on a new phone. */
    @Test
    @Config(application = BudgetAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() {
        ActivityScenario.launch(BudgetActivity::class.java).use {
            compose.waitForText(words(R.string.budget_lost_title))
            compose.onNodeWithText(words(R.string.budget_lost_nothing_body)).assertExists()
            compose.onNodeWithText(words(R.string.budget_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.budget_lost_nothing_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertFalse(context.getDatabasePath(BudgetDatabase.FILE_NAME).exists())
    }

    @Test
    @Config(application = UnlockedBudgetApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() {
        putDamagedAside(context, BudgetDatabase.FILE_NAME, THE_DAY_BEFORE)
        ActivityScenario.launch(BudgetActivity::class.java).use {
            compose.tap(R.string.budget_settings)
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

/** Budget's app class on a phone whose `budget.db` is damaged: it opens the file as `BudgetApp` does. */
class DamagedBudgetApp : UnlockedAppForTests(BudgetServices.APP_NAME), BudgetTestApp {
    /** The bytes of the damaged file. */
    lateinit var damaged: ByteArray
        private set

    override val test: TestBudget by lazy {
        val file = BudgetDatabase.file(this)
        damaged = writeDamaged(file)
        TestBudget(this, database = BudgetDatabase.open(file), databaseFile = file)
    }
}

/** Budget's app class on a phone that lost `budget.db`, but not its write-ahead file: it opens the file as `BudgetApp` does. */
class BudgetAppWithOnlyChanges : UnlockedAppForTests(BudgetServices.APP_NAME), BudgetTestApp {
    /** The bytes of the write-ahead file. */
    lateinit var left: ByteArray
        private set

    override val test: TestBudget by lazy {
        left = loseAllButChanges(this, BudgetDatabase.FILE_NAME).readBytes()
        val file = BudgetDatabase.file(this)
        TestBudget(this, database = BudgetDatabase.open(file), databaseFile = file)
    }
}

/** Budget's app class on a phone that lost `budget.db` and all else of it, after an earlier start: it opens the file as `BudgetApp` does. */
class BudgetAppWithNothingLeft : UnlockedAppForTests(BudgetServices.APP_NAME), BudgetTestApp {
    override val test: TestBudget by lazy {
        loseEverything(this, BudgetDatabase.FILE_NAME)
        val file = BudgetDatabase.file(this)
        TestBudget(this, database = BudgetDatabase.open(file), databaseFile = file)
    }
}
