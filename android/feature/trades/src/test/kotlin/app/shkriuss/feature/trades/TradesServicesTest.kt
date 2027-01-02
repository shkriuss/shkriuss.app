package app.shkriuss.feature.trades

import android.app.Activity
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.trades.data.TradesDatabase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** What the app class starts, what the one snackbar does with an Undo, and when the Sync app is poked (docs/apps/trades/spec.md, "Deleting and the wipe" and "Pokes"). */
@RunWith(RobolectricTestRunner::class)
class TradesServicesTest {
    private val database = memoryDatabase()
    private val clock = TestClock(millis(NOW))
    private val ids = TestIdSource()
    private val keys = SoftwareKeysApp(File(context.filesDir, "shk-keys"), TradesServices.APP_NAME)
    private val syncApp = FakeSyncApp()
    private val services =
        TradesServices(context, TradesDatabase.file(context), database, clock, ids, keys.crypto, Dispatchers.Unconfined, { TBILISI }, syncApp)
    private val repository = services.repository
    private val snackbars = services.snackbars

    @After
    fun close() {
        services.scope.end()
        database.close()
    }

    private fun add(asset: String): String = runBlocking {
        repository.newTradeId().also { repository.addTrade(it, NewTrade(asset, "USD", "", BOUGHT)) }
    }

    /** Deletes the trade [id] as its page does. */
    private fun delete(id: String) = runBlocking {
        snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteTrade(id)?.let(TradesMessage::Deleted) }
    }

    private fun assetOf(id: String): String = database.trade(id).asset

    @Test
    fun aStartWipesWhatAStopLeftDeleted() {
        val deleted = add("AAPL")
        val kept = add("MSFT")
        runBlocking { repository.deleteTrade(deleted) }
        services.start()
        eventually { assetOf(deleted) == "" }
        assertEquals("MSFT", assetOf(kept))
    }

    @Test
    fun aStartLeavesTheRecordsOfAnOpenUndo() {
        val id = add("AAPL")
        delete(id)
        services.start()
        stays { assetOf(id) == "AAPL" }
        snackbars.endUndo()
        eventually { assetOf(id) == "" }
        assertNull(snackbars.current.value)
    }

    @Test
    fun undoBringsTheTradeBack() {
        val id = add("AAPL")
        delete(id)
        assertEquals(Undo.Deleted.TRADE, (snackbars.current.value as TradesMessage.Deleted).undo.deleted)
        snackbars.undo()
        eventually { database.trade(id).record.deletedAt == null }
        assertNull(snackbars.current.value)
        assertEquals("AAPL", assetOf(id))
    }

    @Test
    fun aRefusedUndoOffersTheSameAgain() {
        val id = add("AAPL")
        val deleted = delete(id) as TradesMessage.Deleted
        database.refuseWrites("trade")
        snackbars.undo()
        val again = snackbars.current.await { it is TradesMessage.NotUndone } as TradesMessage.NotUndone
        assertEquals(deleted.undo, again.undo)
        database.acceptWrites("trade")
        snackbars.undo()
        eventually { database.trade(id).record.deletedAt == null }
        assertEquals("AAPL", assetOf(id))
    }

    @Test
    fun aRefusedWipeIsTriedAgainWhenTheNextUndoEnds() {
        val first = add("AAPL")
        val second = add("MSFT")
        delete(first)
        database.refuseWrites("trade")
        snackbars.endUndo()
        stays { assetOf(first) == "AAPL" }
        database.acceptWrites("trade")
        delete(second)
        snackbars.endUndo()
        eventually { assetOf(second) == "" }
        eventually { assetOf(first) == "" }
    }

    @Test
    fun anotherSnackbarEndsTheUndo() {
        val id = add("AAPL")
        delete(id)
        snackbars.show(TradesMessage.TradeAdded)
        eventually { assetOf(id) == "" }
        assertEquals(TradesMessage.TradeAdded, snackbars.current.value)
    }

    /** One poke for each action that wrote, and none for one that wrote nothing. */
    @Test
    fun whileSyncIsOnEachWriteOfTradesPokesTheSyncApp() = runBlocking {
        fun assertPokes(times: Int, why: String) {
            eventually({ "$why: ${syncApp.pokes.get()} pokes" }) { syncApp.pokes.get() >= times }
            assertEquals(why, times, syncApp.pokes.getAndSet(0))
        }
        val id = add("AAPL")
        assertEquals("sync is off", 0, syncApp.pokes.get())
        services.sync.setOn(true)
        assertPokes(1, "turned on")

        repository.changeTrade(id, TradeEdit(lesson = "Wait"))
        assertPokes(1, "a text")
        repository.changeTrade(id, TradeEdit(lesson = "Wait"))
        assertPokes(0, "the same text again")
        val sell = repository.newFillId().also { repository.addFill(it, id, SOLD) }
        assertPokes(1, "a sell")
        repository.changeFill(sell, FillEdit(feeMinor = 5))
        assertPokes(1, "its fee")
        repository.setCurrency("EUR")
        assertPokes(1, "the currency")
        delete(id)
        assertPokes(1, "the delete")
        snackbars.undo()
        eventually { database.trade(id).record.deletedAt == null }
        assertPokes(1, "the Undo")
        delete(id)
        assertPokes(1, "the second delete")
        snackbars.endUndo()
        assertPokes(1, "the wipe, which lets the deletion go")
        repository.deleteTrade(add("MSFT"))
        assertPokes(2, "a trade, and its delete")
        services.start()
        assertPokes(1, "the sweep of a start")
        services.start()
        stays { syncApp.pokes.get() == 0 }
    }

    @Test
    fun theServicesKnowTheYearOfThePhoneAndTheirName() {
        assertEquals(YearBar(2026, isThisYear = true), services.shownYear.current)
        assertEquals("trades", TradesServices.APP_NAME.toString())
        assertNotNull(services.databaseFile)
    }

    @Test
    fun aScreenOfAnotherAppHasNoTrades() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertThrows(IllegalStateException::class.java) { activity.tradesServices }
    }
}
