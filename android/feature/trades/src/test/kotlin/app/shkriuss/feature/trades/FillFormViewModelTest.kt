package app.shkriuss.feature.trades

import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.Money
import app.shkriuss.core.testing.TestIdSource
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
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

/** The form for a buy or sell of a trade that exists, and what the three forms share (docs/apps/trades/spec.md, "The form for a buy or sell" and "Rules of the three forms"). */
@RunWith(RobolectricTestRunner::class)
class FillFormViewModelTest {
    private val parts = TradesParts()
    private val database = parts.database

    @After
    fun close() = parts.close()

    private fun big(text: String): BigInteger = BigInteger.valueOf(units(text))

    /** The form is open and its trade is read, so that [FillFormViewModel.state] shows both. */
    private fun FillFormViewModel.opened(): FillFormScreen = state.await { it.form != null && it.held != null }

    private fun FillFormViewModel.fields(): FillFields = checkNotNull(state.value.form).fields

    private fun FillFormViewModel.type(quantity: String, price: String, fee: String = "") {
        onQuantityChange(quantity)
        onPriceChange(price)
        onFeeChange(fee)
        state.await { it.form?.fields?.let { fields -> fields.quantity == quantity && fields.price == price && fields.fee == fee } == true }
    }

    private fun FillFormViewModel.closes() = state.await { it.form == null }

    private fun FillFormViewModel.refusedSave(): FormProblems {
        val before = checkNotNull(state.value.form).refusals
        save()
        return checkNotNull(state.await { it.form?.refusals == before + 1 }.form).problems
    }

    /** This handle as Android gives it back after a stop: only what went through a parcel. */
    private fun SavedStateHandle.afterAStop(): SavedStateHandle {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(Bundle().also { bundle -> keys().forEach { key -> get<Bundle>(key)?.let { bundle.putBundle(key, it) } } })
            parcel.setDataPosition(0)
            val back = checkNotNull(parcel.readBundle(javaClass.classLoader))
            return SavedStateHandle(back.keySet().associateWith { back.getBundle(it) })
        } finally {
            parcel.recycle()
        }
    }

    // Opening

    @Test
    fun aNewOneStartsOnSellIfTheTradeHoldsSome() {
        val held = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(held)
        val open = form.opened()
        assertEquals(FillFields(Side.SELL, "", "", "", at("2026-12-27T10:00")), open.form?.fields)
        assertEquals(FillTarget(held, "USD", fillId = null, stored = null), open.form?.target)
        assertEquals("USD", open.currency)
        assertEquals("Holds 10 now.", big("10"), open.held)
        assertNull(open.value)
        assertEquals(LocalDate.of(2026, 12, 27), open.today)
        assertFalse(open.form!!.isChanged)
    }

    @Test
    fun aNewOneStartsOnBuyIfTheTradeIsShortOrHoldsNone() {
        val short = parts.add("SHORT", SOLD)
        val closed = parts.add("CLOSED", BOUGHT, SOLD)
        val form = parts.fillForm()
        form.openNew(short)
        form.opened().let { assertEquals(Side.BUY to big("-10"), it.form?.fields?.side to it.held) }
        form.cancel()
        form.closes()
        form.openNew(closed)
        form.state.await { it.form?.target?.tradeId == closed && it.held != null }.let { assertEquals(Side.BUY to BigInteger.ZERO, it.form?.fields?.side to it.held) }
    }

    @Test
    fun aStoredOneOpensAsItIsTyped() {
        val id = parts.add("AAPL", buy("0.25", "1200.5", feeMinor = 0), SOLD)
        val (first, second) = parts.fillIds(id)
        parts.marks = COMMA
        val form = parts.fillForm()
        form.openEdit(id, first)
        val open = form.opened()
        assertEquals(FillFields(Side.BUY, "0,25", "1200,50", "", BOUGHT.time), open.form?.fields)
        assertEquals("What is open without this one", big("-10"), open.held)
        assertEquals(Money(30_013, "USD"), open.value)
        form.cancel()
        form.closes()
        form.openEdit(id, second)
        assertEquals("1,00", form.opened().form?.fields?.fee)
    }

    @Test
    fun oneFormOpensAtATimeAndNoneForWhatIsGone() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val sold = parts.fillIds(id).last()
        val form = parts.fillForm()
        form.openEdit(id, "none")
        form.openNew("none")
        stays { form.state.value.form == null }
        form.openNew(id)
        form.opened()
        form.onQuantityChange("7")
        form.openNew(id)
        form.openEdit(id, sold)
        stays { form.state.value.form?.target?.fillId == null }
        assertEquals("7", form.state.await { it.form?.fields?.quantity == "7" }.form?.fields?.quantity)
    }

    // Typing

    @Test
    fun theLineShowsTheValueWhileBothNumbersCanBeRead() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.opened()
        form.onQuantityChange("0.00012345")
        assertNull(form.state.await { it.form?.fields?.quantity == "0.00012345" }.value)
        form.onPriceChange("43210.55")
        assertEquals(Money(533, "USD"), form.state.await { it.value != null }.value)
        form.onQuantityChange("0")
        form.state.await { it.value == null }
        form.onQuantityChange("9999999999")
        form.onPriceChange("9999999999")
        assertNull("Too large", form.state.await { it.form?.fields?.price == "9999999999" }.value)
    }

    @Test
    fun aRefusedSaveMarksEveryWrongFieldAndTheWordsFollow() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.opened()
        form.type("", "ten", "1.234")
        form.onDateChange(LocalDate.of(2026, 12, 27))
        form.onTimeChange(LocalTime.of(10, 1))
        form.state.await { it.form?.fields?.time == at("2026-12-27T10:01") }
        val problems = form.refusedSave()
        assertEquals(FormProblems(quantity = NumberProblem.EMPTY, price = NumberProblem.NOT_DIGITS, fee = AmountProblem.TOO_MANY_PLACES, time = true), problems)
        form.onQuantityChange("0")
        assertEquals("The words follow", NumberProblem.ZERO, form.state.await { it.form?.fields?.quantity == "0" }.form?.problems?.quantity)
        form.onQuantityChange("1")
        assertNull(form.state.await { it.form?.fields?.quantity == "1" }.form?.problems?.quantity)
        form.onQuantityChange("")
        assertNull("New ones wait for the next Save", form.state.await { it.form?.fields?.quantity == "" }.form?.problems?.quantity)
        assertEquals(1, parts.fillIds(id).size)
    }

    @Test
    fun aValueThatIsTooLargeIsSaidUnderThePrice() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.opened()
        form.type("9999999999", "9999999999")
        assertEquals(FormProblems(price = NumberProblem.VALUE_TOO_LARGE), form.refusedSave())
        form.type("999999999.999", "1000")
        form.save()
        form.closes()
        assertEquals(2, parts.fillIds(id).size)
    }

    @Test
    fun aFeeOfNothingIsNoFee() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        listOf("", "0", "0.00").forEach { fee ->
            form.openNew(id)
            form.opened()
            form.type("1", "1", fee)
            form.save()
            form.closes()
        }
        assertEquals(listOf(100L, 0L, 0L, 0L), parts.find(id)?.fills?.map { it.feeMinor })
    }

    @Test
    fun aTimeCanBeThisMinuteAndNoneThatHasNotCome() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        assertFalse("With no form open", form.hasNotCome(LocalTime.of(23, 59)))
        form.openNew(id)
        form.opened()
        assertFalse(form.hasNotCome(LocalTime.of(10, 0)))
        assertTrue(form.hasNotCome(LocalTime.of(10, 1)))
        form.onDateChange(LocalDate.of(2026, 12, 26))
        form.state.await { it.form?.fields?.time == at("2026-12-26T10:00") }
        assertFalse(form.hasNotCome(LocalTime.of(23, 59)))
        parts.clock.nowMillis = millis(at("2026-12-26T09:00"))
        assertTrue("The clock at the check counts", form.hasNotCome(LocalTime.of(9, 1)))
        form.onDateChange(LocalDate.of(2102, 1, 1))
        assertEquals(at("2100-12-31T10:00"), form.state.await { it.form?.fields?.time?.year == 2100 }.form?.fields?.time)
    }

    @Test
    fun aTimeThatIsNotTouchedIsAlwaysRight() {
        // Saved before the clock was set back, so it is later than now.
        val id = parts.add("AAPL", BOUGHT.copy(time = at("2027-05-01T12:00")))
        val fill = parts.fillIds(id).single()
        val form = parts.fillForm()
        form.openEdit(id, fill)
        form.opened()
        form.onPriceChange("101")
        form.save()
        form.closes()
        assertEquals(units("101"), parts.find(id)?.fills?.single()?.dealing?.price)
        form.openEdit(id, fill)
        form.opened()
        form.onTimeChange(LocalTime.of(11, 0))
        form.state.await { it.form?.isChanged == true }
        assertEquals("Another time that has not come is refused", FormProblems(time = true), form.refusedSave())
        form.onTimeChange(LocalTime.of(12, 0))
        assertFalse("The first one again is right", form.state.await { it.form?.isChanged == false }.form!!.problems.any)
    }

    // Saving

    @Test
    fun saveAddsOneAlsoWhenPressedTwice() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.opened()
        form.type("10", "112.25", "1")
        form.onDateChange(SOLD.time.toLocalDate())
        form.onTimeChange(SOLD.time.toLocalTime())
        form.save()
        form.save()
        form.closes()
        form.save()
        assertEquals(listOf(BOUGHT, SOLD), parts.find(id)?.fills?.map { it.content })
        assertEquals(BigInteger.valueOf(12_050), parts.find(id)?.sums?.resultMinor)
        assertNull("No snackbar", parts.snackbars.current.value)
    }

    @Test
    fun saveOfAStoredOneWritesWhatChangedAndNothingElse() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        val fill = parts.fillIds(id).single()
        val form = parts.fillForm()
        form.openEdit(id, fill)
        form.opened()
        form.onSideChange(Side.SELL)
        // Sync brings a fee and a time while the form is open.
        parts.repository.changeFill(fill, FillEdit(feeMinor = 700, time = at("2026-11-13T09:00")))
        form.save()
        form.closes()
        assertEquals(FillContent(BOUGHT.dealing.copy(side = Side.SELL), at("2026-11-13T09:00"), 700), parts.find(id)?.fills?.single()?.content)
    }

    @Test
    fun saveWithNoChangeClosesAndWritesNothing() {
        val id = parts.add("AAPL", BOUGHT)
        val before = parts.changes
        val form = parts.fillForm()
        form.openEdit(id, parts.fillIds(id).single())
        form.opened()
        form.onPriceChange("100.0000")
        form.save()
        form.closes()
        assertEquals(before, parts.changes)
        assertNull(parts.snackbars.current.value)
    }

    @Test
    fun aRefusedSaveKeepsWhatWasTypedAndSaysSoUntilTheNext() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.opened()
        form.type("3", "4")
        database.refuseWrites("fill")
        form.save()
        val open = checkNotNull(form.state.await { it.form?.notSaved == true }.form)
        assertEquals("3" to "4", open.fields.quantity to open.fields.price)
        assertFalse(open.saving)
        form.onFeeChange("5")
        assertTrue("The words stay", form.state.await { it.form?.fields?.fee == "5" }.form!!.notSaved)
        database.acceptWrites("fill")
        form.save()
        form.closes()
        assertEquals(2, parts.fillIds(id).size)
    }

    @Test
    fun whileSaveWritesTheFormTakesNoOtherPress() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openEdit(id, parts.fillIds(id).single())
        form.opened()
        form.onPriceChange("101")
        val changes = parts.changes
        parts.work.hold()
        form.save()
        form.state.await { it.form?.saving == true }
        form.onPriceChange("999")
        form.save()
        form.delete()
        form.dismiss()
        form.cancel()
        stays { form.state.value.form?.let { it.saving && !it.asksDiscard && it.fields.price == "101" } == true }
        parts.work.release()
        form.closes()
        assertEquals(units("101"), parts.find(id)?.fills?.single()?.dealing?.price)
        assertEquals("One write", changes + 1, parts.changes)
        assertNull(parts.snackbars.current.value)
    }

    /** Presses **Save**, does [delete] before the write begins, and gives the snackbar that follows once the form is closed. */
    private fun FillFormViewModel.saveJustAfter(delete: suspend () -> Undo?): TradesMessage? {
        parts.work.hold()
        save()
        checkNotNull(runBlocking { delete() })
        val changes = parts.changes
        parts.work.release()
        val message = parts.snackbars.current.await { it != null }
        closes()
        assertEquals("Nothing was written", changes, parts.changes)
        return message.also { parts.snackbars.gone(checkNotNull(it)) }
    }

    @Test
    fun aSaveInTheMomentOfADeleteClosesTheFormAndSaysWhatIsGone() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val sold = parts.fillIds(id).last()
        val form = parts.fillForm()
        form.openEdit(id, sold)
        form.opened()
        form.onSideChange(Side.BUY)
        assertEquals("By what the form called it", TradesMessage.FillWasDeleted(Side.SELL), form.saveJustAfter { parts.repository.deleteFill(sold) })
        form.openEdit(id, parts.fillIds(id).single())
        form.opened()
        form.onPriceChange("7")
        assertEquals(TradesMessage.TradeWasDeleted, form.saveJustAfter { parts.repository.deleteTrade(id) })
        val other = parts.add("MSFT", BOUGHT)
        form.openNew(other)
        form.opened()
        form.type("1", "1")
        assertEquals(TradesMessage.TradeWasDeleted, form.saveJustAfter { parts.repository.deleteTrade(other) })
    }

    @Test
    fun aFieldThatIsNotTouchedIsRightAlsoAfterTheLanguageChanged() {
        val id = parts.add("AAPL", buy("0.25", "1200.5", feeMinor = 150))
        val form = parts.fillForm()
        form.openEdit(id, parts.fillIds(id).single())
        assertEquals(FillFields(Side.BUY, "0.25", "1200.50", "1.50", BOUGHT.time), form.opened().form?.fields)
        parts.marks = COMMA
        form.onSideChange(Side.SELL)
        assertEquals(Money(30_013, "USD"), form.state.await { it.form?.isChanged == true }.value)
        form.save()
        form.closes()
        assertEquals(sell("0.25", "1200.5", "2026-11-12T14:05", feeMinor = 150), parts.find(id)?.fills?.single()?.content)

        parts.marks = POINT
        form.openEdit(id, parts.fillIds(id).single())
        form.opened()
        parts.marks = COMMA
        form.onPriceChange("1200.75")
        assertEquals("One that is touched is read as the phone writes now", FormProblems(price = NumberProblem.NOT_DIGITS), form.refusedSave())
    }

    @Test
    fun ofWhatSyncChangedOnlyTheSameFieldIsWrittenOver() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        val fill = parts.fillIds(id).single()
        val form = parts.fillForm()
        form.openEdit(id, fill)
        form.opened()
        form.onFeeChange("5")
        parts.repository.changeFill(fill, FillEdit(dealing = SOLD.dealing, feeMinor = 700))
        form.save()
        form.closes()
        assertEquals(FillContent(SOLD.dealing, BOUGHT.time, 500), parts.find(id)?.fills?.single()?.content)
    }

    // Deleting

    @Test
    fun deleteClosesTheFormAndOffersUndo() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val sold = parts.fillIds(id).last()
        val form = parts.fillForm()
        form.openEdit(id, sold)
        form.opened()
        form.delete()
        form.delete()
        form.closes()
        val message = parts.snackbars.current.await { it != null } as TradesMessage.Deleted
        assertEquals(Undo.Deleted.SELL, message.undo.deleted)
        assertEquals(1, parts.fillIds(id).size)
        parts.snackbars.undo()
        eventually { parts.fillIds(id).size == 2 }
        stays { form.state.value.form == null }
    }

    @Test
    fun aRefusedDeleteSaysSoAndANewOneHasNoDelete() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.opened()
        form.delete()
        stays { form.state.value.form != null }
        form.cancel()
        form.closes()
        form.openEdit(id, parts.fillIds(id).single())
        form.opened()
        database.refuseWrites("fill")
        form.delete()
        assertEquals(TradesMessage.NotChanged, parts.snackbars.current.await { it != null })
        form.closes()
        assertEquals(1, parts.fillIds(id).size)
    }

    @Test
    fun ifTradesIsLeftBeforeADeleteIsWrittenItsUndoIsOver() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val sold = parts.fillIds(id).last()
        val form = parts.fillForm()
        form.openEdit(id, sold)
        form.opened()
        parts.work.hold()
        form.delete()
        parts.snackbars.endUndo()
        parts.work.release()
        eventually { database.fill(sold).quantity == 0L }
        assertNull(parts.snackbars.current.value)
    }

    // Closing

    @Test
    fun aFormWithAChangeAsksBeforeItCloses() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.opened()
        form.dismiss()
        form.closes()

        form.openNew(id)
        form.opened()
        form.onQuantityChange("3")
        form.dismiss()
        form.state.await { it.form?.asksDiscard == true }
        form.onQuantityChange("4")
        form.save()
        form.cancel()
        stays { form.state.value.form?.let { it.asksDiscard && it.fields.quantity == "3" && !it.saving } == true }
        form.keepEditing()
        form.state.await { it.form?.asksDiscard == false }
        form.discard()
        stays { form.state.value.form != null }
        form.dismiss()
        form.state.await { it.form?.asksDiscard == true }
        form.discard()
        form.closes()
        assertEquals(1, parts.fillIds(id).size)
    }

    @Test
    fun aFormWhoseRecordIsDeletedElsewhereClosesAndSaysNothing() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val (first, second) = parts.fillIds(id)
        val form = parts.fillForm()
        form.openEdit(id, first)
        form.opened()
        parts.repository.deleteFill(second)
        stays { form.state.value.form != null }
        parts.repository.deleteFill(first)
        form.closes()
        form.openNew(id)
        form.opened()
        parts.repository.deleteTrade(id)
        form.closes()
        assertNull(parts.snackbars.current.value)
    }

    @Test
    fun whatWasReadForAnEarlierFormClosesNoOther() {
        val first = parts.add("AAPL", BOUGHT)
        val second = parts.add("MSFT", BOUGHT)
        val form = parts.fillForm()
        listOf(first, second, first, second).forEach { id ->
            form.openEdit(id, parts.fillIds(id).single())
            form.state.await { it.form?.target?.tradeId == id && it.held != null }
            form.cancel()
            form.closes()
        }
        form.openEdit(first, parts.fillIds(first).single())
        form.opened()
        stays { form.state.value.form?.target?.tradeId == first }
    }

    @Test
    fun theFormFollowsTheCurrencyOfItsTrade() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openEdit(id, parts.fillIds(id).single())
        form.opened()
        parts.repository.changeTrade(id, TradeEdit(currency = "EUR"))
        val now = form.state.await { it.currency == "EUR" }
        assertEquals(Money(100_000, "EUR"), now.value)
        assertFalse(now.form!!.isChanged)
    }

    @Test
    fun aFieldShowsWhatWasTypedAtOnce() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openNew(id)
        form.opened()
        parts.work.hold()
        form.onQuantityChange("7")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Without waiting for a thread that reads", "7", form.fields().quantity)
        parts.work.release()
    }

    // The limit

    @Test
    fun withTooManyBuysAndSellsNoFormToAddOpens() {
        val id = parts.add("AAPL", BOUGHT)
        fillUp(id, TradesLimits.MOST_FILLS - 1)
        val form = parts.fillForm()
        form.openNew(id)
        assertEquals(TradesMessage.TooManyFills, parts.snackbars.current.await { it != null })
        assertNull(form.state.value.form)
        form.openEdit(id, parts.fillIds(id).first())
        form.state.await { it.form != null }
    }

    /** Adds [count] copies of the one buy of the trade [id], in one statement. */
    private fun fillUp(id: String, count: Int) = database.sql(
        "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $count) " +
            "INSERT INTO fill (id, createdAt, updatedAt, deletedAt, changeNumber, tradeId, side, day, minuteOfDay, quantity, price, feeMinor) " +
            "SELECT printf('10000000-0000-4000-8000-%012x', i), 1, 1, NULL, 1000 + i, tradeId, side, day, minuteOfDay, quantity, price, feeMinor FROM n, fill WHERE tradeId = '$id'",
    )

    // After a stop

    @Test
    fun aFormComesBackAsItWasAfterAStop() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val sold = parts.fillIds(id).last()
        val saved = SavedStateHandle()
        val form = parts.fillForm(saved)
        form.openEdit(id, sold)
        form.opened()
        form.type("9", "8", "7")
        form.onSideChange(Side.BUY)
        val before = checkNotNull(form.state.await { it.form?.fields?.side == Side.BUY }.form)
        eventually { saved.get<Bundle>("fillForm")?.getBundle("fields")?.let { it.getString("fee") == "7" && it.getInt("side") == Side.BUY.code } == true }
        val back = parts.fillForm(saved.afterAStop())
        val open = checkNotNull(back.opened().form)
        assertEquals(listOf(before.target, before.first, before.fields), listOf(open.target, open.first, open.fields))
        assertTrue(open.isChanged)
        back.save()
        back.closes()
        assertEquals(Dealing(Side.BUY, units("9"), units("8")), parts.find(id)?.fills?.last()?.dealing)
        form.cancel()
        form.closes()
        eventually { saved.keepsNoForm("fillForm") }
    }

    @Test
    fun aFormWhoseSaveMadeItsRecordDoesNotComeBack() {
        val id = parts.add("AAPL", BOUGHT)
        val saved = SavedStateHandle()
        val form = parts.fillForm(saved)
        form.openNew(id)
        form.opened()
        form.type("1", "1")
        val open = checkNotNull(form.form.value)
        val made = parts.repository.newFillId().also { runBlocking { parts.repository.addFill(it, id, buy("1", "1")) } }
        val stopped = SavedStateHandle(mapOf("fillForm" to form.kept(open).apply { putString("makes", made) }))
        val back = parts.fillForm(stopped)
        stays { back.state.value.form == null }
        assertTrue("And what was kept is gone", stopped.keepsNoForm("fillForm"))
        val unmade = SavedStateHandle(mapOf("fillForm" to form.kept(open).apply { putString("makes", TestIdSource.idNumber(200)) }))
        val again = parts.fillForm(unmade)
        assertEquals("Not stored, so it comes back", open.fields, again.opened().form?.fields)
        again.save()
        again.closes()
        assertEquals(3, parts.fillIds(id).size)
    }

    @Test
    fun aFormThatComesBackWaitsForTheSaveThatStillWrites() {
        val id = parts.add("AAPL", BOUGHT)
        listOf(false, true).forEach { isRefused ->
            val saved = SavedStateHandle()
            val form = parts.fillForm(saved)
            form.openNew(id)
            form.opened()
            form.type("1", "1")
            if (isRefused) database.refuseWrites("fill")
            parts.work.hold()
            form.save()
            eventually { saved.get<Bundle>("fillForm")?.getString("makes") != null }
            // The screen was stopped, and its app was not.
            val back = parts.fillForm(saved.afterAStop(), Dispatchers.Unconfined)
            stays { back.state.value.form == null }
            parts.work.release()
            if (isRefused) assertEquals("1", back.opened().form?.fields?.quantity) else stays { back.state.value.form == null }
            assertEquals("Added once", 2, parts.fillIds(id).size)
        }
    }

    @Test
    fun ofAVeryLongTextItsStartIsKept() {
        val id = parts.add("AAPL", BOUGHT)
        val saved = SavedStateHandle()
        val form = parts.fillForm(saved)
        form.openNew(id)
        form.opened()
        val face = "\uD83D\uDE00"
        form.type(face.repeat(10_001), "9".repeat(10_000))
        eventually { saved.get<Bundle>("fillForm")?.getBundle("fields")?.getString("price")?.length == 10_000 }
        assertEquals(face.repeat(10_000), parts.fillForm(saved.afterAStop()).opened().form?.fields?.quantity)
    }

    @Test
    fun aBrokenBundleOpensNoForm() {
        val id = parts.add("AAPL", BOUGHT)
        val form = parts.fillForm()
        form.openEdit(id, parts.fillIds(id).single())
        val kept = form.kept(checkNotNull(form.opened().form))
        listOf("trade", "currency", "fill", "stored", "first", "fields").forEach { key ->
            assertNull("Without $key", form.formOf(Bundle(kept).apply { remove(key) }))
        }
        val fields = checkNotNull(kept.getBundle("fields"))
        listOf("side", "quantity", "price", "fee", "day", "minute").forEach { key ->
            assertNull("Without $key", form.formOf(Bundle(kept).apply { putBundle("fields", Bundle(fields).apply { remove(key) }) }))
        }
    }
}
