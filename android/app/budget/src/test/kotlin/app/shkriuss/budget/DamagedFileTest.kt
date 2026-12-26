package app.shkriuss.budget

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.budget.BudgetServices
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.data.BudgetDatabase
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

    private val check by lazy {
        DamagedFileCheck(compose, BudgetActivity::class.java, BudgetDatabase.FILE_NAME, fileFolder = null, settings = R.string.budget_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file.
     */
    @Test
    @Config(application = DamagedBudgetApp::class)
    fun theAppStartsOnADamagedFileAndAsks() =
        check.aDamagedFileStays(R.string.budget_damaged_title, R.string.budget_damaged_body, R.string.budget_damaged_start_empty)

    /**
     * `budget.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = BudgetAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.budget_lost_title, R.string.budget_lost_body, R.string.budget_lost_start_empty)

    /** `budget.db` is gone, and so is all else of it. Without a word, Budget would start as on a new phone. */
    @Test
    @Config(application = BudgetAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.budget_lost_title, R.string.budget_lost_nothing_body, R.string.budget_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedBudgetApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()
}

/** Budget's app class on a phone whose `budget.db` is damaged: it opens the file as `BudgetApp` does. */
class DamagedBudgetApp : UnlockedAppForTests(BudgetServices.APP_NAME), BudgetTestApp {
    override val test: TestBudget by lazy {
        val file = BudgetDatabase.file(this)
        writeDamaged(file)
        TestBudget(this, database = BudgetDatabase.open(file), databaseFile = file)
    }
}

/** Budget's app class on a phone that lost `budget.db`, but not its write-ahead file: it opens the file as `BudgetApp` does. */
class BudgetAppWithOnlyChanges : UnlockedAppForTests(BudgetServices.APP_NAME), BudgetTestApp {
    override val test: TestBudget by lazy {
        loseAllButChanges(this, BudgetDatabase.FILE_NAME)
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
