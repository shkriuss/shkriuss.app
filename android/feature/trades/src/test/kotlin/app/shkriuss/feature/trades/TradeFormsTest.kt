package app.shkriuss.feature.trades

import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.Money
import app.shkriuss.core.testing.TestIdSource
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The forms "New trade" and "Edit trade" (docs/apps/trades/spec.md, "The new trade form" and "The trade form"). What every form shares is in [FillFormViewModelTest]. */
@RunWith(RobolectricTestRunner::class)
class TradeFormsTest {
    private val parts = TradesParts()
    private val database = parts.database

    @After
    fun close() = parts.close()

    /** The form, open, once the tap is over: for a moment after the form shows, what is typed can still show late. */
    private fun NewTradeFormViewModel.opened(): OpenForm<Unit, NewTradeFields> {
        val jobs = viewModelScope.coroutineContext.job.children
        val before = jobs.toSet()
        open()
        val form = checkNotNull(state.await { it.form != null }.form)
        eventually { jobs.all { it in before } }
        return form
    }

    private fun NewTradeFormViewModel.now(isRight: (NewTradeFields) -> Boolean) =
        checkNotNull(state.await { screen -> screen.form?.let { isRight(it.fields) } == true }.form)

    private fun TradeFormViewModel.opened(id: String): TradeForm {
        open(id)
        return checkNotNull(state.await { it != null })
    }

    private fun trades(): List<Trade> = database.trades().all().mapNotNull { parts.find(it.record.id) }

    /** What Android gives back of [saved], under [name], in a new ViewModel, once its fields are kept as [isRight] wants them. */
    private fun copyOf(saved: SavedStateHandle, name: String, isRight: (fields: Bundle) -> Boolean): SavedStateHandle {
        eventually { saved.get<Bundle>(name)?.getBundle("fields")?.let(isRight) == true }
        return SavedStateHandle(mapOf(name to Bundle(saved.get<Bundle>(name))))
    }

    // New trade

    @Test
    fun aNewTradeStartsEmptyInTheSettingsCurrencyNow() {
        runBlocking { parts.repository.setCurrency("GEL") }
        val form = parts.newTradeForm()
        assertNull(form.state.value.form)
        val open = form.opened()
        assertEquals(NewTradeFields("", "GEL", FillFields(Side.BUY, "", "", "", at("2026-12-27T10:00")), ""), open.fields)
        assertFalse(open.isChanged)
        assertEquals(LocalDate.of(2026, 12, 27), form.state.value.today)
    }

    @Test
    fun saveStoresTheTradeWithItsFirstBuyAndSaysSo() {
        val form = parts.newTradeForm()
        form.opened()
        form.onAssetChange(" AAPL\n")
        form.onCurrencyChange("EUR")
        form.onReasonChange("Strong quarter\r\nand cash\n")
        form.onQuantityChange("10")
        form.onPriceChange("100")
        form.onFeeChange("1")
        form.onDateChange(BOUGHT.time.toLocalDate())
        form.onTimeChange(BOUGHT.time.toLocalTime())
        assertEquals(Money(100_000, "EUR"), form.state.await { it.form?.fields?.fill?.time == BOUGHT.time }.value)
        form.save()
        form.save()
        form.state.await { it.form == null }
        val trade = trades().single()
        assertEquals(listOf("AAPL", "EUR", "Strong quarter\nand cash", ""), listOf(trade.asset, trade.currency, trade.reason, trade.lesson))
        assertEquals(BOUGHT, trade.fills.single().content)
        assertEquals(TradesMessage.TradeAdded, parts.snackbars.current.await { it != null })
    }

    @Test
    fun aTradeCanStartWithASell() {
        val form = parts.newTradeForm()
        form.opened()
        form.onAssetChange("TSLA")
        form.onSideChange(Side.SELL)
        form.onQuantityChange("1")
        form.onPriceChange("0")
        form.save()
        form.state.await { it.form == null }
        assertEquals(Dealing(Side.SELL, units("1"), 0), trades().single().fills.single().dealing)
    }

    @Test
    fun aFieldOfANewTradeShowsWhatWasTypedAtOnce() {
        val form = parts.newTradeForm()
        form.opened()
        parts.work.hold()
        form.onAssetChange("A")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("A", form.state.value.form?.fields?.asset)
        parts.work.release()
    }

    @Test
    fun everyWrongFieldIsMarkedAtSave() {
        val form = parts.newTradeForm()
        form.opened()
        form.onAssetChange("  ")
        form.onReasonChange("a".repeat(2_001))
        form.onPriceChange("0.000000001")
        form.onFeeChange("x")
        form.onTimeChange(LocalTime.of(10, 1))
        form.save()
        val open = checkNotNull(form.state.await { it.form?.refusals == 1 }.form)
        assertEquals(
            FormProblems(TextProblem.EMPTY, TextProblem.TOO_LONG, quantity = NumberProblem.EMPTY, price = NumberProblem.TOO_MANY_PLACES, fee = AmountProblem.NOT_DIGITS, time = true),
            open.problems,
        )
        assertTrue(form.hasNotCome(LocalTime.of(10, 2)))
        form.save()
        form.state.await { it.form?.refusals == 2 }
        assertTrue(trades().isEmpty())
    }

    @Test
    fun aFeeThatTheNewCurrencyHasNoPlacesForIsRefusedAtSave() {
        val form = parts.newTradeForm()
        form.opened()
        form.onAssetChange("SONY")
        form.onQuantityChange("1")
        form.onPriceChange("12.5")
        form.onFeeChange("1.25")
        form.onCurrencyChange("XXX")
        assertEquals("Not in the table", "USD", form.form.value?.fields?.currency)
        form.onCurrencyChange("JPY")
        assertEquals("What was typed stays", "1.25", form.now { it.currency == "JPY" }.fields.fill.fee)
        form.save()
        assertEquals(FormProblems(fee = AmountProblem.TOO_MANY_PLACES), form.state.await { it.form?.refusals == 1 }.form?.problems)
        form.onFeeChange("1")
        form.save()
        form.state.await { it.form == null }
        assertEquals(1L, trades().single().fills.single().feeMinor)
    }

    @Test
    fun aRefusedSaveOfANewTradeCanBeTriedAgain() {
        val form = parts.newTradeForm()
        form.opened()
        form.onAssetChange("AAPL")
        form.onQuantityChange("1")
        form.onPriceChange("1")
        database.refuseWrites("fill")
        form.save()
        form.state.await { it.form?.notSaved == true }
        assertTrue(trades().isEmpty())
        database.acceptWrites("fill")
        form.save()
        form.state.await { it.form == null }
        assertEquals(1, trades().size)
    }

    @Test
    fun withTooManyTradesNoFormOfANewOneOpens() {
        val id = parts.add("AAPL", BOUGHT)
        database.sql(
            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < ${TradesLimits.MOST_TRADES - 1}) " +
                "INSERT INTO trade (id, createdAt, updatedAt, deletedAt, changeNumber, asset, currency, reason, lesson, fillChanges) " +
                "SELECT printf('10000000-0000-4000-8000-%012x', i), 1, 1, NULL, 1000 + i, asset, currency, reason, lesson, fillChanges FROM n, trade WHERE id = '$id'",
        )
        val form = parts.newTradeForm()
        form.open()
        assertEquals(TradesMessage.TooManyTrades, parts.snackbars.current.await { it != null })
        assertNull(form.state.value.form)
        runBlocking { parts.repository.deleteTrade(id) }
        form.opened()
    }

    @Test
    fun aNewTradeComesBackAfterAStopUnlessItWasSaved() {
        val saved = SavedStateHandle()
        val form = parts.newTradeForm(saved)
        form.opened()
        form.onAssetChange("AAPL ")
        form.onReasonChange("One\nTwo")
        form.onCurrencyChange("EUR")
        form.onQuantityChange("1")
        form.onPriceChange("2")
        val before = form.now { it.fill.price == "2" }
        val back = parts.newTradeForm(copyOf(saved, "newTradeForm") { it.getBundle("fill")?.getString("price") == "2" })
        val open = checkNotNull(back.state.await { it.form != null }.form)
        assertEquals(before.first to before.fields, open.first to open.fields)

        // Android kept the form while Save was writing, and the write was done.
        val made = parts.repository.newTradeId()
        val kept = SavedStateHandle(mapOf("newTradeForm" to form.kept(before).apply { putString("makes", made) }))
        runBlocking { parts.repository.addTrade(made, NewTrade("AAPL", "EUR", "", BOUGHT)) }
        val stopped = parts.newTradeForm(kept)
        stays { stopped.state.value.form == null }
        assertTrue(kept.keepsNoForm("newTradeForm"))
    }

    @Test
    fun whileItCannotBeReadIfTheTradeWasMadeTheFormStaysKept() {
        val form = parts.newTradeForm()
        val kept = SavedStateHandle(mapOf("newTradeForm" to form.kept(form.opened()).apply { putString("makes", TestIdSource.idNumber(200)) }))
        database.sql("ALTER TABLE trade RENAME TO trade_away")
        val back = parts.newTradeForm(kept)
        stays { back.state.value.form == null && kept.contains("newTradeForm") }
        database.sql("ALTER TABLE trade_away RENAME TO trade")
        // The main thread waits by a clock that only the test moves.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TRY_AGAIN_MILLIS))
        back.state.await { it.form != null }
    }

    @Test
    fun aBrokenBundleOpensNoNewTrade() {
        val form = parts.newTradeForm()
        val kept = form.kept(form.opened())
        assertNull(form.formOf(Bundle()))
        assertNull(form.formOf(Bundle(kept).apply { remove("fields") }))
        val fields = checkNotNull(kept.getBundle("fields"))
        listOf("asset", "currency", "fill", "reason").forEach { key ->
            assertNull("Without $key", form.formOf(Bundle(kept).apply { putBundle("fields", Bundle(fields).apply { remove(key) }) }))
        }
        assertNull("A currency that is in the table no more", form.formOf(Bundle(kept).apply { putBundle("fields", Bundle(fields).apply { putString("currency", "XXX") }) }))
    }

    // Edit trade

    @Test
    fun editTradeOpensWithWhatIsStoredAndSavesWhatChanged() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, reason = "Strong quarter")
        val form = parts.tradeForm()
        assertEquals(TradeFields("AAPL", "USD", "Strong quarter", ""), form.opened(id).fields)
        form.onAssetChange("AAPL\nstock")
        form.onLessonChange("Sold too early ")
        // Sync brings another reason while the form is open.
        parts.repository.changeTrade(id, TradeEdit(reason = "From the other phone"))
        form.save()
        form.state.await { it == null }
        val trade = checkNotNull(parts.find(id))
        assertEquals(listOf("AAPL stock", "USD", "From the other phone", "Sold too early"), listOf(trade.asset, trade.currency, trade.reason, trade.lesson))
        assertNull(parts.snackbars.current.value)
    }

    @Test
    fun aTradeCanTakeOnlyACurrencyWithAsManyPlaces() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.tradeForm()
        val currencies = form.opened(id).currencies
        assertTrue(currencies.containsAll(listOf("USD", "EUR", "GEL")))
        assertTrue(currencies.none { it in setOf("JPY", "KWD") })
        assertEquals(Currencies.codes.count { Currencies.placesOf(it) == 2 }, currencies.size)
        form.onCurrencyChange("JPY")
        form.onCurrencyChange("XXX")
        assertFalse(form.form.value!!.isChanged)
        form.onCurrencyChange("GEL")
        form.save()
        form.state.await { it == null }
        assertEquals("GEL", parts.find(id)?.currency)
    }

    @Test
    fun theTextsOfATradeHaveTheirLimits() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.tradeForm()
        form.opened(id)
        form.onAssetChange("a".repeat(41))
        form.onReasonChange("a".repeat(2_001))
        form.onLessonChange("a".repeat(2_001))
        form.save()
        val open = checkNotNull(form.state.await { it?.refusals == 1 })
        assertEquals(FormProblems(TextProblem.TOO_LONG, TextProblem.TOO_LONG, TextProblem.TOO_LONG), open.problems)
        form.onLessonChange("a".repeat(2_000))
        assertNull(form.state.await { it?.fields?.lesson?.length == 2_000 }?.problems?.lesson)
        assertEquals("AAPL", parts.find(id)?.asset)
    }

    @Test
    fun theEditFormClosesWhenItsTradeIsDeletedAndSaysNothing() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.tradeForm()
        form.open(TestIdSource.idNumber(255))
        stays { form.state.value == null }
        form.opened(id)
        form.onAssetChange("MSFT")
        runBlocking { parts.repository.deleteTrade(id) }
        form.state.await { it == null }
        assertNull(parts.snackbars.current.value)
    }

    @Test
    fun aSaveOfADeletedTradeSaysSo() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.tradeForm()
        form.opened(id)
        form.onAssetChange("MSFT")
        parts.work.hold()
        form.save()
        runBlocking { parts.repository.deleteTrade(id) }
        parts.work.release()
        form.state.await { it == null }
        assertEquals(TradesMessage.TradeWasDeleted, parts.snackbars.current.await { it != null })
        assertEquals("AAPL", database.trade(id).asset)
    }

    @Test
    fun ofWhatSyncChangedInATradeOnlyTheSameFieldIsWrittenOver() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.tradeForm()
        form.opened(id)
        form.onReasonChange("Strong quarter")
        parts.repository.changeTrade(id, TradeEdit(asset = "MSFT", currency = "GEL", reason = "From the other phone", lesson = "Sold too early"))
        form.save()
        form.state.await { it == null }
        val trade = checkNotNull(parts.find(id))
        assertEquals(listOf("MSFT", "GEL", "Strong quarter", "Sold too early"), listOf(trade.asset, trade.currency, trade.reason, trade.lesson))
    }

    @Test
    fun theEditFormComesBackAfterAStop() {
        val id = parts.add("AAPL", BOUGHT, reason = "Strong quarter")
        val saved = SavedStateHandle()
        val form = parts.tradeForm(saved)
        form.opened(id)
        form.onLessonChange("Sold too early")
        val before = checkNotNull(form.state.await { it?.isChanged == true })
        val back = parts.tradeForm(copyOf(saved, "tradeForm") { it.getString("lesson") == "Sold too early" })
        val open = checkNotNull(back.state.await { it != null })
        assertEquals(listOf(before.target, before.first, before.fields), listOf(open.target, open.first, open.fields))
        val kept = form.kept(before)
        listOf("trade", "first", "fields").forEach { key -> assertNull(form.formOf(Bundle(kept).apply { remove(key) })) }
        val fields = checkNotNull(kept.getBundle("fields"))
        listOf("asset", "currency", "reason", "lesson").forEach { key ->
            assertNull("Without $key", form.formOf(Bundle(kept).apply { putBundle("fields", Bundle(fields).apply { remove(key) }) }))
        }
        form.discard()
        form.cancel()
        form.state.await { it == null }
        eventually { saved.keepsNoForm("tradeForm") }
    }
}
