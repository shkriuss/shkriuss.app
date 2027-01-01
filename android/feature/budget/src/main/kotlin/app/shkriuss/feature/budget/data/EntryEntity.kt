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
import app.shkriuss.feature.budget.BudgetLimits

/**
 * One amount spent or received (table `entry` in
 * docs/apps/budget/spec.md). Its `categoryId` may name a category that is
 * deleted or not stored: then it shows under No category, and goes back
 * when the category comes back. A deleted entry keeps its content until
 * it is wiped (ADR 0042). `BudgetRules.isStored` holds the limits of
 * every column.
 */
@Entity(
    tableName = EntryEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("day"), Index("categoryId")],
)
data class EntryEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** 0 for spending, 1 for income. */
    val kind: Int,
    /** The amount, in minor units of [currency]: 1 to 999,999,999,999 (ADR 0048). */
    val amountMinor: Long,
    /** The ISO 4217 code of a currency of Budget's table. */
    val currency: String,
    /** The `id` of its category, or `""` for none. */
    val categoryId: String,
    /** The day, in days since 1970-01-01: 0 to 47,846, so up to 31 December 2100. */
    val day: Int,
    /** The note: 0 to 100 code points, one line, no space at either end. */
    val note: String,
) : Record<EntryEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): EntryEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "entry"
    }
}

/** Reads of the entries. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface EntryDao : RecordDao<EntryEntity> {
    @Query("SELECT * FROM entry WHERE id = :id")
    override suspend fun find(id: String): EntryEntity?

    @Query("SELECT * FROM entry WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<EntryEntity>

    /** The entries that are not deleted, from the day [first] to the day [last], in no order: one month's. */
    @Query("SELECT * FROM entry WHERE deletedAt IS NULL AND day BETWEEN :first AND :last")
    suspend fun liveBetween(first: Int, last: Int): List<EntryEntity>

    /** How many entries are not deleted, for the limit of 100,000. */
    @Query("SELECT COUNT(*) FROM entry WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** How many entries are not deleted and name the category [categoryId], in every month, for **Delete category**. */
    @Query("SELECT COUNT(*) FROM entry WHERE deletedAt IS NULL AND categoryId = :categoryId")
    suspend fun liveCountOf(categoryId: String): Int

    /** The currency of every entry that is not deleted, each once, for **In use** in the currency dialog. */
    @Query("SELECT DISTINCT currency FROM entry WHERE deletedAt IS NULL")
    suspend fun liveCurrencies(): List<String>

    /** The `id`s of the deleted entries that are not in the wiped form yet (docs/apps/budget/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM entry WHERE deletedAt IS NOT NULL AND (kind != 0 OR amountMinor != 0 OR currency != '' OR " +
            "categoryId != '' OR day != 0 OR note != '')",
    )
    suspend fun deletedNotWipedIds(): List<String>

    /**
     * The `id`s of the entries, not deleted, with a note outside its
     * limits, which an older version stored. The sweep repairs them.
     */
    @Query(
        "SELECT id FROM entry WHERE deletedAt IS NULL AND (trim(note, " + RecordSql.SPACES + ") != note" +
            " OR note GLOB " + RecordSql.CONTROL_CHARACTER +
            " OR instr(note, char(0)) > 0" +
            " OR length(note) > ${BudgetLimits.MOST_NOTE_CODE_POINTS})",
    )
    suspend fun idsOutsideLimits(): List<String>
}
