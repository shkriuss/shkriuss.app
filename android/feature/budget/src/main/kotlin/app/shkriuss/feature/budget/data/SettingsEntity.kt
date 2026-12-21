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
 * The settings that belong to the user's data (table `settings` in
 * docs/apps/budget/spec.md, ADR 0036). The one in use is the newest record
 * that is not deleted (`BudgetRules.settingsInUse`). Budget never deletes
 * one.
 */
@Entity(
    tableName = SettingsEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true)],
)
data class SettingsEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The code of the currency that new entries and limits start in: a code of Budget's table. */
    val currency: String,
) : Record<SettingsEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): SettingsEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "settings"
    }
}

/** Reads of the settings records. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface SettingsDao : RecordDao<SettingsEntity> {
    @Query("SELECT * FROM settings WHERE id = :id")
    override suspend fun find(id: String): SettingsEntity?

    @Query("SELECT * FROM settings WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<SettingsEntity>

    /** Fails while one of the four tables of Budget cannot be read. What it gives means nothing. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM settings) OR EXISTS(SELECT 1 FROM category) OR " +
            "EXISTS(SELECT 1 FROM entry) OR EXISTS(SELECT 1 FROM month_limit)",
    )
    suspend fun tryTables(): Boolean

    /** The settings records that are not deleted. */
    @Query("SELECT * FROM settings WHERE deletedAt IS NULL")
    suspend fun live(): List<SettingsEntity>
}
