package app.shkriuss.feature.photos

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.ThumbnailLook
import app.shkriuss.core.photos.files.FileNames
import app.shkriuss.core.photos.files.FileTypes
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.feature.photos.data.AlbumEntity
import app.shkriuss.feature.photos.data.AlbumPhotoEntity
import app.shkriuss.feature.photos.data.PhotoEntity

/** The limits of Photos (docs/apps/photos/spec.md, "Limits, defaults and units"). A restore can bring more photos and albums. */
object PhotosLimits {
    /** The largest photo or video, in bytes: 4 GB. */
    const val MOST_BYTES: Long = 4_000_000_000L

    /** The bytes of the phone that Photos leaves free: 500 MB. */
    const val KEEP_FREE_BYTES: Long = 500_000_000L

    /** The most photos and videos, with those in the trash. */
    const val MOST_PHOTOS: Int = 100_000

    /** The most albums. */
    const val MOST_ALBUMS: Int = 1_000

    /** The most photos and videos of one pick. */
    const val MOST_OF_A_PICK: Int = 1_000

    /** The largest picture whose time is read, and that gets a thumbnail, in bytes. */
    const val MOST_BYTES_OF_A_PICTURE_READ: Long = 100_000_000L

    /** The middle square of a picture or a video, at most 360 by 360 pixels (docs/apps/photos/spec.md, "Thumbnails"). */
    val THUMBNAIL: ThumbnailLook = ThumbnailLook(pixels = 360, isSquare = true, MOST_BYTES_OF_A_PICTURE_READ)
}

/** Why a name of an album is refused ([AlbumNames.problemOf]). */
enum class AlbumNameProblem {
    /** "Enter a name.": nothing is left of it but spaces. */
    EMPTY,

    /** "Use at most 100 characters." */
    TOO_LONG,
}

/** The names of albums (docs/apps/photos/spec.md, "Albums", point 4). */
object AlbumNames {
    /** The most characters of a name, in code points. */
    const val MOST: Int = 100

    /** Why [typed] cannot be stored, or null if it can. */
    fun problemOf(typed: String): AlbumNameProblem? {
        val length = NameText.lengthOf(NameText.toStore(typed))
        return when {
            length == 0 -> AlbumNameProblem.EMPTY
            length > MOST -> AlbumNameProblem.TOO_LONG
            else -> null
        }
    }

    /** True if [name] is one that Photos stores: also of a record that a restore brings. */
    fun allows(name: String): Boolean = NameText.toStore(name) == name && problemOf(name) == null
}

/**
 * The limits of every column of the three tables, and the wiped form of each
 * (docs/apps/photos/spec.md, "Data"). The repository never writes a value
 * outside them, and a restore takes none.
 */
object PhotosRules {
    /** The lengths of a wrapped file key, in bytes. */
    private val WRAPPED_KEY_BYTES = 50..1_024

    /** How every wrapped file key starts: `SHK`, version 1, kind 4 (docs/security/crypto-design.md, "Kind 4"). */
    private val WRAPPED_KEY_START = listOf<Byte>(0x53, 0x48, 0x4B, 0x01, 0x04)

    /** True if Photos keeps a file of the type [mimeType]. */
    fun isPhotoOrVideo(mimeType: String): Boolean = mimeType.startsWith("image/") || mimeType.startsWith("video/")

    /** True if the content of the photo [row] is within the limits. */
    fun isAllowed(row: PhotoEntity): Boolean =
        FileNames.allows(row.name) &&
            FileTypes.allows(row.mimeType) &&
            isPhotoOrVideo(row.mimeType) &&
            row.size in 1..PhotosLimits.MOST_BYTES &&
            ClockTime.allows(row.takenAt) &&
            row.takenFrom in TakenFrom.entries.indices &&
            (row.trashedAt == null || RecordTimes.allows(row.trashedAt)) &&
            row.wrappedKey.size in WRAPPED_KEY_BYTES &&
            row.wrappedKey.take(WRAPPED_KEY_START.size) == WRAPPED_KEY_START

    /** True if the content of the album [row] is within the limits. */
    fun isAllowed(row: AlbumEntity): Boolean = AlbumNames.allows(row.name)

    /** True if the content of the entry [row] is within the limits. It may name an album or a photo that is not here. */
    fun isAllowed(row: AlbumPhotoEntity): Boolean = RecordIds.allows(row.albumId) && RecordIds.allows(row.photoId)

    /** The photo [row] with its content in the wiped form. */
    fun wiped(row: PhotoEntity): PhotoEntity =
        row.copy(name = "", mimeType = "", size = 0, takenAt = 0, takenFrom = 0, trashedAt = null, wrappedKey = ByteArray(0))

    /** The album [row] with its content in the wiped form. */
    fun wiped(row: AlbumEntity): AlbumEntity = row.copy(name = "")

    /** The entry [row] with its content in the wiped form. */
    fun wiped(row: AlbumPhotoEntity): AlbumPhotoEntity = row.copy(albumId = "", photoId = "")

    /**
     * True if a restore may take the photo [row]: it is not deleted and
     * within the limits, or deleted and exactly in the wiped form ("The
     * wiped form"). Its record fields are not checked here.
     */
    fun mayBeTaken(row: PhotoEntity): Boolean = if (row.record.isDeleted) row == wiped(row) else isAllowed(row)

    /** As for a photo. */
    fun mayBeTaken(row: AlbumEntity): Boolean = if (row.record.isDeleted) row == wiped(row) else isAllowed(row)

    /** As for a photo. */
    fun mayBeTaken(row: AlbumPhotoEntity): Boolean = if (row.record.isDeleted) row == wiped(row) else isAllowed(row)
}
