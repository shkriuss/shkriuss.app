package app.shkriuss.feature.trades

import android.database.SQLException
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import app.shkriuss.feature.trades.data.TradesDatabase
import java.math.BigInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every write of Trades, its times, Undo, the wipe and the sweep (docs/apps/trades/spec.md, "Writing a buy or sell" and "Deleting and the wipe"). */
@RunWith(RobolectricTestRunner::class)
class TradesRepositoryTest {
    private val parts = TradesParts()
    private val database: TradesDatabase = parts.database
    private val repository = parts.repository
    private val clock: TestClock = parts.clock

    @After
    fun close() = parts.close()

    private fun trades(): List<TradeEntity> = database.trades().all()

    private fun fills(): List<FillEntity> = database.fills().all()

    /** Everything stored, to show that an action wrote nothing. */
    private fun stored(): List<Any> = trades() + fills() + database.settings().all()

    /** Checks that [action] writes nothing and says so to nobody. */
    private fun writesNothing(action: () -> Unit) {
        val before = stored()
        val changes = parts.changes
        action()
        assertEquals(before, stored())
        assertEquals("No poke", changes, parts.changes)
    }

    /** The trade [id] has the very time of its buy or sell [fillId], and went to other phones before it. */
    private fun assertWrittenTogether(id: String, fillId: String) {
        val trade = database.trade(id)
        val fill = database.fill(fillId)
        assertEquals(trade.record.updatedAt, fill.record.updatedAt)
        assertTrue("The trade is written first", trade.changeNumber < fill.changeNumber)
    }

    private fun foreignFields(number: Long, updatedAt: Long, deletedAt: Long? = null) =
        RecordFields(TestIdSource.idNumber(number), createdAt = 1, updatedAt = updatedAt, deletedAt = deletedAt)

    private fun foreignFill(number: Long, tradeId: String, updatedAt: Long) =
        FillEntity(foreignFields(number, updatedAt), 0, tradeId, side = 0, day = 20_000, minuteOfDay = 1, quantity = units("5"), price = units("2"), feeMinor = 3)

    // Adding

    @Test
    fun aNewTradeIsStoredWithItsFirstBuy() {
        val id = parts.add("AAPL", BOUGHT, reason = "Strong quarter")
        val trade = trades().single()
        val fill = fills().single()
        assertEquals(TradeEntity(RecordFields(id, millis(NOW), millis(NOW), null), trade.changeNumber, "AAPL", "USD", "Strong quarter", "", fillChanges = 1), trade)
        val fields = RecordFields(TestIdSource.idNumber(2), millis(NOW), millis(NOW), null)
        assertEquals(FillEntity(fields, fill.changeNumber, id, side = 0, day = 20_769, minuteOfDay = 845, units("10"), units("100"), feeMinor = 100), fill)
        assertWrittenTogether(id, fill.record.id)
        assertEquals(1, parts.changes)
        assertEquals(Trade(id, "AAPL", "USD", "Strong quarter", "", listOf(BOUGHT.asFill(fill.record.id, millis(NOW)))), parts.find(id))
    }

    @Test
    fun aRefusedSaveOfATradeStoresNeither() {
        database.refuseWrites("fill")
        val id = repository.newTradeId()
        val new = NewTrade("AAPL", "USD", "", BOUGHT)
        writesNothing { assertThrows(SQLException::class.java) { runBlocking { repository.addTrade(id, new) } } }
        assertFalse("And its form can come back", runBlocking { withTimeout(5_000) { repository.isStored(id) } })
        database.acceptWrites("fill")
        runBlocking { repository.addTrade(repository.newTradeId(), new) }
        assertEquals(1, trades().size)
    }

    @Test
    fun nothingOutsideTheLimitsIsWritten() {
        val id = parts.add("AAPL", BOUGHT)
        val wrong = listOf<suspend () -> Unit>(
            { repository.addTrade(repository.newTradeId(), NewTrade("", "USD", "", BOUGHT)) },
            { repository.addTrade(repository.newTradeId(), NewTrade("AAPL", "XXX", "", BOUGHT)) },
            { repository.addTrade(repository.newTradeId(), NewTrade("AAPL", "USD", "", BOUGHT.copy(feeMinor = -1))) },
            { repository.changeTrade(id, TradeEdit(reason = " a")) },
            { repository.addFill(repository.newFillId(), id, buy("0", "1")) },
            { repository.changeFill(parts.fillIds(id).single(), FillEdit(time = at("2101-01-01T00:00"))) },
            { repository.setCurrency("usd") },
        )
        wrong.forEach { write -> writesNothing { assertThrows(IllegalArgumentException::class.java) { runBlocking { write() } } } }
    }

    @Test
    fun aRecordIsStoredFromItsFirstWriteAlsoOnceItIsDeleted() = runBlocking {
        assertFalse(repository.isStored(TestIdSource.idNumber(200)))
        val id = repository.newTradeId()
        val answer = async(start = CoroutineStart.UNDISPATCHED) { repository.isStored(id) }
        assertFalse("It waits for the write", answer.isCompleted)
        repository.addTrade(id, NewTrade("AAPL", "USD", "", BOUGHT))
        assertTrue(withTimeout(5_000) { answer.await() })
        val fill = parts.fillIds(id).single()
        assertTrue(repository.isStored(id) && repository.isStored(fill))
        repository.deleteTrade(id)
        assertTrue(repository.isStored(id) && repository.isStored(fill))
    }

    // Buys and sells

    @Test
    fun everyWriteOfABuyOrSellMovesItsTradeWithIt() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        val first = parts.fillIds(id).single()
        clock.advanceBy(1_000)
        val second = parts.addFill(id, SOLD)
        assertEquals(2, database.trade(id).fillChanges)
        assertEquals(millis(NOW) + 1_000, database.trade(id).record.updatedAt)
        assertWrittenTogether(id, second)
        assertEquals("The other one does not move", millis(NOW), database.fill(first).record.updatedAt)

        assertEquals(Written.WRITTEN, repository.changeFill(second, FillEdit(feeMinor = 5)))
        assertEquals(3, database.trade(id).fillChanges)
        assertWrittenTogether(id, second)

        val undo = checkNotNull(repository.deleteFill(second))
        assertEquals(4, database.trade(id).fillChanges)
        assertWrittenTogether(id, second)
        assertEquals(database.fill(second).record.updatedAt, database.fill(second).record.deletedAt)

        repository.undo(undo)
        assertEquals(5, database.trade(id).fillChanges)
        assertWrittenTogether(id, second)
        assertNull(database.fill(second).record.deletedAt)
        assertEquals(5, parts.changes)
    }

    @Test
    fun aTradeIsNeverOlderThanABuyOrSellFromAPhoneWhoseClockIsAhead() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        val late = millis(NOW) + 1_000_000
        database.take(foreignFill(90, id, late))
        val far = TestIdSource.idNumber(90)
        repository.changeFill(far, FillEdit(feeMinor = 4))
        assertEquals(late + 1, database.trade(id).record.updatedAt)
        assertWrittenTogether(id, far)

        database.take(database.fill(far).let { it.copy(record = it.record.changed(later = 50)) })
        val undo = checkNotNull(repository.deleteFill(far))
        assertEquals(late + 52, database.trade(id).record.updatedAt)
        assertWrittenTogether(id, far)

        database.take(foreignFill(91, id, late + 900))
        repository.undo(undo)
        repository.deleteTrade(id)
        assertEquals("Later than the last time of each one", late + 901, database.trade(id).record.deletedAt)
        assertEquals(setOf(late + 901), fills().map { it.record.deletedAt }.toSet())
    }

    @Test
    fun aClockThatIsSetBackStillMovesTheTimesForward() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        clock.advanceBy(-1_000_000)
        val second = parts.addFill(id, SOLD)
        assertEquals(millis(NOW) + 1, database.trade(id).record.updatedAt)
        assertWrittenTogether(id, second)
        repository.changeFill(second, FillEdit(feeMinor = 5))
        assertEquals(millis(NOW) + 2, database.trade(id).record.updatedAt)
        assertWrittenTogether(id, second)
    }

    @Test
    fun aClockThatMovesDuringAnActionGivesOneTimeToBoth() = runBlocking {
        clock.stepEachRead = 7
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val (first, second) = parts.fillIds(id)
        assertWrittenTogether(id, second)
        repository.changeFill(first, FillEdit(feeMinor = 5))
        assertWrittenTogether(id, first)
        val undo = checkNotNull(repository.deleteTrade(id))
        listOf(first, second).forEach { assertWrittenTogether(id, it) }
        repository.undo(undo)
        listOf(first, second).forEach { assertWrittenTogether(id, it) }
    }

    @Test
    fun aTimeAtTheEndOfAllTimesStaysThere() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        database.take(foreignFill(90, id, RecordTimes.LAST_MILLIS))
        repository.changeFill(TestIdSource.idNumber(90), FillEdit(feeMinor = 4))
        assertEquals(RecordTimes.LAST_MILLIS, database.trade(id).record.updatedAt)
        assertWrittenTogether(id, TestIdSource.idNumber(90))
        val undo = checkNotNull(repository.deleteTrade(id))
        repository.undo(undo)
        assertEquals(2, parts.find(id)?.fills?.size)
    }

    @Test
    fun aSaveWritesOnlyWhatItChanges() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val sold = parts.fillIds(id).last()
        repository.changeFill(sold, FillEdit(time = at("2026-12-01T09:00")))
        assertEquals(SOLD.copy(time = at("2026-12-01T09:00")), parts.find(id)?.fills?.last()?.content)
        repository.changeFill(sold, FillEdit(dealing = BOUGHT.dealing))
        assertEquals(BOUGHT.copy(time = at("2026-12-01T09:00")), parts.find(id)?.fills?.last()?.content)
        repository.changeFill(sold, FillEdit(feeMinor = 0))
        assertEquals(0L, parts.find(id)?.fills?.last()?.feeMinor)
        assertEquals("The other one is as it was", BOUGHT, parts.find(id)?.fills?.first()?.content)
    }

    @Test
    fun aSaveThatChangesNothingWritesNothingToTheTradeEither() {
        val id = parts.add("AAPL", BOUGHT)
        val fill = parts.fillIds(id).single()
        listOf(FillEdit(), FillEdit(BOUGHT.dealing, BOUGHT.time, BOUGHT.feeMinor)).forEach { edit ->
            writesNothing { assertEquals(Written.NO_CHANGE, runBlocking { repository.changeFill(fill, edit) }) }
        }
        listOf(TradeEdit(), TradeEdit("AAPL", "USD", "", "")).forEach { edit ->
            writesNothing { assertEquals(Written.NO_CHANGE, runBlocking { repository.changeTrade(id, edit) }) }
        }
    }

    @Test
    fun whatIsDeletedOrNotStoredTakesNoWrite() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val (first, second) = parts.fillIds(id)
        runBlocking { repository.deleteFill(second) }
        writesNothing {
            assertEquals(Written.FILL_IS_GONE, runBlocking { repository.changeFill(second, FillEdit(feeMinor = 5)) })
            assertEquals(Written.FILL_IS_GONE, runBlocking { repository.changeFill(TestIdSource.idNumber(99), FillEdit(feeMinor = 5)) })
            assertNull(runBlocking { repository.deleteFill(second) })
            assertNull(runBlocking { repository.deleteFill(TestIdSource.idNumber(99)) })
        }
        runBlocking { repository.deleteTrade(id) }
        // Sync brings a buy that the other phone added before it heard of the delete.
        database.take(foreignFill(90, id, updatedAt = 5))
        writesNothing {
            assertEquals("Its trade counts first", Written.TRADE_IS_GONE, runBlocking { repository.changeFill(first, FillEdit(feeMinor = 5)) })
            assertEquals(Written.TRADE_IS_GONE, runBlocking { repository.addFill(repository.newFillId(), id, SOLD) })
            assertEquals(Written.TRADE_IS_GONE, runBlocking { repository.addFill(repository.newFillId(), TestIdSource.idNumber(99), SOLD) })
            assertEquals(Written.TRADE_IS_GONE, runBlocking { repository.changeTrade(id, TradeEdit(asset = "MSFT")) })
            assertNull(runBlocking { repository.deleteFill(first) })
            assertNull("Its trade is deleted", runBlocking { repository.deleteFill(TestIdSource.idNumber(90)) })
            assertNull(runBlocking { repository.deleteTrade(id) })
            assertNull(runBlocking { repository.deleteTrade(TestIdSource.idNumber(99)) })
        }
        assertNull(parts.find(id))
    }

    @Test
    fun aBuyOrSellWhoseTradeIsNotHereCannotBeDeletedOrChanged() {
        database.take(foreignFill(90, TestIdSource.idNumber(80), updatedAt = 5))
        writesNothing {
            assertEquals(Written.TRADE_IS_GONE, runBlocking { repository.changeFill(TestIdSource.idNumber(90), FillEdit(feeMinor = 5)) })
            assertNull(runBlocking { repository.deleteFill(TestIdSource.idNumber(90)) })
        }
    }

    @Test
    fun aRefusedWriteOfABuyOrSellLeavesTheTradeToo() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val fill = parts.fillIds(id).last()
        val undo = checkNotNull(runBlocking { repository.deleteFill(parts.fillIds(id).first()) })
        database.refuseWrites("fill")
        listOf<suspend () -> Any?>(
            { repository.addFill(repository.newFillId(), id, SOLD) },
            { repository.changeFill(fill, FillEdit(feeMinor = 5)) },
            { repository.deleteFill(fill) },
            { repository.deleteTrade(id) },
            { repository.undo(undo) },
        ).forEach { write -> writesNothing { assertThrows(SQLException::class.java) { runBlocking { write() } } } }
    }

    @Test
    fun theCountOfChangesStartsAgainAfterTheLastNumber() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        database.take(database.trade(id).let { it.copy(record = it.record.changed(), fillChanges = Int.MAX_VALUE) })
        parts.addFill(id, SOLD)
        assertEquals(0, database.trade(id).fillChanges)
        parts.addFill(id, SOLD)
        assertEquals(1, database.trade(id).fillChanges)
    }

    // The texts and the currency of a trade

    @Test
    fun aSaveOfATradeKeepsWhatItDoesNotChange() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, reason = "Strong quarter")
        database.take(database.trade(id).let { it.copy(record = it.record.changed(), lesson = "From the other phone") })
        assertEquals(Written.WRITTEN, repository.changeTrade(id, TradeEdit(asset = "MSFT", currency = "EUR")))
        val trade = database.trade(id)
        assertEquals(listOf("MSFT", "EUR", "Strong quarter", "From the other phone"), listOf(trade.asset, trade.currency, trade.reason, trade.lesson))
        assertEquals("No buy or sell was written", 1, trade.fillChanges)
        repository.changeTrade(id, TradeEdit(reason = "", lesson = "Sold too early"))
        assertEquals("" to "Sold too early", database.trade(id).let { it.reason to it.lesson })
        assertEquals(3, parts.changes)
    }

    @Test
    fun aCurrencyWithOtherDecimalPlacesIsNotWritten() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        writesNothing { assertEquals(Written.NO_CHANGE, runBlocking { repository.changeTrade(id, TradeEdit(currency = "JPY")) }) }
        repository.changeTrade(id, TradeEdit(asset = "MSFT", currency = "KWD"))
        assertEquals("The rest is", "MSFT" to "USD", database.trade(id).let { it.asset to it.currency })
    }

    // Deleting and Undo

    @Test
    fun aDeletedTradeTakesItsShownBuysAndSellsWithItsTime() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD, SOLD)
        val other = parts.add("MSFT", BOUGHT)
        val (first, second, third) = parts.fillIds(id)
        repository.wipe(checkNotNull(repository.deleteFill(third)))
        val gone = database.fill(third)
        clock.advanceBy(10)
        val undo = checkNotNull(repository.deleteTrade(id))
        assertEquals(Undo.Deleted.TRADE, undo.deleted)
        assertEquals(setOf(id, first, second), undo.ids)
        assertEquals("Strictly later than the deleted ones too", millis(NOW) + 10, database.trade(id).record.deletedAt)
        listOf(first, second).forEach { assertWrittenTogether(id, it) }
        assertEquals("The one deleted before is left as it is", gone, database.fill(third))
        assertEquals("Its content stays until the Undo ends", "AAPL", database.trade(id).asset)
        assertNotNull(parts.find(other))

        repository.undo(undo)
        assertEquals(listOf(first, second), parts.fillIds(id))
        listOf(first, second).forEach { assertWrittenTogether(id, it) }
        assertEquals("The restore of the trade is the write, so it counts no other", 4, database.trade(id).fillChanges)
    }

    @Test
    fun aDeletedBuyOrSellSaysWhichItWas() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val (first, second) = parts.fillIds(id)
        val undo = checkNotNull(repository.deleteFill(first))
        assertEquals(Undo.Deleted.BUY to setOf(first), undo.deleted to undo.ids)
        assertWrittenTogether(id, first)
        assertEquals(Undo.Deleted.SELL, repository.deleteFill(second)?.deleted)
        assertEquals("A trade with none stays", emptyList<Fill>(), parts.find(id)?.fills)
    }

    @Test
    fun aSecondUndoDoesNothing() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val ofTheFill = checkNotNull(repository.deleteFill(parts.fillIds(id).last()))
        repository.undo(ofTheFill)
        writesNothing { runBlocking { repository.undo(ofTheFill) } }
        val ofTheTrade = checkNotNull(repository.deleteTrade(id))
        repository.undo(ofTheTrade)
        writesNothing { runBlocking { repository.undo(ofTheTrade) } }
    }

    @Test
    fun anUndoLeavesWhatChangedSince() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val (first, second) = parts.fillIds(id)
        val undo = checkNotNull(repository.deleteTrade(id))
        // Another phone deleted the sell later, in a record of its own.
        database.take(database.fill(second).let { it.copy(record = it.record.changed(deleted = true)) })
        repository.undo(undo)
        assertEquals(listOf(first), parts.fillIds(id))
    }

    @Test
    fun ifSyncBroughtTheTradeBackUndoStillBringsBackItsBuysAndSells() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val own = parts.fillIds(id)
        val undo = checkNotNull(repository.deleteTrade(id))
        database.take(database.trade(id).let { it.copy(record = it.record.changed(later = 40), reason = "Changed there") })
        assertEquals(emptyList<String>(), parts.fillIds(id))
        val changes = database.trade(id).fillChanges
        repository.undo(undo)
        assertEquals(own, parts.fillIds(id))
        assertEquals("Changed there", parts.find(id)?.reason)
        own.forEach { assertWrittenTogether(id, it) }
        assertEquals("One write of buys and sells", changes + 1, database.trade(id).fillChanges)
    }

    @Test
    fun ifTheTradeStaysDeletedNothingComesBack() {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val ofTheFill = checkNotNull(runBlocking { repository.deleteFill(parts.fillIds(id).last()) })
        val ofTheTrade = checkNotNull(runBlocking { repository.deleteTrade(id) })
        // Sync deleted the trade in a later write than the delete of either Undo.
        database.take(database.trade(id).let { it.copy(record = it.record.changed(deleted = true)) })
        writesNothing { runBlocking { repository.undo(ofTheFill) } }
        writesNothing { runBlocking { repository.undo(ofTheTrade) } }
    }

    @Test
    fun undoBringsATradeBackAlsoWithNoBuyOrSell() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        repository.wipe(checkNotNull(repository.deleteFill(parts.fillIds(id).single())))
        val undo = checkNotNull(repository.deleteTrade(id))
        repository.undo(undo)
        assertEquals(emptyList<Fill>(), parts.find(id)?.fills)
    }

    // The wipe and the sweep

    @Test
    fun aWipeClearsTheContentAndKeepsTheRecord() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD, reason = "Strong quarter")
        val undo = checkNotNull(repository.deleteTrade(id))
        val trade = database.trade(id)
        val before = fills()
        var wiped = 0
        repository.wipe(undo) { wiped++ }
        assertEquals(1, wiped)
        assertEquals(TradesRules.wiped(trade).copy(changeNumber = database.trade(id).changeNumber), database.trade(id))
        assertNotEquals("A new change number", trade.changeNumber, database.trade(id).changeNumber)
        assertEquals(before.map { TradesRules.wiped(it).copy(changeNumber = 0) }.toSet(), fills().map { it.copy(changeNumber = 0) }.toSet())
        assertTrue(fills().all { it.tradeId == id })
        assertEquals("Two adds, the delete and the wipe", 4, parts.changes)
        writesNothing { runBlocking { repository.wipe(undo) } }
    }

    @Test
    fun aWipeLeavesWhatCameBackOrChanged() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val undo = checkNotNull(repository.deleteTrade(id))
        repository.undo(undo)
        writesNothing { runBlocking { repository.wipe(undo) } }
        assertEquals(2, parts.fillIds(id).size)

        val again = checkNotNull(repository.deleteTrade(id))
        database.take(database.trade(id).let { it.copy(record = it.record.changed(), reason = "Changed there") })
        repository.wipe(again)
        assertEquals("Changed there", parts.find(id)?.reason)
        assertTrue("Each record counts on its own", fills().all { it.quantity == 0L })
    }

    @Test
    fun theWipeOfAnEarlierUndoLeavesWhatWasDeletedAgain() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val sold = parts.fillIds(id).last()
        val ofTheFill = checkNotNull(repository.deleteFill(sold))
        repository.undo(ofTheFill)
        val again = checkNotNull(repository.deleteFill(sold))
        writesNothing { runBlocking { repository.wipe(ofTheFill) } }
        repository.undo(again)
        val ofTheTrade = checkNotNull(repository.deleteTrade(id))
        repository.undo(ofTheTrade)
        repository.deleteTrade(id)
        writesNothing { runBlocking { repository.wipe(ofTheTrade) } }
    }

    @Test
    fun whenTheUndoOfATradeEndsItsOlderBuysAndSellsGoToo() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        val other = parts.add("MSFT", BOUGHT)
        val undo = checkNotNull(repository.deleteTrade(id))
        val deletedAt = checkNotNull(database.trade(id).record.deletedAt)
        // One that sync brought after the delete, as old as another phone wrote it, and one that is later than the delete.
        database.take(foreignFill(90, id, updatedAt = 7))
        database.take(foreignFill(91, id, updatedAt = deletedAt + 1))
        repository.wipe(undo)
        val late = database.fill(TestIdSource.idNumber(90))
        assertEquals(deletedAt to deletedAt, late.record.updatedAt to late.record.deletedAt)
        assertEquals(TradesRules.wiped(late), late)
        assertNull(database.fill(TestIdSource.idNumber(91)).record.deletedAt)
        assertEquals("Only of this trade", 1, parts.find(other)?.fills?.size)
    }

    @Test
    fun theUndoOfABuyOrSellTouchesNoOtherWhenItEnds() = runBlocking {
        val id = parts.add("AAPL", BOUGHT, SOLD)
        val (first, second) = parts.fillIds(id)
        val undo = checkNotNull(repository.deleteFill(second))
        repository.wipe(undo)
        assertEquals(0L, database.fill(second).quantity)
        assertEquals(listOf(first), parts.fillIds(id))
        assertNull(database.trade(id).record.deletedAt)
    }

    @Test
    fun aSweepWipesAllButTheOpenUndo() = runBlocking {
        val open = parts.add("OPEN", BOUGHT)
        val stopped = parts.add("STOPPED", BOUGHT, SOLD)
        val kept = parts.add("KEPT", BOUGHT, SOLD)
        repository.deleteTrade(stopped)
        repository.deleteFill(parts.fillIds(kept).last())
        val undo = checkNotNull(repository.deleteTrade(open))
        val changes = parts.changes
        assertTrue(repository.sweep(undo.ids))
        assertEquals(changes + 1, parts.changes)
        assertEquals(mapOf(open to "OPEN", stopped to "", kept to "KEPT"), trades().associate { it.record.id to it.asset })
        assertEquals(mapOf(open to 1, kept to 1), fills().filter { it.quantity > 0 }.groupingBy { it.tradeId }.eachCount())
        repository.undo(undo)
        assertEquals(1, parts.find(open)?.fills?.size)
        writesNothing { runBlocking { repository.sweep() } }
    }

    @Test
    fun aSweepTakesTheOlderBuysAndSellsOfWipedTradesOnly() = runBlocking {
        val gone = parts.add("AAPL", BOUGHT)
        repository.wipe(checkNotNull(repository.deleteTrade(gone)))
        val undone = parts.add("MSFT", BOUGHT)
        val undo = checkNotNull(repository.deleteTrade(undone))
        val shown = parts.add("TSLA", BOUGHT)
        database.take(foreignFill(90, gone, updatedAt = 7))
        database.take(foreignFill(91, undone, updatedAt = 7))
        database.take(foreignFill(92, shown, updatedAt = 7))
        database.take(foreignFill(93, TestIdSource.idNumber(80), updatedAt = 7))
        repository.sweep(undo.ids)
        assertEquals(database.trade(gone).record.updatedAt, database.fill(TestIdSource.idNumber(90)).record.deletedAt)
        listOf(91L, 92L, 93L).forEach { assertNull("$it", database.fill(TestIdSource.idNumber(it)).record.deletedAt) }
    }

    @Test
    fun aSweepThatIsRefusedStillCutsTheFileAndSaysSo() {
        var cuts = 0
        val cutting = TradesRepository(database, clock, TestIdSource(), checkpoint = { true.also { cuts++ } })
        val id = parts.add("AAPL", BOUGHT)
        runBlocking { repository.deleteTrade(id) }
        database.refuseWrites("trade")
        assertThrows(SQLException::class.java) { runBlocking { cutting.sweep() } }
        assertEquals(1, cuts)
        assertEquals("AAPL", database.trade(id).asset)
        database.acceptWrites("trade")
        assertTrue(runBlocking { cutting.sweep() })
        assertEquals(2, cuts)
        assertEquals("", database.trade(id).asset)
    }

    @Test
    fun aSweepSaysThatTheFileCouldNotBeCut() {
        val busy = TradesRepository(database, clock, TestIdSource(), checkpoint = { false })
        assertFalse(runBlocking { busy.sweep() })
    }

    @Test
    fun anActionIsWrittenAlsoWhenItsCallerIsCancelled() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        launch {
            cancel()
            repository.addFill(repository.newFillId(), id, SOLD)
        }.join()
        assertEquals(2, parts.fillIds(id).size)
        assertEquals(2, parts.changes)
        launch {
            cancel()
            repository.wipe(checkNotNull(repository.deleteTrade(id)))
        }.join()
        assertEquals("", database.trade(id).asset)
    }

    // Settings

    @Test
    fun theCurrencyIsTheOneOfTheRegionUntilOneIsChosen() = runBlocking {
        parts.region = "GEL"
        repository.checkRegion()
        assertEquals("GEL", repository.findCurrency())
        writesNothing { runBlocking { repository.setCurrency("GEL") } }
        repository.setCurrency("EUR")
        repository.setCurrency("USD")
        repository.setCurrency("GEL")
        assertEquals("One record, also with the currency of the region", listOf("GEL"), database.settings().all().map { it.currency })
        parts.region = "JPY"
        repository.checkRegion()
        assertEquals("What was chosen stays", "GEL", repository.findCurrency())
        assertEquals(3, parts.changes)
    }

    @Test
    fun ofTwoSettingsRecordsTheNewestCountsAndChanges() = runBlocking {
        database.take(SettingsEntity(foreignFields(70, updatedAt = 5), 0, "EUR"))
        database.take(SettingsEntity(foreignFields(71, updatedAt = 9), 0, "GEL"))
        assertEquals("GEL", repository.findCurrency())
        repository.setCurrency("USD")
        assertEquals(mapOf(TestIdSource.idNumber(70) to "EUR", TestIdSource.idNumber(71) to "USD"), database.settings().all().associate { it.record.id to it.currency })
    }

    @Test
    fun theCurrenciesInUseAreOfShownTradesAndTheSettings() = runBlocking {
        parts.add("AAPL", BOUGHT, currency = "EUR")
        parts.add("SAP", BOUGHT, currency = "EUR")
        repository.deleteTrade(parts.add("SONY", BOUGHT, currency = "JPY"))
        assertEquals(setOf("EUR", "USD"), repository.currenciesInUse())
        repository.setCurrency("GEL")
        assertEquals(setOf("EUR", "GEL"), repository.currenciesInUse())
    }

    // Reading

    @Test
    fun onlyWhatShowsIsCounted() = runBlocking {
        assertEquals(ShownCounts(0, 0), repository.counts())
        val id = parts.add("AAPL", BOUGHT, SOLD, SOLD)
        repository.deleteFill(parts.fillIds(id).last())
        val deleted = parts.add("MSFT", BOUGHT)
        repository.deleteTrade(deleted)
        database.take(foreignFill(90, TestIdSource.idNumber(80), updatedAt = 7))
        database.take(foreignFill(91, deleted, updatedAt = 7))
        assertEquals("Not the ones whose trade is deleted or not here", ShownCounts(trades = 1, fills = 2), repository.counts())
    }

    @Test
    fun aBuyOrSellThatCameBeforeItsTradeShowsWithIt() = runBlocking {
        val tradeId = TestIdSource.idNumber(80)
        database.take(foreignFill(90, tradeId, updatedAt = 7))
        assertNull(parts.find(tradeId))
        database.take(TradeEntity(foreignFields(80, updatedAt = 7), 0, "AAPL", "USD", "", "", fillChanges = 1))
        assertEquals(BigInteger.valueOf(units("5")), parts.find(tradeId)?.sums?.held)
    }

    @Test
    fun writesFromManyThreadsAllCount() = runBlocking {
        val id = parts.add("AAPL", BOUGHT)
        val ids = List(20) { repository.newFillId() }
        ids.map { async(Dispatchers.IO) { repository.addFill(it, id, SOLD) } }.awaitAll()
        assertEquals(21, parts.find(id)?.fills?.size)
        assertEquals(21, database.trade(id).fillChanges)
        assertEquals(fills().maxOf { it.record.updatedAt }, database.trade(id).record.updatedAt)
    }
}
