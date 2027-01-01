package app.shkriuss.feature.photos

import app.shkriuss.core.photos.files.FileNames
import app.shkriuss.core.photos.files.FileTypes
import app.shkriuss.feature.photos.data.NameOfAlbum
import app.shkriuss.feature.photos.data.PhotoHead
import app.shkriuss.feature.photos.data.PhotoSquare
import app.shkriuss.feature.photos.data.PhotosOfAKind
import app.shkriuss.feature.photos.data.TrashedPhoto

/** What the record of a picked photo says, but for its key and its size ([PhotosRepository.addPhoto]). */
class PickedPhoto(
    /** The album that was open when it was picked, or null. */
    val albumId: String?,
    /** Its name ([FileNames.ofPicked]). */
    val name: String,
    /** Its type ([FileTypes.ofPicked]), of any kind: whether Photos keeps it is asked before a byte is read. */
    val mimeType: String,
    /** Its time. Until the photo itself was read, when the file last changed, or now. */
    val taken: TakenTime,
) {
    /** The same, with the time [at] that the photo holds. */
    fun takenAt(at: Long): PickedPhoto = PickedPhoto(albumId, name, mimeType, TakenTime(at, TakenFrom.PHOTO))
}

/** What an open album shows (docs/apps/photos/spec.md, "Albums", point 3). */
class OpenAlbum(
    /** Its name. */
    val name: String,
    /** Its shown photos, the latest first. */
    val photos: List<PhotoSquare>,
)

/** An open photo with what **Details** says of it without reading it. */
class OpenPhoto(
    /** The photo. It can be in the trash by now: then it shows no more. */
    val photo: PhotoHead,
    /** The albums it is in, in no order. */
    val albums: List<NameOfAlbum>,
)

/** Pictures, videos and their bytes: "2 photos and 1 video, 24 MB". */
data class PhotosCount(
    /** How many pictures. */
    val pictures: Int = 0,
    /** How many videos. */
    val videos: Int = 0,
    /** The bytes of both, before encryption. */
    val bytes: Long = 0,
) {
    /** Both together. */
    val count: Int get() = pictures + videos

    /** Both sums together. */
    operator fun plus(other: PhotosCount): PhotosCount = PhotosCount(pictures + other.pictures, videos + other.videos, bytes + other.bytes)

    /** How they are made. */
    companion object {
        /** One [photo] of the trash. */
        fun of(photo: TrashedPhoto): PhotosCount = of(photo.isVideo, 1, photo.size)

        internal fun of(areVideos: Boolean, count: Int, bytes: Long): PhotosCount =
            if (areVideos) PhotosCount(videos = count, bytes = bytes) else PhotosCount(pictures = count, bytes = bytes)
    }
}

/** The lines of Settings (docs/apps/photos/spec.md, "Settings"). */
data class PhotosTotals(
    /** The shown ones. */
    val shown: PhotosCount = PhotosCount(),
    /** Those in the trash. */
    val trash: PhotosCount = PhotosCount(),
) {
    /** How they are made. */
    companion object {
        internal fun of(totals: List<PhotosOfAKind>): PhotosTotals {
            val (trash, shown) = totals.partition { it.areTrashed }
            return PhotosTotals(shown.sum(), trash.sum())
        }

        private fun List<PhotosOfAKind>.sum() = fold(PhotosCount()) { sum, kind -> sum + PhotosCount.of(kind.areVideos, kind.count, kind.bytes) }
    }
}

/** What **Save** in the dialog of an album's name did (docs/apps/photos/spec.md, "Albums", point 4). */
sealed interface AlbumSaved {
    /** The name is stored, or there was nothing to change. */
    data class Done(
        /** The `id` of the album: **Add to album** puts the chosen photos into a new one. */
        val albumId: String,
    ) : AlbumSaved

    /** "There is already an album with this name." */
    data object Taken : AlbumSaved

    /** "Photos keeps 1,000 albums." */
    data object TooMany : AlbumSaved

    /** The album that was to get the name is not there any more. */
    data object IsGone : AlbumSaved
}

/** What **Add to album** did: "3 added to Trips", or "2 added to Trips, 1 was there already". */
data class AddedToAlbum(
    /** The name of the album. */
    val name: String,
    /** How many photos it got. */
    val added: Int,
    /** How many of the chosen ones it had already. */
    val wereThere: Int,
)
