package app.shkriuss.trades

import android.app.Application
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
import app.shkriuss.feature.trades.TradesHost
import app.shkriuss.feature.trades.TradesServices
import app.shkriuss.feature.trades.data.TradesDatabase
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** New Year's Eve 2026, a Thursday, a minute before midnight, so that the next minute is another year. */
val NEW_YEARS_EVE: LocalDateTime = LocalDate.of(2026, 12, 31).atTime(23, 59)

/**
 * What `TradesApp` gives its activity, on a database in memory and on a
 * clock that the test moves. What the database and the services do goes
 * through [databaseWork] and [work], which a test can close.
 */
class TestTrades(
    app: Application,
    val databaseWork: DatabaseGate = DatabaseGate(),
    val work: DatabaseGate = DatabaseGate(),
    val database: TradesDatabase = inMemoryTestDatabaseBuilder<TradesDatabase>(app)
        .setQueryCoroutineContext(databaseWork)
        .addCallback(SecureDelete)
        .build(),
    /** The file of [database], when the test keeps one, and of the question about a damaged file. */
    databaseFile: DatabaseFile = TradesDatabase.file(app),
    /** The Sync app on the phone of the test. Not installed, unless the test says otherwise. */
    val syncApp: FakeSyncApp = FakeSyncApp(),
) {
    val clock: TestClock = TestClock(NEW_YEARS_EVE.toInstant(ZoneOffset.UTC).toEpochMilli())
    val services: TradesServices =
        TradesServices(app, databaseFile, database, clock, TestIdSource(), (app as SecurityHost).crypto, work, zone = { ZoneOffset.UTC }, syncApp = syncApp)
}

/** The app class of every test of the screens. */
interface TradesTestApp : TradesHost {
    /** The database, the clock and the services of the test. */
    val test: TestTrades

    override val trades: TradesServices
        get() = test.services
}

/** Trades with the app lock on, and locked from the start. */
class LockedTradesApp : LockedAppForTests(TradesServices.APP_NAME), TradesTestApp {
    override val test: TestTrades by lazy { TestTrades(this) }
}

/** Trades with the app lock on and the app open, so that a test can open a sheet or a dialog and lock the app then. */
class AppLockOnTradesApp : AppLockOnForTests(TradesServices.APP_NAME), TradesTestApp {
    override val test: TestTrades by lazy { TestTrades(this) }
}

/** Trades with the app lock off, for the screenshots and the tests of the screens. */
class UnlockedTradesApp : UnlockedAppForTests(TradesServices.APP_NAME), TradesTestApp {
    override val test: TestTrades by lazy { TestTrades(this) }
}

/** Trades with no recovery key yet, as right after it was installed. */
class NewTradesApp : NewAppForTests(TradesServices.APP_NAME), TradesTestApp {
    override val test: TestTrades by lazy { TestTrades(this) }
}

/** Trades after a setup of the recovery key that stopped half way. */
class StoppedSetupTradesApp : StoppedSetupAppForTests(TradesServices.APP_NAME), TradesTestApp {
    override val test: TestTrades by lazy { TestTrades(this) }
}
