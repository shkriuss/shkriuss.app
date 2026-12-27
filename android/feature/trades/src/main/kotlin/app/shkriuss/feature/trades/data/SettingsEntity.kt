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
 * The settings that belong to the user's data (table `settings` in
 * docs/apps/trades/spec.md, ADR 0036). Several phones can each make one, so
 * `TradesRules.settingsInUse` says which one counts. Trades never deletes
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
    /** The currency that new trades start in: a code of the table of `core/money`. */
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

    /** The settings records that are not deleted: at most one for each phone. */
    @Query("SELECT * FROM settings WHERE deletedAt IS NULL")
    suspend fun live(): List<SettingsEntity>

    /** Fails while one of the three tables of Trades cannot be read. What it gives means nothing. */
    @Query("SELECT EXISTS(SELECT 1 FROM trade) OR EXISTS(SELECT 1 FROM fill) OR EXISTS(SELECT 1 FROM settings)")
    suspend fun tryTables(): Boolean
}
