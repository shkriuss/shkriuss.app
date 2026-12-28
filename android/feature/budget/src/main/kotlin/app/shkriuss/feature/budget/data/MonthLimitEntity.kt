package app.shkriuss.feature.budget.data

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
 * The most to spend in one spending category each month, from the month
 * [fromMonth] on, until a limit with a later `fromMonth` counts (table
 * `month_limit` in docs/apps/budget/spec.md, "Limits"). A null
 * [amountMinor] is "no limit" from that month on. A deleted limit keeps
 * its content until it is wiped (ADR 0042). `BudgetRules.isStored` holds
 * the limits of every column.
 */
@Entity(
    tableName = MonthLimitEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("categoryId")],
)
data class MonthLimitEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of its category. */
    val categoryId: String,
    /** The first month it counts for, in months since January 1970: 0 to 1,571, so up to December 2100. */
    val fromMonth: Int,
    /** The limit, in minor units of [currency]: 1 to 999,999,999,999, or null for "no limit". */
    val amountMinor: Long?,
    /** The code of the limit's currency, or `""` when [amountMinor] is null. */
    val currency: String,
) : Record<MonthLimitEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): MonthLimitEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "month_limit"
    }
}

/** A limit that is older than its deleted and wiped category, and goes with the category's time (ADR 0046). */
data class LimitOfWipedCategory(
    /** The `id` of the limit. */
    val id: String,
    /** The `updatedAt` of its category. */
    val categoryUpdatedAt: Long,
)

/** What the two reads of [LimitOfWipedCategory] share. A deleted category with no name is wiped: `BudgetRules` lets none be partly wiped. */
private const val OLDER_THAN_THEIR_WIPED_CATEGORY =
    "SELECT month_limit.id AS id, category.updatedAt AS categoryUpdatedAt FROM month_limit JOIN category ON category.id = month_limit.categoryId " +
        "WHERE month_limit.deletedAt IS NULL AND category.deletedAt IS NOT NULL AND category.name = '' AND month_limit.updatedAt < category.updatedAt"

/** Reads of the limits. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface MonthLimitDao : RecordDao<MonthLimitEntity> {
    @Query("SELECT * FROM month_limit WHERE id = :id")
    override suspend fun find(id: String): MonthLimitEntity?

    @Query("SELECT * FROM month_limit WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<MonthLimitEntity>

    /** The limits that are not deleted, in no order. */
    @Query("SELECT * FROM month_limit WHERE deletedAt IS NULL")
    suspend fun live(): List<MonthLimitEntity>

    /** The limits of the category [categoryId] that are not deleted, of every month. */
    @Query("SELECT * FROM month_limit WHERE deletedAt IS NULL AND categoryId = :categoryId")
    suspend fun liveOf(categoryId: String): List<MonthLimitEntity>

    /** The currency of every limit that is not deleted and has an amount, each once, for **In use** in the currency dialog. */
    @Query("SELECT DISTINCT currency FROM month_limit WHERE deletedAt IS NULL AND amountMinor IS NOT NULL")
    suspend fun liveCurrencies(): List<String>

    /** The `id`s of the deleted limits that are not in the wiped form yet (docs/apps/budget/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM month_limit WHERE deletedAt IS NOT NULL AND (categoryId != '' OR fromMonth != 0 OR " +
            "amountMinor IS NULL OR amountMinor != 0 OR currency != '')",
    )
    suspend fun deletedNotWipedIds(): List<String>

    /**
     * Each limit that is not deleted, of a category that is deleted and
     * wiped, and whose `updatedAt` is before the category's
     * (docs/apps/budget/spec.md, "A limit of a deleted category"). One with
     * the category's time or a later one is not in it.
     */
    @Query(OLDER_THAN_THEIR_WIPED_CATEGORY)
    suspend fun olderThanTheirWipedCategory(): List<LimitOfWipedCategory>

    /** What [olderThanTheirWipedCategory] gives, of the category [categoryId] only. */
    @Query("$OLDER_THAN_THEIR_WIPED_CATEGORY AND category.id = :categoryId")
    suspend fun olderThanTheirWipedCategory(categoryId: String): List<LimitOfWipedCategory>
}
