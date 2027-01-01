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
 * One photo of an item (table `photo` in docs/apps/shelf/spec.md). The JPEG
 * is a file of its own beside the database, its stream, named by the
 * record's `id` and encrypted with the photo's own key. This row holds that
 * key, wrapped by `core/crypto` (blob kind 4). A photo is added or removed,
 * never edited.
 *
 * A deleted photo keeps its content until it is wiped, and its [itemId]
 * after that too (ADR 0042). `ShelfRules` holds the limits of every column.
 */
@Entity(
    tableName = PhotoEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("itemId")],
)
data class PhotoEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of its item. */
    val itemId: String,
    /** Its position among the new photos of its Save, in the order they were made: 0 to 3. */
    val position: Int,
    /** The JPEG's length in bytes, before encryption: 1 to 10,000,000. The length of its stream follows from it. */
    val size: Long,
    /** Its file key, wrapped: 50 to 1,024 bytes. */
    val wrappedKey: ByteArray,
) : Record<PhotoEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): PhotoEntity =
        copy(record = record, changeNumber = changeNumber)

    /** By the bytes of the key: `RecordWriter` writes nothing for a change that leaves a row equal. */
    override fun equals(other: Any?): Boolean = other is PhotoEntity && plain() == other.plain() && wrappedKey.contentEquals(other.wrappedKey)

    override fun hashCode(): Int = 31 * plain().hashCode() + wrappedKey.contentHashCode()

    /** Everything but the key. */
    private fun plain(): List<Any> = listOf(record, changeNumber, itemId, position, size)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "photo"
    }
}

/** One photo that is not deleted, without its key. */
data class PhotoHead(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** The `id` of its item. */
    val itemId: String,
    /** Its position among the new photos of its Save. */
    val position: Int,
    /** The JPEG's length in bytes, before encryption. */
    val size: Long,
    /** When it was added, in milliseconds since 1970 UTC. */
    val createdAt: Long,
)

/** A photo that is older than its deleted and wiped item, and goes with the item's time (ADR 0046). */
data class PhotoOfWipedItem(
    /** The `id` of the photo. */
    val id: String,
    /** The `id` of its item. */
    val itemId: String,
    /** The `updatedAt` of its item. */
    val itemUpdatedAt: Long,
)

/** The size of one photo. */
data class PhotoSize(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** The JPEG's length in bytes, before encryption. */
    val size: Long,
)

/** The wrapped key of one photo. */
class PhotoKey(
    /** The record's `id`. */
    val id: String,
    /** Its file key, wrapped. */
    val wrappedKey: ByteArray,
)

/** How many photos are shown, and their bytes: "310 photos, 160 MB of 2 GB". */
data class PhotoTotals(
    /** The shown photos. */
    val count: Int,
    /** Their bytes, before encryption. */
    val bytes: Long,
)

/** What the two reads of [PhotoOfWipedItem] share. A deleted item with no name is wiped: `ShelfRules` lets none be partly wiped. */
private const val OLDER_THAN_THEIR_WIPED_ITEM =
    "SELECT photo.id AS id, photo.itemId AS itemId, item.updatedAt AS itemUpdatedAt FROM photo JOIN item ON item.id = photo.itemId " +
        "WHERE photo.deletedAt IS NULL AND item.deletedAt IS NOT NULL AND item.name = '' AND photo.updatedAt < item.updatedAt"

/** A photo with this is not in the wiped form (docs/apps/shelf/spec.md, "The wiped form"). */
private const val HAS_CONTENT = "(position != 0 OR size != 0 OR length(wrappedKey) != 0)"

/** Reads of the photos. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface PhotoDao : RecordDao<PhotoEntity> {
    @Query("SELECT * FROM photo WHERE id = :id")
    override suspend fun find(id: String): PhotoEntity?

    @Query("SELECT * FROM photo WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<PhotoEntity>

    /**
     * As [changedSince], without the photos whose item is not stored. A
     * backup holds these: a restore refuses a photo without its item
     * (docs/apps/shelf/spec.md, "Backup contents").
     */
    @Query("SELECT * FROM photo WHERE itemId IN (SELECT id FROM item) AND " + RecordSql.CHANGED_SINCE)
    suspend fun changedSinceOfStoredItems(afterChangeNumber: Long, limit: Int): List<PhotoEntity>

    /** Every photo that is not deleted, in no order, also those whose item is deleted or not here. */
    @Query("SELECT id, itemId, position, size, createdAt FROM photo WHERE deletedAt IS NULL")
    suspend fun liveHeads(): List<PhotoHead>

    /** The photos of the item [itemId] that are not deleted, without their keys, in no order. */
    @Query("SELECT id, itemId, position, size, createdAt FROM photo WHERE deletedAt IS NULL AND itemId = :itemId")
    suspend fun liveHeadsOf(itemId: String): List<PhotoHead>

    /** The photos of the item [itemId] that are not deleted, whole. */
    @Query("SELECT * FROM photo WHERE deletedAt IS NULL AND itemId = :itemId")
    suspend fun liveOf(itemId: String): List<PhotoEntity>

    /** How many photos are shown, and their bytes: neither they nor their items are deleted. For the limit of 2 GB, and for Settings. */
    @Query(
        "SELECT COUNT(*) AS count, COALESCE(SUM(photo.size), 0) AS bytes FROM photo JOIN item ON item.id = photo.itemId " +
            "WHERE photo.deletedAt IS NULL AND item.deletedAt IS NULL",
    )
    suspend fun shownTotals(): PhotoTotals

    /**
     * The `id` and the size of every photo that is not deleted and whose
     * item is stored, in the order of the change numbers: a backup holds
     * the streams of these (docs/apps/shelf/spec.md, "Backup contents").
     */
    @Query("SELECT id, size FROM photo WHERE deletedAt IS NULL AND itemId IN (SELECT id FROM item) ORDER BY changeNumber")
    suspend fun sizesOfStoredItems(): List<PhotoSize>

    /** The `id`s of the deleted photos that are not in the wiped form yet. */
    @Query("SELECT id FROM photo WHERE deletedAt IS NOT NULL AND $HAS_CONTENT")
    suspend fun deletedNotWipedIds(): List<String>

    /** The `id` of every photo that is not wiped, also one that shows nowhere: the phone keeps its stream. */
    @Query("SELECT id FROM photo WHERE deletedAt IS NULL OR $HAS_CONTENT")
    suspend fun unwipedIds(): List<String>

    /**
     * Each photo that is not deleted, of an item that is deleted and wiped,
     * and whose `updatedAt` is before the item's (docs/apps/shelf/spec.md,
     * "Deleting and the wipe", point 4). One with the item's time or a
     * later one is not in it.
     */
    @Query(OLDER_THAN_THEIR_WIPED_ITEM)
    suspend fun olderThanTheirWipedItem(): List<PhotoOfWipedItem>

    /** What [olderThanTheirWipedItem] gives, of the item [itemId] only. */
    @Query("$OLDER_THAN_THEIR_WIPED_ITEM AND item.id = :itemId")
    suspend fun olderThanTheirWipedItem(itemId: String): List<PhotoOfWipedItem>

    /**
     * Up to [limit] photos that hold a wrapped key, deleted ones that are
     * not wiped too: those whose `id` comes after [afterId], in the order
     * of their `id`s. The move of the file keys reads them page by page.
     */
    @Query("SELECT id, wrappedKey FROM photo WHERE id > :afterId AND length(wrappedKey) > 0 ORDER BY id LIMIT :limit")
    suspend fun keysAfter(afterId: String, limit: Int): List<PhotoKey>
}
