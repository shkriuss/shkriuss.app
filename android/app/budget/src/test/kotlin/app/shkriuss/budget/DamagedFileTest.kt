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
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

/**
 * Budget's app class after a fault of the phone's storage, which
 * [makeFault] makes. Then it opens `budget.db` as `BudgetApp` does, and
 * runs the work of a start to its end, as `BudgetApp` begins it: the
 * sweep, which writes to the database and cuts the write-ahead file.
 */
abstract class FaultyBudgetApp : UnlockedAppForTests(BudgetServices.APP_NAME), BudgetTestApp {
    private val work = DatabaseGate()

    override val test: TestBudget by lazy {
        makeFault()
        val file = BudgetDatabase.file(this)
        TestBudget(this, database = BudgetDatabase.open(file), databaseFile = file, work = work)
    }

    /** Leaves the storage as the fault does. */
    protected abstract fun makeFault()

    override fun onCreate() {
        super.onCreate()
        val jobs = test.services.scope.coroutineContext.job
        val before = jobs.children.toSet()
        // Held until the jobs of the start are known: a job that they start, such as a later try of a checkpoint, is not waited for.
        work.close()
        test.services.start()
        val ofTheStart = jobs.children.toSet() - before
        check(ofTheStart.isNotEmpty()) { "The start has no work" }
        work.open()
        runBlocking { withTimeout(START_MILLIS) { ofTheStart.joinAll() } }
    }

    private companion object {
        const val START_MILLIS = 20_000L
    }
}

/** Budget's app class on a phone whose `budget.db` is damaged. */
class DamagedBudgetApp : FaultyBudgetApp() {
    override fun makeFault() {
        writeDamaged(BudgetDatabase.file(this))
    }
}

/** Budget's app class on a phone that lost `budget.db`, but not its write-ahead file. */
class BudgetAppWithOnlyChanges : FaultyBudgetApp() {
    override fun makeFault() {
        loseAllButChanges(this, BudgetDatabase.FILE_NAME)
    }
}

/** Budget's app class on a phone that lost `budget.db` and all else of it, after an earlier start. */
class BudgetAppWithNothingLeft : FaultyBudgetApp() {
    override fun makeFault() {
        loseEverything(this, BudgetDatabase.FILE_NAME)
    }
}
