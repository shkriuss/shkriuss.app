package app.shkriuss.trades

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.trades.Dealing
import app.shkriuss.feature.trades.FillContent
import app.shkriuss.feature.trades.NewTrade
import app.shkriuss.feature.trades.Side
import app.shkriuss.feature.trades.TradesMessage
import java.time.Duration
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the one activity of Trades does itself when it leaves the screen, turns and comes back (docs/apps/trades/spec.md, "Deleting and the wipe" and "The clock or the time zone changes"). */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedTradesApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TradesActivityTest {
    private val test: TestTrades = ApplicationProvider.getApplicationContext<UnlockedTradesApp>().test
    private val region: Locale = Locale.getDefault()

    @After
    fun putTheRegionBack() = Locale.setDefault(region)

    private fun assets(): List<String> = runBlocking { test.database.trades().changedSince(0, 10).map { it.asset } }

    private fun addAndDeleteATrade(): TradesMessage = runBlocking {
        val repository = test.services.repository
        val id = repository.newTradeId()
        repository.addTrade(id, NewTrade("AAPL", "USD", reason = "", FillContent(Dealing(Side.BUY, 1, 1), NEW_YEARS_EVE, feeMinor = 0)))
        val snackbars = test.services.snackbars
        checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteTrade(id)?.let(TradesMessage::Deleted) })
    }

    @Test
    fun leavingTheScreenEndsTheUndoAndWipes() {
        ActivityScenario.launch(TradesActivity::class.java).use { scenario ->
            assertEquals(addAndDeleteATrade(), test.services.snackbars.current.value)
            assertEquals("Still there while the Undo is open", listOf("AAPL"), assets())
            scenario.moveToState(Lifecycle.State.CREATED)
            assertEquals(null, test.services.snackbars.current.value)
            runBlocking { withTimeout(5_000) { while (assets() != listOf("")) delay(10) } }
        }
    }

    @Test
    fun aTurnOfThePhoneKeepsTheUndo() {
        ActivityScenario.launch(TradesActivity::class.java).use { scenario ->
            val shown = addAndDeleteATrade()
            scenario.recreate()
            Thread.sleep(300)
            assertEquals(shown, test.services.snackbars.current.value)
            assertEquals(listOf("AAPL"), assets())
        }
    }

    @Test
    fun whenItComesBackTheYearAndTheRegionAreRightAtOnce() {
        Locale.setDefault(Locale.UK)
        ActivityScenario.launch(TradesActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.CREATED)
            test.clock.advanceBy(Duration.ofMinutes(1).toMillis())
            Locale.setDefault(Locale.JAPAN)
            assertEquals(2026, test.services.shownYear.current.year)
            scenario.moveToState(Lifecycle.State.STARTED)
            assertEquals(2027, test.services.shownYear.current.year)
            assertEquals("JPY", runBlocking { test.services.repository.currency().first().getOrThrow() })
        }
    }
}
