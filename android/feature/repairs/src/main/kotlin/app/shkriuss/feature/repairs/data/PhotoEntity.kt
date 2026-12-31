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
 * One photo of an entry (table `photo` in docs/apps/repairs/spec.md). The
 * image is not here: it is an encrypted file of its own, the photo's
 * stream, whose name is the `id` of this record. Here is its key, wrapped
 * by `core/crypto`. A photo is added or removed, never changed.
 *
 * A deleted photo keeps its content until it is wiped, and still names its
 * entry after that (ADR 0042).
 */
@Entity(
    tableName = PhotoEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("entryId")],
)
data class PhotoEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of its entry. */
    val entryId: String,
    /** Its place among the photos that one Save added, in the order they were made: 0 to 7. */
    val position: Int,
    /** The length of the JPEG in bytes, before encryption: 1 to 10,000,000. The length of the stream follows from it. */
    val size: Long,
    /** The file key, wrapped: 50 to 1,024 bytes. */
    val wrappedKey: ByteArray,
) : Record<PhotoEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): PhotoEntity = copy(record = record, changeNumber = changeNumber)

    /** Compares the bytes of the key too: `RecordWriter` writes nothing if a change leaves the row equal. */
    override fun equals(other: Any?): Boolean =
        other is PhotoEntity && wrappedKey.contentEquals(other.wrappedKey) && withoutKey() == other.withoutKey()

    override fun hashCode(): Int = withoutKey().hashCode()

    private fun withoutKey(): List<Any> = listOf(record, changeNumber, entryId, position, size)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "photo"
    }
}

/** What a list and a form need of a photo. */
data class PhotoHead(
    /** The `id` of the photo. */
    val id: String,
    /** The `id` of its entry. */
    val entryId: String,
    /** The length of the JPEG in bytes. */
    val size: Long,
)

/** When a photo changed last: its entry is never older than that (ADR 0046). */
data class PhotoTime(
    /** The `id` of the photo. */
    val id: String,
    /** The `id` of its entry. */
    val entryId: String,
    /** Its `updatedAt`. */
    val updatedAt: Long,
)

/** The wrapped key of a photo. */
class PhotoKey(
    /** The `id` of the photo. */
    val id: String,
    /** Its file key, wrapped. */
    val wrappedKey: ByteArray,
)

/** How many photos are shown, and how many bytes they have: "85 photos, 42 MB of 2 GB". */
data class PhotoTotals(
    /** The shown photos. */
    val count: Int,
    /** Their bytes, before encryption. */
    val bytes: Long,
)

/** A shown photo is one that is not deleted, of an entry that is not deleted. */
private const val FROM_SHOWN = " FROM photo JOIN entry ON entry.id = photo.entryId WHERE photo.deletedAt IS NULL AND entry.deletedAt IS NULL "

private const val SHOWN_HEAD = "SELECT photo.id AS id, photo.entryId AS entryId, photo.size AS size$FROM_SHOWN"

/** Photo order: by when a photo was added, then by its place in its Save, then by `id` (docs/apps/meals/spec.md, "Table `photo`"). */
private const val PHOTO_ORDER = " ORDER BY photo.createdAt, photo.position, photo.id"

/** True of a photo that is not in the wiped form (docs/apps/repairs/spec.md, "The wiped form"). */
private const val HAS_CONTENT = "(position != 0 OR size != 0 OR length(wrappedKey) != 0)"

/** True of a photo whose entry is stored, deleted or not. */
private const val OF_A_STORED_ENTRY = "entryId IN (SELECT id FROM entry)"

/**
 * The photos that go with their deleted and wiped entry, each with the
 * entry's time: those that are older than the entry (ADR 0046). An entry
 * with no title is a wiped one, since no entry is ever partly wiped.
 */
private const val LEFT_BY_THEIR_ENTRY =
    "SELECT photo.id AS id, photo.entryId AS entryId, entry.updatedAt AS updatedAt FROM photo JOIN entry ON entry.id = photo.entryId " +
        "WHERE photo.deletedAt IS NULL AND entry.deletedAt IS NOT NULL AND entry.title = '' AND photo.updatedAt < entry.updatedAt"

/** Reads of the photos. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface PhotoDao : RecordDao<PhotoEntity> {
    @Query("SELECT * FROM photo WHERE id = :id")
    override suspend fun find(id: String): PhotoEntity?

    @Query("SELECT * FROM photo WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<PhotoEntity>

    /**
     * As [changedSince], but only the photos whose entry is stored, deleted
     * or not: a backup lists these. A restore refuses a photo without its
     * entry, and only sync can bring one before its entry.
     */
    @Query("SELECT * FROM photo WHERE $OF_A_STORED_ENTRY AND " + RecordSql.CHANGED_SINCE)
    suspend fun changedSinceOfStoredEntries(afterChangeNumber: Long, limit: Int): List<PhotoEntity>

    /** The shown photos of the entry [entryId], in photo order. */
    @Query(SHOWN_HEAD + "AND entry.id = :entryId" + PHOTO_ORDER)
    suspend fun shownOfEntry(entryId: String): List<PhotoHead>

    /** The shown photos of every entry that names the thing [thingId], in photo order. */
    @Query(SHOWN_HEAD + "AND entry.thingId = :thingId" + PHOTO_ORDER)
    suspend fun shownOfThing(thingId: String): List<PhotoHead>

    /** The shown photos of every entry of the group Other, in photo order. */
    @Query(SHOWN_HEAD + "AND entry." + IS_IN_OTHER + PHOTO_ORDER)
    suspend fun shownOfOther(): List<PhotoHead>

    /** When each shown photo of the entry [entryId] changed last. */
    @Query("SELECT id, entryId, updatedAt FROM photo WHERE deletedAt IS NULL AND entryId = :entryId")
    suspend fun timesOfEntry(entryId: String): List<PhotoTime>

    /** When each shown photo of the entries that name the thing [thingId] changed last. */
    @Query("SELECT photo.id AS id, photo.entryId AS entryId, photo.updatedAt AS updatedAt" + FROM_SHOWN + "AND entry.thingId = :thingId")
    suspend fun timesOfThing(thingId: String): List<PhotoTime>

    /** How many photos are shown, and their bytes: for the limit of 2 GB, and for Settings. */
    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(photo.size), 0) AS bytes$FROM_SHOWN")
    suspend fun shownTotals(): PhotoTotals

    /** Every photo that is not deleted and whose entry is stored, deleted or not: a backup holds the streams of these. */
    @Query("SELECT id, entryId, size FROM photo WHERE deletedAt IS NULL AND $OF_A_STORED_ENTRY ORDER BY changeNumber")
    suspend fun ofStoredEntries(): List<PhotoHead>

    /** The `id` of each deleted photo that is not in the wiped form. */
    @Query("SELECT id FROM photo WHERE deletedAt IS NOT NULL AND $HAS_CONTENT")
    suspend fun deletedWithContent(): List<String>

    /** The `id` of every photo that is not wiped, also of one that shows nowhere: its stream stays on the phone. */
    @Query("SELECT id FROM photo WHERE deletedAt IS NULL OR $HAS_CONTENT")
    suspend fun notWiped(): List<String>

    /** Every photo that is left by its deleted and wiped entry, with the time of that entry (docs/apps/repairs/spec.md, "Deleting and the wipe", point 4). */
    @Query(LEFT_BY_THEIR_ENTRY)
    suspend fun leftByTheirEntries(): List<PhotoTime>

    /** As [leftByTheirEntries], for the entry [entryId] only. */
    @Query("$LEFT_BY_THEIR_ENTRY AND entry.id = :entryId")
    suspend fun leftByEntry(entryId: String): List<PhotoTime>

    /**
     * Up to [limit] photos that hold a key, deleted ones that are not wiped
     * too: those whose `id` comes after [afterId], in the order of the
     * `id`s. The move of the file keys reads them so, page by page.
     */
    @Query("SELECT id, wrappedKey FROM photo WHERE id > :afterId AND length(wrappedKey) > 0 ORDER BY id LIMIT :limit")
    suspend fun keysAfter(afterId: String, limit: Int): List<PhotoKey>
}
