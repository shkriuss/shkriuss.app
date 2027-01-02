package app.shkriuss.trades

import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.sync.CourierHost
import app.shkriuss.feature.trades.Dealing
import app.shkriuss.feature.trades.FillContent
import app.shkriuss.feature.trades.NewTrade
import app.shkriuss.feature.trades.Side
import app.shkriuss.feature.trades.TradesRepository
import app.shkriuss.feature.trades.data.TradesDatabase
import java.time.LocalDateTime
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real [TradesApp], with its own file and threads: that its start connects them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TradesAppTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The file as a stop left it: the trade that is not deleted, and one whose Undo was still open. */
    private fun leaveATradeDeleted(): Pair<String, String> {
        val database = TradesDatabase.open(TradesDatabase.file(instrumentation.targetContext))
        val repository = TradesRepository(database, Clock.System, IdSource.RandomUuid)
        val bought = FillContent(Dealing(Side.BUY, quantity = 1, price = 1), LocalDateTime.of(2026, 11, 12, 14, 5), feeMinor = 0)
        return runBlocking {
            val (kept, deleted) = List(2) { repository.newTradeId().also { id -> repository.addTrade(id, NewTrade("AAPL", "USD", "", bought)) } }
            checkNotNull(repository.deleteTrade(deleted))
            kept to deleted
        }.also { database.close() }
    }

    @Test
    fun itsStartWipesWhatAStopLeftDeleted() = runBlocking {
        val (kept, deleted) = leaveATradeDeleted()
        val app = instrumentation.newApplication(javaClass.classLoader, TradesApp::class.java.name, instrumentation.targetContext) as TradesApp
        instrumentation.callApplicationOnCreate(app)
        val trades = app.trades.database.trades()
        val end = System.nanoTime() + 10_000_000_000
        while (trades.find(deleted)?.asset != "") {
            check(System.nanoTime() < end) { "It was not wiped" }
            Thread.sleep(10)
        }
        assertEquals("AAPL", trades.find(kept)?.asset)
        assertSame("the Sync app reaches the sync of the same services", app.trades.courier, (app as CourierHost).courier)
        app.trades.scope.coroutineContext.job.cancelAndJoin()
        app.trades.database.close()
    }
}
