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
 * One category that the user made, for spending or for income (table
 * `category` in docs/apps/budget/spec.md). No category is no row here: it
 * is fixed, so two phones never make two of it. A deleted category keeps
 * its content until it is wiped (ADR 0042). `BudgetRules.isStored` holds
 * the limits of every column.
 */
@Entity(
    tableName = CategoryEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true)],
)
data class CategoryEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The name: 1 to 40 code points, one line, no space at either end. */
    val name: String,
    /** 0 for spending, 1 for income. It never changes. */
    val kind: Int,
) : Record<CategoryEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): CategoryEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "category"
    }
}

/** Reads of the categories. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface CategoryDao : RecordDao<CategoryEntity> {
    @Query("SELECT * FROM category WHERE id = :id")
    override suspend fun find(id: String): CategoryEntity?

    @Query("SELECT * FROM category WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<CategoryEntity>

    /** The categories that are not deleted, in no order. */
    @Query("SELECT * FROM category WHERE deletedAt IS NULL")
    suspend fun live(): List<CategoryEntity>

    /** How many categories are not deleted, for the limit of 100. */
    @Query("SELECT COUNT(*) FROM category WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** The `id`s of the deleted categories that are not in the wiped form yet (docs/apps/budget/spec.md, "The wiped form"). */
    @Query("SELECT id FROM category WHERE deletedAt IS NOT NULL AND (name != '' OR kind != 0)")
    suspend fun deletedNotWipedIds(): List<String>

    /**
     * The `id`s of the categories, not deleted, with a name outside its
     * limits, which an older version stored. The sweep repairs them.
     */
    @Query(
        "SELECT id FROM category WHERE deletedAt IS NULL AND (name = '' OR trim(name, " + RecordSql.SPACES + ") != name" +
            " OR name GLOB " + RecordSql.CONTROL_CHARACTER +
            " OR instr(name, char(0)) > 0" +
            " OR length(name) > ${BudgetLimits.MOST_NAME_CODE_POINTS})",
    )
    suspend fun idsOutsideLimits(): List<String>
}
