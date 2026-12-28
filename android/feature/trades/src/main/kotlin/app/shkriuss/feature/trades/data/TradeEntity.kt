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
 * One asset in one currency, with a reason and a lesson (table `trade` in
 * docs/apps/trades/spec.md). Its buys and sells are [FillEntity] records
 * that name it. Nothing that is worked out from them is stored: not a
 * result, nor whether the trade is closed. A deleted trade keeps its
 * content until it is wiped (ADR 0042). `TradesRules` holds the limits of
 * every column.
 */
@Entity(
    tableName = TradeEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true)],
)
data class TradeEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The asset's name: 1 to 40 code points, one line, no space at either end. */
    val asset: String,
    /** The ISO 4217 code of the currency of its prices and fees, from the table of `core/money`. */
    val currency: String,
    /** Why it was opened: 0 to 2,000 code points. */
    val reason: String,
    /** What came of it for the next one: 0 to 2,000 code points. */
    val lesson: String,
    /** How many times a buy or sell of it was added, changed, deleted or brought back, so that its `updatedAt` moves with them. */
    val fillChanges: Int,
) : Record<TradeEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): TradeEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "trade"
    }
}

/** What the list and Results need of a trade that is not deleted. The two long texts stay in the database. */
data class TradeHead(
    /** The `id` of the trade. */
    val id: String,
    /** When it was added, in milliseconds since 1970 UTC, for the order of the list. */
    val createdAt: Long,
    /** The asset's name. */
    val asset: String,
    /** The currency of its prices and fees. */
    val currency: String,
)

/** Reads of the trades. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface TradeDao : RecordDao<TradeEntity> {
    @Query("SELECT * FROM trade WHERE id = :id")
    override suspend fun find(id: String): TradeEntity?

    @Query("SELECT * FROM trade WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<TradeEntity>

    /** Every trade that is not deleted, in no order, for the list and Results. */
    @Query("SELECT id, createdAt, asset, currency FROM trade WHERE deletedAt IS NULL")
    suspend fun liveHeads(): List<TradeHead>

    /** How many trades are not deleted, for the limit of 10,000. */
    @Query("SELECT COUNT(*) FROM trade WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** The currency of every trade that is not deleted, each once, for **In use** in the currency dialog. */
    @Query("SELECT DISTINCT currency FROM trade WHERE deletedAt IS NULL")
    suspend fun liveCurrencies(): List<String>

    /** The `id`s of the deleted trades that are not in the wiped form yet (docs/apps/trades/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM trade WHERE deletedAt IS NOT NULL AND " +
            "(asset != '' OR currency != '' OR reason != '' OR lesson != '' OR fillChanges != 0)",
    )
    suspend fun deletedNotWipedIds(): List<String>
}
