package app.shkriuss.feature.trades

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.core.money.Currencies
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.FillOfWipedTrade
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import app.shkriuss.feature.trades.data.TradesDatabase
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * The trades, their buys and sells, and the settings. Every write goes
 * through a `RecordWriter` (docs/architecture/data.md) and never holds a
 * value outside the limits ([TradesRules]). Each action is one transaction
 * (docs/apps/trades/spec.md, "Stopped between two writes").
 *
 * **A buy or sell is written with its trade.** The trade is written first
 * and gets a time later than the last one of the buy or sell, which then
 * gets the very time of the trade. So a trade is never older than one of
 * its buys and sells ("Writing a buy or sell", ADR 0046).
 *
 * A write that began runs to its end, also when its caller is cancelled.
 * One that the database refuses throws an `android.database.SQLException`,
 * and nothing of the action is written.
 */
class TradesRepository(
    private val database: TradesDatabase,
    clock: Clock,
    private val ids: IdSource,
    /** Where a checkpoint that could not finish is tried again, so that no caller waits. None: it waits for the next wipe or start. */
    background: CoroutineScope? = null,
    checkpoint: suspend () -> Boolean = { database.checkpoint() },
    wait: suspend (Long) -> Unit = { delay(it) },
    /** The settings currency while no settings record is stored: the one of the phone's region, or USD. */
    private val defaultCurrency: () -> String = { Currencies.defaultFor(Locale.getDefault()) },
    /** Called after each action of Trades' own that wrote, outside its transaction, so that the Sync app can be poked ("Pokes"). */
    private val changed: () -> Unit = {},
) {
    private val trades = database.trades()
    private val fills = database.fills()
    private val settings = database.settings()
    private val tradeWriter = RecordWriter(database, trades, clock, ids)
    private val fillWriter = RecordWriter(database, fills, clock, ids)
    private val settingsWriter = RecordWriter(database, settings, clock, ids)
    private val writeAhead = WriteAheadFile(background, checkpoint, wait)

    /** What [defaultCurrency] gave last. */
    private val regionCurrency = MutableStateFlow(defaultCurrency())

    /** The `id`s from [newTradeId] and [newFillId] whose write has not ended. */
    private val unwritten = MutableStateFlow(emptySet<String>())

    /** Set once Room failed to start to watch the tables: no read could follow a write from then on ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /** Reads the phone's region again. The activity calls it each time it comes to the front, so also after a change of the region. */
    fun checkRegion() {
        regionCurrency.value = defaultCurrency()
    }

    /**
     * What [read] gives with the currency of the region, and again after
     * each write and each change of the region. A read that fails gives its
     * failure and is tried again until it works.
     *
     * It follows all three tables whatever [read] needs, so that Room
     * starts to watch them with the first screen, and no form that opens
     * later can fail at that.
     */
    private fun <T> reads(read: suspend (region: String) -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(TradeEntity.TABLE, FillEntity.TABLE, SettingsEntity.TABLE)
            .combine(regionCurrency) { _, region -> region }
            .readEach { region -> database.withReadTransaction { read(region) } }
            .startedAgain(cannotWatch) { settings.tryTables() }

    /** Every shown trade with its sums, and the settings currency, for the list and Results ([reads]). */
    fun journal(): Flow<Result<Journal>> = reads { region ->
        val fillsOf = fills.live().groupBy({ it.tradeId }, { it.toFill() })
        Journal(
            // A buy or sell whose trade is deleted or not here is in no trade, so it counts nowhere.
            trades.liveHeads().map { TradeLine(it.id, it.createdAt, it.asset, TradeSums.of(fillsOf[it.id].orEmpty(), it.currency)) },
            currencyNow(region),
        )
    }

    /** The trade [id] with its buys and sells ([reads]). Null once it is deleted: its page and its forms then close. */
    fun trade(id: String): Flow<Result<Trade?>> = reads { tradeNow(id) }

    /** The settings currency ([reads]). */
    fun currency(): Flow<Result<String>> = reads { region -> currencyNow(region) }

    /** The trade [id] as it is stored now, or null if it is deleted or not stored. */
    suspend fun findTrade(id: String): Trade? = database.withReadTransaction { tradeNow(id) }

    /** The settings currency now: a new trade starts in it. */
    suspend fun findCurrency(): String = currencyNow(regionCurrency.value)

    /** **In use** in the currency dialog: the settings currency and each currency of a shown trade. */
    suspend fun currenciesInUse(): Set<String> = database.withReadTransaction { trades.liveCurrencies().toSet() + findCurrency() }

    /** How much is shown now, for the limits that a form checks when it opens ("Counts"). */
    suspend fun counts(): ShownCounts = database.withReadTransaction { ShownCounts(trades.liveCount(), fills.shownCount()) }

    /** The `id` for a trade that [addTrade] will store. A form keeps it, so that a Save that Android cut off is found again ([isStored]). */
    fun newTradeId(): String = tradeWriter.reserveId().also { id -> unwritten.update { it + id } }

    /** The `id` for a buy or sell that [addFill] will store, as [newTradeId]. */
    fun newFillId(): String = fillWriter.reserveId().also { id -> unwritten.update { it + id } }

    /**
     * True if a trade, or a buy or sell, with [id] is stored, deleted or
     * not. While the write that may store it still runs, this waits for its
     * end.
     */
    suspend fun isStored(id: String): Boolean {
        unwritten.first { id !in it }
        return database.withReadTransaction { trades.find(id) != null || fills.find(id) != null }
    }

    /** **Save** of a new trade: stores it under [id], from [newTradeId], with its first buy or sell. */
    suspend fun addTrade(id: String, new: NewTrade) {
        val first = newFillId()
        try {
            writing {
                val trade = tradeWriter.create(id) { fields, number ->
                    allowed(TradeEntity(fields, number, new.asset, new.currency, new.reason, lesson = "", fillChanges = 1))
                }
                create(first, trade, new.first)
            }
        } finally {
            tradeWriter.release(id)
            fillWriter.release(first)
            unwritten.update { it - id - first }
        }
        changed()
    }

    /** **Save** of the texts and the currency of the trade [id]. */
    suspend fun changeTrade(id: String, edit: TradeEdit): Written = writing {
        val before = liveTrade(id) ?: return@writing Written.TRADE_IS_GONE
        val currency = edit.currency?.takeIf { Currencies.placesOf(it) == Currencies.placesOf(before.currency) }
        val after = before.copy(
            asset = edit.asset ?: before.asset,
            currency = currency ?: before.currency,
            reason = edit.reason ?: before.reason,
            lesson = edit.lesson ?: before.lesson,
        )
        if (after == before) return@writing Written.NO_CHANGE
        tradeWriter.update(id) { allowed(after) }
        Written.WRITTEN
    }.alsoChanged()

    /** **Save** of a new buy or sell of the trade [tradeId], under [id], from [newFillId]. */
    suspend fun addFill(id: String, tradeId: String, new: FillContent): Written = try {
        writing {
            val trade = liveTrade(tradeId) ?: return@writing Written.TRADE_IS_GONE
            create(id, moved(trade), new)
            Written.WRITTEN
        }.alsoChanged()
    } finally {
        fillWriter.release(id)
        unwritten.update { it - id }
    }

    /** **Save** of the buy or sell [id]. If nothing in it would change, its trade does not move either. */
    suspend fun changeFill(id: String, edit: FillEdit): Written = writing {
        val before = fills.find(id) ?: return@writing Written.FILL_IS_GONE
        val trade = liveTrade(before.tradeId) ?: return@writing Written.TRADE_IS_GONE
        if (before.record.isDeleted) return@writing Written.FILL_IS_GONE
        val after = before.edited(edit)
        if (after == before) return@writing Written.NO_CHANGE
        val time = moved(trade, listOf(before)).record.updatedAt
        // `update` takes its time from the clock of its writer. Here that clock shows the time of the trade.
        RecordWriter(database, fills, { time }, ids).update(id) { allowed(after) }
        Written.WRITTEN
    }.alsoChanged()

    /** **Delete** of the buy or sell [id]. Null, and nothing written, if it or its trade was deleted already. Its content stays until the Undo ends. */
    suspend fun deleteFill(id: String): Undo? = writing {
        val fill = fills.find(id)?.takeUnless { it.record.isDeleted } ?: return@writing null
        val trade = liveTrade(fill.tradeId) ?: return@writing null
        val deleted = fillWriter.markDeleted(id, at = moved(trade, listOf(fill)).record.updatedAt) ?: return@writing null
        val what = if (fill.side == Side.BUY.code) Undo.Deleted.BUY else Undo.Deleted.SELL
        Undo(what, trade.record.id, tradeChange = null, fillChanges = mapOf(id to deleted.changeNumber))
    }?.also { changed() }

    /** **Delete trade**: the trade [id], then its shown buys and sells with its time. Null if it was deleted already. */
    suspend fun deleteTrade(id: String): Undo? = writing {
        val own = fills.liveOf(id)
        val trade = tradeWriter.markDeleted(id, notBefore = laterThan(own)) ?: return@writing null
        val changes = own.mapNotNull { fillWriter.markDeleted(it.record.id, at = trade.record.updatedAt) }.associate { it.record.id to it.changeNumber }
        Undo(Undo.Deleted.TRADE, id, trade.changeNumber, changes)
    }?.also { changed() }

    /**
     * **Undo**: brings back each record of [undo] that is still as its
     * delete left it, the trade first. A buy or sell comes back only to a
     * trade that is shown, also one that sync brought back meanwhile. If
     * the trade stays deleted, nothing comes back ("Deleting and the wipe",
     * point 3, and "A press twice or late").
     */
    suspend fun undo(undo: Undo) {
        val wrote = writing {
            val own = undo.fillChanges.mapNotNull { (id, change) -> fills.find(id)?.takeIf { it.record.isDeleted && it.changeNumber == change } }
            val stored = trades.find(undo.tradeId) ?: return@writing false
            val trade = when {
                !stored.record.isDeleted -> if (own.isEmpty()) return@writing false else moved(stored, own)
                // The restore of the trade is the write that its buys and sells go with. They have the trade's time since the delete.
                stored.changeNumber == undo.tradeChange -> tradeWriter.restore(undo.tradeId)
                else -> null
            } ?: return@writing false
            own.forEach { fillWriter.restore(it.record.id, at = trade.record.updatedAt) }
            true
        }
        if (wrote) changed()
    }

    /**
     * Wipes each record of [undo] that is still as its delete left it, once
     * the Undo has ended, and with a trade also what [sweep] deletes of it.
     * [whenWiped] runs last in the transaction: from then on no Undo can
     * bring the records back. Then it cuts the write-ahead file.
     */
    suspend fun wipe(undo: Undo, whenWiped: () -> Unit = {}) {
        val wiped = writing {
            var count = undo.fillChanges.count { (id, change) -> fills.find(id)?.changeNumber == change && wipeFill(id) }
            if (undo.tradeChange != null) {
                if (trades.find(undo.tradeId)?.changeNumber == undo.tradeChange && wipeTrade(undo.tradeId)) count++
                count += deleteFillsOfWiped(undo.tradeId)
            }
            whenWiped()
            count
        }
        // Sync holds a deleted record back until it is wiped. Now it can go.
        if (wiped > 0) changed()
        cutWriteAheadFile()
    }

    /**
     * Wipes every deleted record that is not wiped yet, but those of an
     * Undo that is still open, [openUndo]. Then it deletes and wipes each
     * buy or sell that is older than its deleted and wiped trade, and cuts
     * the write-ahead file, also when the database refused the rest
     * ("Deleting and the wipe", points 5 and 6). It runs at every start,
     * before a backup and after a restore. False if the file could not be
     * cut now.
     */
    suspend fun sweep(openUndo: Set<String> = emptySet()): Boolean {
        try {
            val wiped = writing {
                trades.deletedNotWipedIds().count { it !in openUndo && wipeTrade(it) } +
                    fills.deletedNotWipedIds().count { it !in openUndo && wipeFill(it) } +
                    deleteWithTheirTrade(fills.olderThanTheirWipedTrade())
            }
            if (wiped > 0) changed()
        } catch (refused: SQLException) {
            // What an earlier wipe cleared can still be in the file.
            cutWriteAheadFile()
            throw refused
        }
        return cutWriteAheadFile()
    }

    /**
     * Deletes and wipes each buy or sell that is older than its trade
     * [tradeId], if that is deleted and wiped, with the time of the trade
     * (docs/apps/trades/spec.md, "What syncs", point 5). Call it in the
     * transaction that makes it so. Returns how many it deleted.
     */
    internal suspend fun deleteFillsOfWiped(tradeId: String): Int = deleteWithTheirTrade(fills.olderThanTheirWipedTrade(tradeId))

    /** Settings chose [currency]. The first choice makes the settings record, and the currency in use writes nothing. */
    suspend fun setCurrency(currency: String) {
        val wrote = writing {
            if (currency == findCurrency()) return@writing false
            val inUse = TradesRules.settingsInUse(settings.live())
            if (inUse == null) {
                settingsWriter.create { fields, number -> allowed(SettingsEntity(fields, number, currency)) }
            } else {
                settingsWriter.update(inUse.record.id) { allowed(it.copy(currency = currency)) }
            }
            true
        }
        if (wrote) changed()
    }

    private suspend fun currencyNow(region: String): String = TradesRules.settingsInUse(settings.live())?.currency ?: region

    private suspend fun liveTrade(id: String): TradeEntity? = trades.find(id)?.takeUnless { it.record.isDeleted }

    private suspend fun tradeNow(id: String): Trade? = liveTrade(id)?.let { row ->
        Trade(id, row.asset, row.currency, row.reason, row.lesson, fills.liveOf(id).map { it.toFill() }.sortedWith(Fill.ORDER))
    }

    /** Counts one more write of a buy or sell in [trade], and moves its time past the last ones of [written], the ones that this write is about. */
    private suspend fun moved(trade: TradeEntity, written: List<FillEntity> = emptyList()): TradeEntity =
        checkNotNull(tradeWriter.update(trade.record.id, notBefore = laterThan(written)) { it.copy(fillChanges = oneMore(it.fillChanges)) })

    private suspend fun create(id: String, trade: TradeEntity, new: FillContent) {
        fillWriter.create(id, at = trade.record.updatedAt) { fields, number ->
            allowed(
                FillEntity(
                    fields,
                    number,
                    tradeId = trade.record.id,
                    side = new.dealing.side.code,
                    day = new.time.storedDay,
                    minuteOfDay = new.time.storedMinute,
                    quantity = new.dealing.quantity,
                    price = new.dealing.price,
                    feeMinor = new.feeMinor,
                ),
            )
        }
    }

    private suspend fun wipeTrade(id: String): Boolean = tradeWriter.wipe(id, TradesRules::wiped) != null

    private suspend fun wipeFill(id: String): Boolean = fillWriter.wipe(id, TradesRules::wiped) != null

    private suspend fun deleteWithTheirTrade(older: List<FillOfWipedTrade>): Int =
        older.count { fillWriter.deleteAndWipeAt(it.id, it.tradeUpdatedAt, TradesRules::wiped) != null }

    /** Cuts the write-ahead file, which still holds what a wipe or a page of sync took out of the records. False if it could not be cut now. */
    internal suspend fun cutWriteAheadFile(): Boolean = withContext(NonCancellable) { writeAhead.checkpointOrRetry() }

    private suspend fun <T> writing(write: suspend () -> T): T = withContext(NonCancellable) { database.withWriteTransaction<T> { write() } }

    private fun Written.alsoChanged(): Written = also { if (it == Written.WRITTEN) changed() }

    private companion object {
        /** `fillChanges` after one more write. After the last number it starts again. */
        fun oneMore(fillChanges: Int): Int = if (fillChanges == Int.MAX_VALUE) 0 else fillChanges + 1

        /** The first time after the last ones of [fills], within the times a record can hold. With none, the clock decides alone. */
        fun laterThan(fills: List<FillEntity>): Long =
            fills.maxOfOrNull { it.record.updatedAt }?.let { (it + 1).coerceAtMost(RecordTimes.LAST_MILLIS) } ?: RecordWriter.NO_TIME

        /** [row], checked last: nothing outside the limits is ever written. The text says nothing of what it holds. */
        fun allowed(row: TradeEntity): TradeEntity = row.also { require(TradesRules.isAllowed(it)) { "A trade outside its limits" } }

        fun allowed(row: FillEntity): FillEntity = row.also { require(TradesRules.isAllowed(it)) { "A buy or sell outside its limits" } }

        fun allowed(row: SettingsEntity): SettingsEntity = row.also { require(TradesRules.isAllowed(it)) { "A currency that is not in the table" } }

        /** Every stored side is one of the two: `TradesRules` lets no other in. */
        fun FillEntity.toFill(): Fill =
            Fill(record.id, record.createdAt, Dealing(checkNotNull(Side.ofCode(side)), quantity, price), timeOf(day, minuteOfDay), feeMinor)

        fun FillEntity.edited(edit: FillEdit): FillEntity {
            val time = edit.time ?: timeOf(day, minuteOfDay)
            return copy(
                side = edit.dealing?.side?.code ?: side,
                quantity = edit.dealing?.quantity ?: quantity,
                price = edit.dealing?.price ?: price,
                day = time.storedDay,
                minuteOfDay = time.storedMinute,
                feeMinor = edit.feeMinor ?: feeMinor,
            )
        }
    }
}
