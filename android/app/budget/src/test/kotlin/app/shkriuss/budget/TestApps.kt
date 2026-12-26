package app.shkriuss.budget

import android.app.Application
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.AppLockOnForTests
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.NewAppForTests
import app.shkriuss.core.testing.StoppedSetupAppForTests
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.budget.BudgetHost
import app.shkriuss.feature.budget.BudgetServices
import app.shkriuss.feature.budget.data.BudgetDatabase
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/** The name of the app in keys, as `BudgetApp` has it. */
private val BUDGET: AppName = BudgetServices.APP_NAME

/** The time the tests start at: Wednesday 16 December 2026 at 09:30, as in the spec's examples. */
val THE_TIME: LocalDateTime = LocalDateTime.of(2026, 12, 16, 9, 30)

/**
 * What Budget's screens get from the app class, on a database in memory,
 * with a clock the test controls. The database's work runs through
 * [databaseWork], which a test can close.
 */
class TestBudget(
    app: Application,
    val clock: TestClock = TestClock(THE_TIME.toInstant(ZoneOffset.UTC).toEpochMilli()),
    val databaseWork: DatabaseGate = DatabaseGate(),
    val database: BudgetDatabase = inMemoryTestDatabaseBuilder<BudgetDatabase>(app)
        .setQueryCoroutineContext(databaseWork)
        .addCallback(SecureDelete)
        .build(),
    val ids: TestIdSource = TestIdSource(),
    /** The Sync app on the phone of the test. Not installed, unless the test says otherwise. */
    val syncApp: FakeSyncApp = FakeSyncApp(),
    /** The file of [database], when the test keeps one, and of the question about a damaged file. */
    databaseFile: DatabaseFile = BudgetDatabase.file(app),
    /** Where the services do their work: as in the app, unless the test holds it with a [DatabaseGate]. */
    work: CoroutineContext = Dispatchers.IO,
) {
    /** What the app class hands to the screens. */
    val services: BudgetServices =
        BudgetServices(app, databaseFile, database, clock, ids, (app as SecurityHost).crypto, work, zone = { ZoneOffset.UTC }, syncApp = syncApp)
}

/** The app class of every test of the screens. */
interface BudgetTestApp : BudgetHost {
    /** The database, the clock and the services of the test. */
    val test: TestBudget

    override val budget: BudgetServices
        get() = test.services
}

/**
 * Budget's app class for the check that every screen is behind the app
 * lock: locked from the start, with what `BudgetApp` hands to the screens.
 */
class LockedBudgetApp : LockedAppForTests(BUDGET), BudgetTestApp {
    override val test: TestBudget by lazy { TestBudget(this) }
}

/**
 * Budget's app class for the check that every sheet, dialog and menu is
 * behind the app lock: the app lock is on and the app is open, so a test
 * can open a sheet or a dialog, then lock the app.
 */
class AppLockOnBudgetApp : AppLockOnForTests(BUDGET), BudgetTestApp {
    override val test: TestBudget by lazy { TestBudget(this) }
}

/** Budget's app class with the app lock off, for screenshots and tests of the screens. */
class UnlockedBudgetApp : UnlockedAppForTests(BUDGET), BudgetTestApp {
    override val test: TestBudget by lazy { TestBudget(this) }
}

/**
 * Budget's app class with no recovery key yet, as right after Budget was
 * installed, for what Settings shows before the recovery key is first
 * needed (Water's spec, "The recovery key when first needed").
 */
class NewBudgetApp : NewAppForTests(BUDGET), BudgetTestApp {
    override val test: TestBudget by lazy { TestBudget(this) }
}

/** Budget's app class after a setup of the recovery key that stopped half way. */
class StoppedSetupBudgetApp : StoppedSetupAppForTests(BUDGET), BudgetTestApp {
    override val test: TestBudget by lazy { TestBudget(this) }
}
