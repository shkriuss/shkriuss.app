package app.shkriuss.trades

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.trades.TradesServices
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.data.TradesDatabase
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
 * Trades on a phone whose `trades.db` is damaged (docs/apps/water/spec.md, "A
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
        DamagedFileCheck(compose, TradesActivity::class.java, TradesDatabase.FILE_NAME, fileFolder = null, settings = R.string.trades_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file.
     */
    @Test
    @Config(application = DamagedTradesApp::class)
    fun theAppStartsOnADamagedFileAndAsks() =
        check.aDamagedFileStays(R.string.trades_damaged_title, R.string.trades_damaged_body, R.string.trades_damaged_start_empty)

    /**
     * `trades.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = TradesAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.trades_lost_title, R.string.trades_lost_body, R.string.trades_lost_start_empty)

    /** `trades.db` is gone, and so is all else of it. Without a word, Trades would start as on a new phone. */
    @Test
    @Config(application = TradesAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.trades_lost_title, R.string.trades_lost_nothing_body, R.string.trades_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedTradesApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()
}

/**
 * Trades's app class after a fault of the phone's storage, which
 * [makeFault] makes. Then it opens `trades.db` as `TradesApp` does, and
 * runs the work of a start to its end, as `TradesApp` begins it: the
 * sweep, which writes to the database and cuts the write-ahead file.
 */
abstract class FaultyTradesApp : UnlockedAppForTests(TradesServices.APP_NAME), TradesTestApp {
    private val work = DatabaseGate()

    override val test: TestTrades by lazy {
        makeFault()
        val file = TradesDatabase.file(this)
        TestTrades(this, database = TradesDatabase.open(file), databaseFile = file, work = work)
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

/** Trades's app class on a phone whose `trades.db` is damaged. */
class DamagedTradesApp : FaultyTradesApp() {
    override fun makeFault() {
        writeDamaged(TradesDatabase.file(this))
    }
}

/** Trades's app class on a phone that lost `trades.db`, but not its write-ahead file. */
class TradesAppWithOnlyChanges : FaultyTradesApp() {
    override fun makeFault() {
        loseAllButChanges(this, TradesDatabase.FILE_NAME)
    }
}

/** Trades's app class on a phone that lost `trades.db` and all else of it, after an earlier start. */
class TradesAppWithNothingLeft : FaultyTradesApp() {
    override fun makeFault() {
        loseEverything(this, TradesDatabase.FILE_NAME)
    }
}
