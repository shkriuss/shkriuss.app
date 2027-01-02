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
 * One album (table `album` in docs/apps/photos/spec.md). Which photos are in
 * it is in [AlbumPhotoEntity]. A deleted album is always wiped (ADR 0042).
 * `AlbumNames` holds the limits of its name.
 */
@Entity(tableName = AlbumEntity.TABLE, primaryKeys = ["id"], indices = [Index("changeNumber", unique = true)])
data class AlbumEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** Its name: 1 to 100 code points, one line, no space at either end. */
    val name: String,
) : Record<AlbumEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): AlbumEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "album"
    }
}

/** The name of an album that is not deleted. */
data class NameOfAlbum(
    /** The `id` of the album. */
    val id: String,
    /** Its name. */
    val name: String,
)

/** One square of **Albums**. */
data class AlbumSquare(
    /** The `id` of the album. */
    val id: String,
    /** Its name. */
    val name: String,
    /** How many photos it shows: "214 photos", or "Empty". */
    val photos: Int,
    /** Its newest shown photo, whose thumbnail it shows, or null if it shows none. */
    @Embedded(prefix = "newest_") val newest: PhotoSquare?,
)

/** The shown photos with an entry for the album of the query around it. SQLite looks up the photo of each entry, never the other way round. */
private const val SHOWN_IN_ALBUM =
    "FROM album_photo CROSS JOIN photo ON photo.id = album_photo.photoId " +
        "WHERE album_photo.albumId = album.id AND album_photo.deletedAt IS NULL AND " + SHOWN

/** Reads of the albums. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface AlbumDao : RecordDao<AlbumEntity> {
    @Query("SELECT * FROM album WHERE id = :id")
    override suspend fun find(id: String): AlbumEntity?

    @Query("SELECT * FROM album WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<AlbumEntity>

    /** Every album that is not deleted, in no order. */
    @Query(
        "SELECT album.id, album.name, (SELECT COUNT(DISTINCT photo.id) " + SHOWN_IN_ALBUM + ") AS photos, " +
            "newest.id AS newest_id, newest.mimeType AS newest_mimeType, newest.size AS newest_size, newest.takenAt AS newest_takenAt " +
            "FROM album LEFT JOIN photo AS newest ON newest.id = (SELECT photo.id " + SHOWN_IN_ALBUM + LATEST_FIRST + "LIMIT 1) " +
            "WHERE album.deletedAt IS NULL",
    )
    suspend fun squares(): List<AlbumSquare>

    /** The name of every album that is not deleted, in no order. */
    @Query("SELECT id, name FROM album WHERE deletedAt IS NULL")
    suspend fun names(): List<NameOfAlbum>

    /** The albums that the photo [photoId] is in, in no order, each once. */
    @Query("SELECT id, name FROM album WHERE deletedAt IS NULL AND id IN (SELECT albumId FROM album_photo WHERE deletedAt IS NULL AND photoId = :photoId)")
    suspend fun namesOf(photoId: String): List<NameOfAlbum>

    /** The name of the album [id], or null if it is deleted or not stored. */
    @Query("SELECT name FROM album WHERE deletedAt IS NULL AND id = :id")
    suspend fun nameOf(id: String): String?
}
