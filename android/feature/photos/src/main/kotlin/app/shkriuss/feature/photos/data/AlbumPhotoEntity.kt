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
 * One entry of an album: this photo is in this album (table `album_photo` in
 * docs/apps/photos/spec.md). It is made or deleted, never edited. After a
 * restore the album or the photo may not be here, or two entries may say the
 * same ("Which photos an album shows"). A deleted entry is always wiped
 * (ADR 0042).
 */
@Entity(
    tableName = AlbumPhotoEntity.TABLE,
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true), Index("albumId"), Index("photoId")],
)
data class AlbumPhotoEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    /** The `id` of the album. */
    val albumId: String,
    /** The `id` of the photo. */
    val photoId: String,
) : Record<AlbumPhotoEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long): AlbumPhotoEntity =
        copy(record = record, changeNumber = changeNumber)

    /** The table's name, which is also the type name in a backup. */
    companion object {
        /** The table name. */
        const val TABLE: String = "album_photo"
    }
}

/** An entry of an album that is not deleted. */
data class EntryOfAlbum(
    /** The `id` of the entry. */
    val id: String,
    /** The `id` of the photo that it names. */
    val photoId: String,
)

/** Reads of the entries. Only `RecordWriter` writes them (docs/architecture/data.md). */
@Dao
interface AlbumPhotoDao : RecordDao<AlbumPhotoEntity> {
    @Query("SELECT * FROM album_photo WHERE id = :id")
    override suspend fun find(id: String): AlbumPhotoEntity?

    @Query("SELECT * FROM album_photo WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<AlbumPhotoEntity>

    /** Every entry of the album [albumId], also one whose photo is not here, and each of several for the same photo. */
    @Query("SELECT id, photoId FROM album_photo WHERE deletedAt IS NULL AND albumId = :albumId")
    suspend fun of(albumId: String): List<EntryOfAlbum>

    /** The `id` of every entry of the photo [photoId], in every album. */
    @Query("SELECT id FROM album_photo WHERE deletedAt IS NULL AND photoId = :photoId")
    suspend fun idsOfPhoto(photoId: String): List<String>
}
