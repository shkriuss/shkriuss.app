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
 * One thing, or several of the same kind (table `item` in
 * docs/apps/shelf/spec.md). Its photos are [PhotoEntity] records that name
 * it. A deleted item keeps its content until it is wiped (ADR 0042).
 * `ShelfRules` holds the limits of every column.
 */
@Entity(
    tableName = ItemEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("placeId")],
)
data class ItemEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** What it is: 1 to 100 code points, one line, no space at either end. */
    val name: String,
    /**
     * The `id` of its place, or empty for none. The place may be deleted or
     * not stored: then the item shows under No place, and this stays as it
     * is, so the item goes back if the place comes back.
     */
    val placeId: String,
    /** Where in the place it is: 0 to 100 code points, one line. An item with no place can have one too. */
    val spot: String,
    /** How many there are: 1 to 9,999. */
    val pieces: Int,
    /** The note: 0 to 1,000 code points. */
    val note: String,
    /** How many times a photo of it was added, removed or brought back, so that its `updatedAt` moves with them. */
    val photoChanges: Int,
) : Record<ItemEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): ItemEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "item"
    }
}

/** What a list needs of an item that is not deleted. Its note, which can be long, stays in the database. */
data class ItemHead(
    /** The `id` of the item. */
    val id: String,
    /** When it was added, in milliseconds since 1970 UTC, for the order of the lists. */
    val createdAt: Long,
    /** What it is. */
    val name: String,
    /** The `id` of its place as it is stored, or empty. */
    val placeId: String,
    /** Where in the place it is. */
    val spot: String,
    /** How many there are. */
    val pieces: Int,
)

/** The note of one item, for a search. */
data class ItemNote(
    /** The `id` of the item. */
    val id: String,
    /** Its note, not empty. */
    val note: String,
)

/** How many items name one place. */
data class PlaceCount(
    /** The `id` of the place as the items name it, or empty for none. */
    val placeId: String,
    /** How many items that are not deleted name it. */
    val count: Int,
)

/** Reads of the items. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface ItemDao : RecordDao<ItemEntity> {
    @Query("SELECT * FROM item WHERE id = :id")
    override suspend fun find(id: String): ItemEntity?

    @Query("SELECT * FROM item WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<ItemEntity>

    /** Every item that is not deleted, in no order. */
    @Query("SELECT id, createdAt, name, placeId, spot, pieces FROM item WHERE deletedAt IS NULL")
    suspend fun liveHeads(): List<ItemHead>

    /**
     * Up to [limit] notes that are not empty, of items that are not
     * deleted: those whose `id` comes after [afterId], in the order of
     * their `id`s. A search reads them page by page, from "" on, so that
     * not every note is in memory at once.
     */
    @Query("SELECT id, note FROM item WHERE deletedAt IS NULL AND note != '' AND id > :afterId ORDER BY id LIMIT :limit")
    suspend fun liveNotesAfter(afterId: String, limit: Int): List<ItemNote>

    /** For each place that an item names which is not deleted, how many do. */
    @Query("SELECT placeId, COUNT(*) AS count FROM item WHERE deletedAt IS NULL GROUP BY placeId")
    suspend fun liveCountsByPlace(): List<PlaceCount>

    /** How many items are not deleted, for the limit of 10,000. */
    @Query("SELECT COUNT(*) FROM item WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** The `id`s of the deleted items that are not in the wiped form yet (docs/apps/shelf/spec.md, "The wiped form"). */
    @Query(
        "SELECT id FROM item WHERE deletedAt IS NOT NULL AND " +
            "(name != '' OR placeId != '' OR spot != '' OR pieces != 0 OR note != '' OR photoChanges != 0)",
    )
    suspend fun deletedNotWipedIds(): List<String>
}
