package app.shkriuss.feature.trades.data

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Query
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordSql

/**
 * One buy or sell of a trade (table `fill` in docs/apps/trades/spec.md).
 * Its trade never changes. If the trade is deleted or not stored, it shows
 * nowhere and counts nowhere. A deleted one keeps its content until it is
 * wiped, and its [tradeId] after that too (ADR 0042). `TradesRules` holds
 * the limits of every column.
 */
@Entity(
    tableName = FillEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("tradeId")],
)
data class FillEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of its trade. */
    val tradeId: String,
    /** 0 for a buy, 1 for a sell (`Side`). */
    val side: Int,
    /** The day, in days since 1970-01-01: 0 to 47,846, so up to 31 December 2100. */
    val day: Int,
    /** The time, in minutes after midnight: 0 to 1439. */
    val minuteOfDay: Int,
    /** The quantity, in hundred-millionths: 1 to 999,999,999,999,999,999 (ADR 0052). */
    val quantity: Long,
    /** The price of one, in hundred-millionths of the trade's currency: 0 to 999,999,999,999,999,999 (ADR 0052). */
    val price: Long,
    /** The fee, in minor units of the trade's currency: 0 to 999,999,999,999 (ADR 0048). */
    val feeMinor: Long,
) : Record<FillEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): FillEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "fill"
    }
}

/** A buy or sell that is older than its deleted and wiped trade, and goes with the trade's time (ADR 0046). */
data class FillOfWipedTrade(
    /** The `id` of the buy or sell. */
    val id: String,
    /** The `updatedAt` of its trade. */
    val tradeUpdatedAt: Long,
)

/** What the two reads of [FillOfWipedTrade] share. A deleted trade with no asset is wiped: `TradesRules` lets none be partly wiped. */
private const val OLDER_THAN_THEIR_WIPED_TRADE =
    "SELECT fill.id AS id, trade.updatedAt AS tradeUpdatedAt FROM fill JOIN trade ON trade.id = fill.tradeId " +
        "WHERE fill.deletedAt IS NULL AND trade.deletedAt IS NOT NULL AND trade.asset = '' AND fill.updatedAt < trade.updatedAt"

/** Reads of the buys and sells. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface FillDao : RecordDao<FillEntity> {
    @Query("SELECT * FROM fill WHERE id = :id")
    override suspend fun find(id: String): FillEntity?

    @Query("SELECT * FROM fill WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<FillEntity>

    /** Every buy and sell that is not deleted, in no order, also those whose trade is not here. */
    @Query("SELECT * FROM fill WHERE deletedAt IS NULL")
    suspend fun live(): List<FillEntity>

    /** The buys and sells of the trade [tradeId] that are not deleted, in no order. */
    @Query("SELECT * FROM fill WHERE tradeId = :tradeId AND deletedAt IS NULL")
    suspend fun liveOf(tradeId: String): List<FillEntity>

    /** How many buys and sells show: neither they nor their trades are deleted. For the limit of 50,000. */
    @Query("SELECT COUNT(*) FROM fill JOIN trade ON trade.id = fill.tradeId WHERE fill.deletedAt IS NULL AND trade.deletedAt IS NULL")
    suspend fun shownCount(): Int

    /** The `id`s of the deleted buys and sells that are not in the wiped form yet (docs/apps/trades/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM fill WHERE deletedAt IS NOT NULL AND " +
            "(side != 0 OR day != 0 OR minuteOfDay != 0 OR quantity != 0 OR price != 0 OR feeMinor != 0)",
    )
    suspend fun deletedNotWipedIds(): List<String>

    /**
     * Each buy and sell that is not deleted, of a trade that is deleted and
     * wiped, and whose `updatedAt` is before the trade's
     * (docs/apps/trades/spec.md, "What syncs", point 5). One with the
     * trade's time or a later one is not in it.
     */
    @Query(OLDER_THAN_THEIR_WIPED_TRADE)
    suspend fun olderThanTheirWipedTrade(): List<FillOfWipedTrade>

    /** What [olderThanTheirWipedTrade] gives, of the trade [tradeId] only. */
    @Query("$OLDER_THAN_THEIR_WIPED_TRADE AND trade.id = :tradeId")
    suspend fun olderThanTheirWipedTrade(tradeId: String): List<FillOfWipedTrade>
}
