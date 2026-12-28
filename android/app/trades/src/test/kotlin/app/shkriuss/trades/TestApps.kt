package app.shkriuss.trades

import android.app.Application
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.testing.LockedAppForTests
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

/** New Year's Eve 2026, a minute before midnight, so that the next minute is another year. */
val NEW_YEARS_EVE: LocalDateTime = LocalDate.of(2026, 12, 31).atTime(23, 59)

/** What `TradesApp` gives its activity, on a database in memory and on a clock that the test moves. */
class TestTrades(app: Application) {
    val clock: TestClock = TestClock(NEW_YEARS_EVE.toInstant(ZoneOffset.UTC).toEpochMilli())
    val database: TradesDatabase = inMemoryTestDatabaseBuilder<TradesDatabase>(app).addCallback(SecureDelete).build()
    val services: TradesServices = TradesServices(TradesDatabase.file(app), database, clock, TestIdSource(), zone = { ZoneOffset.UTC })
}

/** Trades with the app lock on, and locked from the start. */
class LockedTradesApp : LockedAppForTests(TradesServices.APP_NAME), TradesHost {
    override val trades: TradesServices by lazy { TestTrades(this).services }
}

/** Trades with the app lock off. */
class UnlockedTradesApp : UnlockedAppForTests(TradesServices.APP_NAME), TradesHost {
    val test: TestTrades by lazy { TestTrades(this) }

    override val trades: TradesServices
        get() = test.services
}
