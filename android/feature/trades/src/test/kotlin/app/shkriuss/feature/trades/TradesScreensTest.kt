package app.shkriuss.feature.trades

import androidx.lifecycle.SavedStateHandle
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the list, an open trade, Results and Settings show, also while the database cannot be read (docs/apps/trades/spec.md, "Screens" and "When things go wrong"). */
@RunWith(RobolectricTestRunner::class)
class TradesScreensTest {
    private val parts = TradesParts()
    private val database = parts.database

    @After
    fun close() = parts.close()

    /** The trade [id] is open and read. */
    private fun TradeViewModel.opened(id: String): Trade {
        open(id)
        return checkNotNull(state.await { it?.id == id && it.trade != null }?.trade)
    }

    private fun TradeViewModel.asks() {
        delete()
        state.await { it?.asksDelete == true }
    }

    // The list

    @Test
    fun theListFollowsEveryWrite() = runBlocking {
        val list = parts.list()
        list.state.await { it.loading == Loading.DONE && it.rows.isEmpty }
        val id = parts.add("AAPL", BOUGHT)
        assertEquals(OpenRow(id, "AAPL", BigInteger.valueOf(units("10")), LocalDate.of(2026, 11, 12)), list.state.await { it.rows.open.isNotEmpty() }.rows.open.single())
        parts.addFill(id, SOLD)
        val closed = list.state.await { it.rows.closed.isNotEmpty() }.rows
        assertTrue(closed.open.isEmpty())
        assertEquals(ClosedMonth(YearMonth.of(2026, 12), listOf(ClosedRow(id, "AAPL", LocalDate.of(2026, 12, 16), BigInteger.valueOf(12_050), "USD"))), closed.closed.single())
        val undo = checkNotNull(parts.repository.deleteTrade(id))
        list.state.await { it.rows.isEmpty }
        parts.repository.undo(undo)
        list.state.await { it.rows == closed }
        parts.repository.changeTrade(id, TradeEdit(asset = "MSFT", currency = "EUR"))
        val changed = list.state.await { it.rows != closed && !it.rows.isEmpty }.rows.closed.single().rows.single()
        assertEquals("MSFT" to "EUR", changed.asset to changed.currency)
    }

    @Test
    fun aBuyOrSellWithoutItsTradeIsInNoRow() {
        val id = parts.add("AAPL", BOUGHT)
        val fill = database.fill(parts.fillIds(id).single())
        database.take(fill.copy(record = fill.record.copy(id = TestIdSource.idNumber(90)), tradeId = TestIdSource.idNumber(80)))
        assertEquals(listOf(id), parts.list().state.await { it.loading == Loading.DONE }.rows.open.map { it.id })
    }

    // An open trade

    @Test
    fun anOpenTradeShowsItsBuysAndSellsTheEarliestFirst() {
        val id = parts.add("AAPL", SOLD, BOUGHT)
        val screen = parts.trade()
        assertNull(screen.state.value)
        val trade = screen.opened(id)
        assertEquals(listOf(BOUGHT, SOLD), trade.fills.map { it.content })
        assertEquals(BigInteger.valueOf(12_050), trade.sums.resultMinor)
        runBlocking { parts.repository.changeTrade(id, TradeEdit(lesson = "Sold too early")) }
        screen.state.await { it?.trade?.lesson == "Sold too early" }
        screen.close()
        screen.state.await { it == null }
    }

    @Test
    fun aTradeThatIsGoneDoesNotOpenAndTheNextTapCounts() {
        val gone = parts.add("AAPL", BOUGHT)
        val other = parts.add("MSFT", BOUGHT)
        runBlocking { parts.repository.deleteTrade(gone) }
        val screen = parts.trade()
        screen.open(gone)
        stays { screen.state.value == null }
        screen.open(gone)
        assertEquals("MSFT", screen.opened(other).asset)
    }

    @Test
    fun anOpenTradeClosesWhenItIsDeletedElsewhereAndStaysClosed() {
        val id = parts.add("AAPL", BOUGHT)
        val saved = SavedStateHandle()
        val screen = parts.trade(saved)
        screen.opened(id)
        val undo = checkNotNull(runBlocking { parts.repository.deleteTrade(id) })
        screen.state.await { it == null }
        eventually { saved.get<String>("openTrade") == null }
        runBlocking { parts.repository.undo(undo) }
        stays { saved.get<String>("openTrade") == null }
        assertNull(screen.state.value)
    }

    @Test
    fun deleteTradeAsksThenDeletesOnceAndOffersUndo() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val screen = parts.trade()
        screen.delete()
        screen.confirmDelete()
        assertTrue("With no trade open there is nothing to ask", parts.find(id) != null && screen.state.value == null)
        screen.opened(id)
        screen.confirmDelete()
        stays { parts.find(id) != null }
        screen.asks()
        screen.keep()
        screen.state.await { it?.asksDelete == false }
        screen.asks()
        val changes = parts.changes
        screen.confirmDelete()
        screen.confirmDelete()
        screen.state.await { it == null }
        assertEquals(Undo.Deleted.TRADE, (parts.snackbars.current.await { it != null } as TradesMessage.Deleted).undo.deleted)
        assertEquals("One delete", changes + 1, parts.changes)
        parts.snackbars.undo()
        eventually { parts.fillIds(id).size == 2 }
        stays { screen.state.value == null }
    }

    @Test
    fun aDeletedTradeClosesAlsoIfItsUndoComesBeforeTheScreenSawItGo() {
        val id = parts.add("AAPL", BOUGHT)
        val screen = parts.trade()
        screen.opened(id)
        screen.asks()
        parts.work.hold()
        screen.confirmDelete()
        // Off the main thread: a delete that ends on it would close the trade before the Undo. So the main thread comes to it only once the trade is back.
        thread { parts.work.release() }.join()
        withoutTheMainThread { parts.snackbars.current.value != null && screen.state.value == null }
        parts.snackbars.undo()
        withoutTheMainThread { screen.state.value?.trade != null }
        screen.state.await { it == null }
        assertEquals("AAPL", parts.find(id)?.asset)
    }

    /** Waits up to five seconds for [condition], while nothing runs on the main thread. */
    private fun withoutTheMainThread(condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "It did not happen" }
            Thread.sleep(2)
        }
    }

    @Test
    fun ifTradesIsLeftBeforeADeleteOfATradeIsWrittenItsUndoIsOver() {
        val id = parts.add("AAPL", BOUGHT)
        val screen = parts.trade()
        screen.opened(id)
        screen.asks()
        parts.work.hold()
        screen.confirmDelete()
        parts.snackbars.endUndo()
        parts.work.release()
        eventually { database.trade(id).asset == "" }
        assertNull(parts.snackbars.current.value)
    }

    @Test
    fun aDeleteThatIsWrittenLateClosesOnlyItsOwnTrade() {
        val first = parts.add("AAPL", BOUGHT)
        val second = parts.add("MSFT", BOUGHT)
        val screen = parts.trade()
        screen.opened(first)
        screen.asks()
        // The delete waits for its turn behind another action.
        val other = CompletableDeferred<Unit>()
        parts.scope.launch { parts.snackbars.offer(parts.snackbars.leaveCount(), deleting = null) { other.await().let { null } } }
        screen.confirmDelete()
        screen.open(second)
        screen.state.await { it?.id == second }
        other.complete(Unit)
        eventually { parts.find(first) == null }
        stays { screen.state.value?.id == second }
    }

    @Test
    fun backJustAfterATapOpensNothing() {
        val id = parts.add("AAPL", BOUGHT)
        val screen = parts.trade()
        parts.work.hold()
        screen.open(id)
        screen.close()
        parts.work.release()
        stays { screen.state.value == null }
    }

    @Test
    fun aRefusedDeleteOfATradeLeavesItOpenAndSaysSo() {
        val id = parts.add("AAPL", BOUGHT)
        val screen = parts.trade()
        screen.opened(id)
        screen.asks()
        database.refuseWrites("fill")
        screen.confirmDelete()
        assertEquals(TradesMessage.NotChanged, parts.snackbars.current.await { it != null })
        assertEquals(id, screen.state.await { it?.asksDelete == false }?.id)
    }

    @Test
    fun theQuestionGoesWithItsTrade() {
        val first = parts.add("AAPL", BOUGHT)
        val second = parts.add("MSFT", BOUGHT)
        val screen = parts.trade()
        screen.opened(first)
        screen.asks()
        screen.open(second)
        assertFalse(screen.state.await { it?.id == second && it.trade != null }!!.asksDelete)
        screen.asks()
        runBlocking { parts.repository.deleteTrade(second) }
        screen.state.await { it == null }
        screen.opened(first)
        stays { screen.state.value?.asksDelete == false }
        assertNull("Deleted elsewhere: no snackbar", parts.snackbars.current.value)
    }

    @Test
    fun theOpenTradeComesBackAfterAStop() {
        val id = parts.add("AAPL", BOUGHT)
        val saved = SavedStateHandle()
        parts.trade(saved).opened(id)
        val back = SavedStateHandle(mapOf("openTrade" to saved.get<String>("openTrade")))
        assertEquals("AAPL", parts.trade(back).state.await { it?.trade != null }?.trade?.asset)
        runBlocking { parts.repository.deleteTrade(id) }
        val gone = parts.trade(back.also { it["openTrade"] = id })
        eventually { back.get<String>("openTrade") == null }
        gone.state.await { it == null }
    }

    // Results and Settings

    @Test
    fun resultsShowTheChosenYearAndFollowWrites() {
        val results = parts.results()
        assertEquals(YearResults(), results.state.await { it.loading == Loading.DONE }.results)
        parts.add("AAPL", BOUGHT, SOLD)
        val year = results.state.await { it.results.cards.isNotEmpty() }
        assertEquals(YearBar(2026, isThisYear = true), year.bar)
        assertEquals(CurrencyCard("USD", BigInteger.valueOf(12_050), won = 1, lost = 0, even = 0, BigInteger.valueOf(200)), year.results.cards.single())
        results.previous()
        assertTrue(results.state.await { it.bar.year == 2025 }.results.cards.isEmpty())
        results.next()
        results.next()
        results.state.await { it.bar == YearBar(2027, isThisYear = false) }
        results.thisYear()
        results.state.await { it.bar == YearBar(2026, isThisYear = true) && it.results.cards.size == 1 }
    }

    @Test
    fun theSettingsCurrencyComesFirstInResults() {
        parts.add("AAPL", BOUGHT, SOLD)
        parts.add("SAP", BOUGHT, SOLD, currency = "EUR")
        val results = parts.results()
        results.state.await { screen -> screen.results.cards.map { it.currency } == listOf("USD", "EUR") }
        val settings = parts.settings()
        assertEquals("USD", settings.state.await { it.loading == Loading.DONE }.currency)
        settings.onCurrencyChange("XXX")
        settings.onCurrencyChange("GEL")
        settings.state.await { it.currency == "GEL" }
        results.state.await { screen -> screen.results.cards.map { it.currency } == listOf("EUR", "USD") }
    }

    @Test
    fun theCurrencyOfAnotherRegionShowsOnceItIsRead() {
        val settings = parts.settings()
        settings.state.await { it.currency == "USD" }
        parts.region = "GEL"
        parts.repository.checkRegion()
        settings.state.await { it.currency == "GEL" }
    }

    @Test
    fun aRefusedCurrencySaysSo() {
        val settings = parts.settings()
        settings.state.await { it.loading == Loading.DONE }
        database.refuseWrites("settings")
        settings.onCurrencyChange("EUR")
        assertEquals(TradesMessage.CurrencyNotSaved, parts.snackbars.current.await { it != null })
        assertEquals("USD", settings.state.value.currency)
    }

    // The database cannot be read

    @Test
    fun theScreensSaySoAndShowTheirDataAgainWithoutAWrite() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val list = parts.list()
        val screen = parts.trade()
        val results = parts.results()
        list.state.await { it.rows.closed.size == 1 }
        screen.opened(id)
        results.state.await { it.results.cards.size == 1 }

        database.refuseReadsOfShown("fill")
        database.writeTo("fill")

        assertEquals(TradesScreen(Loading.FAILED), list.state.await { it.loading == Loading.FAILED })
        assertEquals(TradeScreen(id, Loading.FAILED), screen.state.await { it?.loading == Loading.FAILED })
        results.state.await { it.loading == Loading.FAILED }
        results.previous()
        results.state.await { it.bar.year == 2025 && it.loading == Loading.FAILED }
        results.next()
        screen.delete()
        stays { screen.state.value?.asksDelete == false }

        database.acceptReadsOfShown("fill")

        list.state.await { it.rows.closed.size == 1 }
        val again = screen.state.await { it?.trade != null }
        assertEquals(2 to false, again?.trade?.fills?.size to again?.asksDelete)
        results.state.await { it.results.cards.size == 1 }
    }

    @Test
    fun settingsSaySoWhileTheCurrencyCannotBeRead() {
        runBlocking { parts.repository.setCurrency("EUR") }
        val settings = parts.settings()
        settings.state.await { it.currency == "EUR" }
        database.refuseReadsOfShown("settings")
        database.writeTo("settings")
        assertEquals(CurrencySetting(Loading.FAILED), settings.state.await { it.loading == Loading.FAILED })
        database.acceptReadsOfShown("settings")
        assertEquals(CurrencySetting(Loading.DONE, "EUR"), settings.state.await { it.loading == Loading.DONE })
    }

    @Test
    fun aTradeThatCannotBeReadOpensAndSaysSo() {
        val id = parts.add("AAPL", BOUGHT)
        database.refuseReadsOfShown("fill")
        val screen = parts.trade()
        screen.open(id)
        assertEquals(TradeScreen(id, Loading.FAILED), screen.state.await { it?.loading == Loading.FAILED })
        database.acceptReadsOfShown("fill")
        screen.state.await { it?.trade?.fills?.size == 1 }
    }

    @Test
    fun aFormThatCannotBeReadDoesNotOpenAndSaysSo() {
        val id = parts.add("AAPL", BOUGHT)
        database.refuseReadsOfShown("fill")
        val fill = parts.fillForm()
        listOf({ fill.openNew(id) }, { fill.openEdit(id, "any") }, { parts.tradeForm().open(id) }, { parts.newTradeForm().open() }).forEach { open ->
            open()
            val said = parts.snackbars.current.await { it != null }
            assertEquals(TradesMessage.NotChanged, said)
            parts.snackbars.gone(said!!)
        }
        database.acceptReadsOfShown("fill")
        stays { fill.state.value.form == null }
        fill.openNew(id)
        fill.state.await { it.form != null }
    }

    @Test
    fun anOpenFormKeepsWhatWasTypedWhileItsTradeCannotBeRead() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.state.await { it.held != null }
        form.onQuantityChange("7")
        database.refuseReadsOfShown("fill")
        database.writeTo("fill")
        stays { form.state.value.let { it.form?.fields?.quantity == "7" && it.held == BigInteger.valueOf(units("10")) } }
        database.acceptReadsOfShown("fill")
        runBlocking { parts.repository.deleteTrade(id) }
        form.state.await { it.form == null }
    }

    /** Room never begins again to watch a table that it once could not. Trades shown then would follow no write. */
    @Test
    fun onceRoomCannotWatchEveryScreenKeepsTheErrorAndShowsNothingOld() {
        val list = database.whileRoomCannotStartToWatch { parts.list().also { list -> list.state.await { it.loading == Loading.FAILED } } }
        parts.add("AAPL", BOUGHT)
        val results = parts.results()
        results.state.await { it.loading == Loading.FAILED }
        stays { list.state.value.loading == Loading.FAILED && results.state.value.loading == Loading.FAILED }
    }
}
