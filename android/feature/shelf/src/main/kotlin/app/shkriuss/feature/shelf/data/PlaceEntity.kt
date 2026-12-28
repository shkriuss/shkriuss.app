package app.shkriuss.feature.shelf.data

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
 * A place that the user made (table `place` in docs/apps/shelf/spec.md).
 * Items name it by its `id` ([ItemEntity.placeId]), and nothing here says
 * which. A deleted place keeps its name until it is wiped (ADR 0042).
 * `ShelfRules` holds the limits.
 */
@Entity(
    tableName = PlaceEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true)],
)
data class PlaceEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** Its name: 1 to 60 code points, one line, no space at either end. */
    val name: String,
) : Record<PlaceEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): PlaceEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "place"
    }
}

/** Reads of the places. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface PlaceDao : RecordDao<PlaceEntity> {
    @Query("SELECT * FROM place WHERE id = :id")
    override suspend fun find(id: String): PlaceEntity?

    @Query("SELECT * FROM place WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<PlaceEntity>

    /** Every place that is not deleted, in no order. */
    @Query("SELECT * FROM place WHERE deletedAt IS NULL")
    suspend fun live(): List<PlaceEntity>

    /** How many places are not deleted, for the limit of 500. */
    @Query("SELECT COUNT(*) FROM place WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** The `id`s of the deleted places that are not in the wiped form yet (docs/apps/shelf/spec.md, "The wiped form"). */
    @Query("SELECT id FROM place WHERE deletedAt IS NOT NULL AND name != ''")
    suspend fun deletedNotWipedIds(): List<String>

    /** Fails while one of the three tables of Shelf cannot be read. What it gives means nothing. */
    @Query("SELECT EXISTS(SELECT 1 FROM place) OR EXISTS(SELECT 1 FROM item) OR EXISTS(SELECT 1 FROM photo)")
    suspend fun tryTables(): Boolean
}
