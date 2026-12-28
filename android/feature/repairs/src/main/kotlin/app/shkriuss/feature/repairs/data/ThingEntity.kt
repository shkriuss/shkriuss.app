package app.shkriuss.feature.repairs.data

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
 * Something that gets repaired or serviced (table `thing` in
 * docs/apps/repairs/spec.md). It has only a name. Its entries name it
 * ([EntryEntity.thingId]); nothing here says which they are. A deleted
 * thing keeps its name until it is wiped (ADR 0042).
 */
@Entity(
    tableName = ThingEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true)],
)
data class ThingEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** Its name: 1 to 60 code points on one line, with no space at either end. */
    val name: String,
) : Record<ThingEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): ThingEntity = copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "thing"
    }
}

/** Reads of the things. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface ThingDao : RecordDao<ThingEntity> {
    @Query("SELECT * FROM thing WHERE id = :id")
    override suspend fun find(id: String): ThingEntity?

    @Query("SELECT * FROM thing WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<ThingEntity>

    /** The shown things, in no order. */
    @Query("SELECT * FROM thing WHERE deletedAt IS NULL")
    suspend fun shown(): List<ThingEntity>

    /** How many things are shown, for the limit of 200. */
    @Query("SELECT COUNT(*) FROM thing WHERE deletedAt IS NULL")
    suspend fun shownCount(): Int

    /** The `id` of each deleted thing that still has its name. */
    @Query("SELECT id FROM thing WHERE deletedAt IS NOT NULL AND name != ''")
    suspend fun deletedWithContent(): List<String>
}
