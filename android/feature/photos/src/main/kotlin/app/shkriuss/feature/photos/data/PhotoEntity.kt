package app.shkriuss.feature.photos.data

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
 * One photo or video (table `photo` in docs/apps/photos/spec.md). Its
 * content is a stream beside the database, named by the record's `id` and
 * encrypted with the photo's own key. This row holds that key, wrapped by
 * `core/crypto` (blob kind 4). The name, the type, the size and the content
 * never change. The place, the camera and the other details of a photo are
 * never here: they stay inside the encrypted photo (ADR 0057). A deleted
 * photo is always wiped (ADR 0042). `PhotosRules` holds the limits of every
 * column.
 */
@Entity(
    tableName = PhotoEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("takenAt"), Index("trashedAt"), Index("size")],
)
data class PhotoEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The name of the file, with its ending. Two photos can have the same. */
    val name: String,
    /** Its type: `image/` or `video/`, and the kind. */
    val mimeType: String,
    /** Its length in bytes, before encryption: 1 to 4,000,000,000. The length of its stream follows from it. */
    val size: Long,
    /** Its clock time (`ClockTime`): what a clock showed where it was taken, with no time zone. */
    val takenAt: Long,
    /** Where that time comes from: the `stored` value of a `TakenFrom`. */
    val takenFrom: Int,
    /** When it was moved to the trash, in milliseconds since 1970 UTC, or null. */
    val trashedAt: Long?,
    /** Its file key, wrapped: 50 to 1,024 bytes. */
    val wrappedKey: ByteArray,
) : Record<PhotoEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): PhotoEntity =
        copy(record = record, changeNumber = changeNumber)

    /** By the bytes of the key: `RecordWriter` writes nothing for a change that leaves a row equal. */
    override fun equals(other: Any?): Boolean = other is PhotoEntity && plain() == other.plain() && wrappedKey.contentEquals(other.wrappedKey)

    override fun hashCode(): Int = 31 * plain().hashCode() + wrappedKey.contentHashCode()

    /** Everything but the key. */
    private fun plain(): List<Any?> = listOf(record, changeNumber, name, mimeType, size, takenAt, takenFrom, trashedAt)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "photo"
    }
}

/** True for the type of a video. Every other photo is a picture. */
internal fun isVideo(mimeType: String): Boolean = mimeType.startsWith("video/")

/** What a square of the timeline or of an album knows of its photo. There can be 100,000 of them, so it is no more than a square needs. */
data class PhotoSquare(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** Its type. */
    val mimeType: String,
    /** Its length in bytes, before encryption. */
    val size: Long,
    /** Its clock time. */
    val takenAt: Long,
) {
    /** True for a video, which has a small play sign. */
    val isVideo: Boolean get() = isVideo(mimeType)
}

/** A photo in the trash. */
data class TrashedPhoto(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** Its type. */
    val mimeType: String,
    /** Its length in bytes, before encryption. */
    val size: Long,
    /** Its clock time. */
    val takenAt: Long,
    /** When it was moved to the trash, in milliseconds since 1970 UTC. */
    val trashedAt: Long,
) {
    /** True for a video, which the question before an erase counts by itself. */
    val isVideo: Boolean get() = isVideo(mimeType)
}

/** One photo that is not deleted, in the trash or not, without its key: for the open photo and its **Details**. */
data class PhotoHead(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** When it was added, in milliseconds since 1970 UTC. */
    val createdAt: Long,
    /** The name of the file, with its ending. */
    val name: String,
    /** Its type. */
    val mimeType: String,
    /** Its length in bytes, before encryption. */
    val size: Long,
    /** Its clock time. */
    val takenAt: Long,
    /** Where that time comes from. */
    val takenFrom: Int,
    /** When it was moved to the trash, or null. */
    val trashedAt: Long?,
) {
    /** True for a video. */
    val isVideo: Boolean get() = isVideo(mimeType)
}

/** All pictures or all videos, shown or in the trash. */
data class PhotosOfAKind(
    /** True for the videos. */
    val areVideos: Boolean,
    /** True for those in the trash. */
    val areTrashed: Boolean,
    /** How many they are. */
    val count: Int,
    /** Their bytes, before encryption. */
    val bytes: Long,
)

/** The size of one photo. */
data class SizeOfPhoto(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** Its length in bytes, before encryption. */
    val size: Long,
)

/** The wrapped key of one photo. */
class KeyOfPhoto(
    /** The record's `id`. */
    val id: String,
    /** Its file key, wrapped. */
    val wrappedKey: ByteArray,
)

/** What shows: neither deleted nor in the trash. */
internal const val SHOWN = "photo.deletedAt IS NULL AND photo.trashedAt IS NULL "

/** The order of the timeline and of an album (docs/apps/photos/spec.md, "Photos, the timeline", point 2). */
internal const val LATEST_FIRST = "ORDER BY photo.takenAt DESC, photo.createdAt DESC, photo.id "

/** The columns of a [PhotoSquare]. */
private const val SQUARE = "SELECT id, mimeType, size, takenAt FROM photo WHERE "

/**
 * What [PhotoDao.shownIn] reads. The plus signs keep SQLite from going
 * through every shown photo by an index: it looks up the photo of each entry.
 */
internal const val PHOTOS_OF_ALBUM = SQUARE + "+photo.deletedAt IS NULL AND +photo.trashedAt IS NULL " +
    "AND id IN (SELECT photoId FROM album_photo WHERE deletedAt IS NULL AND albumId = :albumId) " + LATEST_FIRST

/** Reads of the photos. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface PhotoDao : RecordDao<PhotoEntity> {
    @Query("SELECT * FROM photo WHERE id = :id")
    override suspend fun find(id: String): PhotoEntity?

    @Query("SELECT * FROM photo WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<PhotoEntity>

    /** Every shown photo, the latest first. */
    @Query(SQUARE + SHOWN + LATEST_FIRST)
    suspend fun shown(): List<PhotoSquare>

    /** Every shown photo that has an entry for the album [albumId], once, the latest first. */
    @Query(PHOTOS_OF_ALBUM)
    suspend fun shownIn(albumId: String): List<PhotoSquare>

    /** Every photo in the trash, the latest trashed first. */
    @Query("SELECT id, mimeType, size, takenAt, trashedAt FROM photo WHERE deletedAt IS NULL AND trashedAt IS NOT NULL ORDER BY trashedAt DESC, id")
    suspend fun trashed(): List<TrashedPhoto>

    /** The photo [id], or null if it is deleted or not stored. */
    @Query("SELECT id, createdAt, name, mimeType, size, takenAt, takenFrom, trashedAt FROM photo WHERE deletedAt IS NULL AND id = :id")
    suspend fun head(id: String): PhotoHead?

    /** True if the photo [id] is shown. */
    @Query("SELECT EXISTS(SELECT 1 FROM photo WHERE id = :id AND " + SHOWN + ")")
    suspend fun isShown(id: String): Boolean

    /** True if the photo [id] is stored and not deleted, in the trash or not. */
    @Query("SELECT EXISTS(SELECT 1 FROM photo WHERE id = :id AND deletedAt IS NULL)")
    suspend fun isHere(id: String): Boolean

    /**
     * The `id` of each shown photo of exactly [size] bytes, the first that
     * was added first. Without the pictures that hold another time than
     * [timeInFile], if that is not null. The time in a video depends on
     * the zone of the phone, so no video is left out.
     */
    @Query(
        "SELECT id FROM photo WHERE size = :size AND " + SHOWN +
            "AND (:timeInFile IS NULL OR takenAt = :timeInFile OR takenFrom != 0 OR substr(mimeType, 1, 6) = 'video/') ORDER BY createdAt, id",
    )
    suspend fun shownLike(size: Long, timeInFile: Long?): List<String>

    /** How many photos there are and their bytes: pictures and videos, shown and in the trash, each by itself. */
    @Query(
        "SELECT substr(mimeType, 1, 6) = 'video/' AS areVideos, trashedAt IS NOT NULL AS areTrashed, COUNT(*) AS count, SUM(size) AS bytes " +
            "FROM photo WHERE deletedAt IS NULL GROUP BY areVideos, areTrashed",
    )
    suspend fun totals(): List<PhotosOfAKind>

    /** How many photos there are, with those in the trash, for the limit of 100,000. */
    @Query("SELECT COUNT(*) FROM photo WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    /** The size of every photo, with those in the trash: what a backup holds. */
    @Query("SELECT id, size FROM photo WHERE deletedAt IS NULL")
    suspend fun sizes(): List<SizeOfPhoto>

    /** The `id` of every photo whose record is not in the wiped form: their streams stay. */
    @Query("SELECT id FROM photo WHERE length(wrappedKey) != 0")
    suspend fun unwipedIds(): List<String>

    /** Up to [limit] photos with a key, whose `id` comes after [afterId], in the order of their `id`s: for the move of the file keys. */
    @Query("SELECT id, wrappedKey FROM photo WHERE length(wrappedKey) != 0 AND id > :afterId ORDER BY id LIMIT :limit")
    suspend fun keysAfter(afterId: String, limit: Int): List<KeyOfPhoto>

    /** Fails while one of the three tables of Photos cannot be read. What it gives means nothing. */
    @Query("SELECT EXISTS(SELECT 1 FROM photo) OR EXISTS(SELECT 1 FROM album) OR EXISTS(SELECT 1 FROM album_photo)")
    suspend fun tryTables(): Boolean
}
