package app.shkriuss.core.photos

import app.shkriuss.core.crypto.FileCrypto
import app.shkriuss.core.photos.files.FileRecords
import app.shkriuss.core.photos.files.FileWritten
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.NewFileWriter
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Why a photo was not added, or the camera did not start
 * (docs/apps/meals/spec.md, "Photos" and "A write fails"). The app shows
 * it in a snackbar, in its own words. [PhotoAdds] and the form that adds
 * the photos give it.
 */
sealed interface PhotoProblem {
    /** What the photos belong to holds as many as it may. This photo and those after it, [notAdded] in all, were not added. */
    data class NoPlaceLeft(val notAdded: Int) : PhotoProblem

    /** The app keeps as many bytes of photos as it may. */
    data object AllFull : PhotoProblem

    /** The photo is too large ([Made.TooLarge]). */
    data object TooLarge : PhotoProblem

    /** Android cannot decode the photo. */
    data object CannotDecode : PhotoProblem

    /** The photo could not be read now. Picked again, it may be. */
    data object CouldNotRead : PhotoProblem

    /** The photo could not be stored: the phone may be full. */
    data object CouldNotAdd : PhotoProblem

    /** The camera was not started, because its file could not be made: the phone may be full. */
    data object CameraNotStarted : PhotoProblem

    /** No camera app can take a photo. */
    data object NoCameraApp : PhotoProblem

    /** The camera said that it took a photo, but its file is empty. */
    data object CameraGaveNoPhoto : PhotoProblem

    /** No new file key can be sealed now, until the recovery key is entered. */
    data object KeysNotUsable : PhotoProblem
}

/** How the making of one photo ended ([PhotoAdds.make]). */
sealed interface PhotoAdded {
    /** It is a new photo of the form: its stream is stored, and Save writes its record. */
    class Kept(val photo: NewFile) : PhotoAdded

    /** It is not added, for [problem]. Nothing of it is kept. */
    class Refused(val problem: PhotoProblem) : PhotoAdded
}

/**
 * Makes the stored photo from a taken or picked one
 * (docs/apps/meals/spec.md, "Making the stored photo"). The form makes
 * one at a time and calls [make] for each.
 *
 * A photo starts only while [canStart] says that the app is on the screen
 * and the gate of the app lock is open, because no new file key is made
 * otherwise. It reads the image and makes the JPEG in memory, then
 * [NewFileWriter] stores it under a key of its own, holding [fileKeys]. If
 * the gate closes before the key is made, the photo waits for it and is
 * made again.
 */
class PhotoAdds(
    records: FileRecords,
    files: FileCrypto,
    private val canStart: Flow<Boolean>,
    fileKeys: Mutex,
    private val work: CoroutineContext,
    /** The most bytes of photos that the app keeps. No photo is added at it, or past it. */
    private val mostBytes: Long,
    /** Makes the JPEG. Tests pass one that gives a set result. */
    private val maker: (PhotoSource) -> Made = PhotoMaker::make,
) {
    private val writer = NewFileWriter(records, files, canStart, fileKeys)

    /**
     * Makes [source] into a new photo. [usedBytes] gives the bytes of the
     * shown photos, less those removed in the form, with its new photos:
     * at [mostBytes], or past it with this photo, it is refused. How many
     * photos the form may still take is the caller's to check before.
     */
    suspend fun make(source: PhotoSource, usedBytes: suspend () -> Long): PhotoAdded = withContext(work) {
        var added: PhotoAdded? = null
        while (added == null) added = tryOnce(source, usedBytes)
        added
    }

    /** One try of [make]: null if the app locked just before the key, and the photo is to be made again once the gate opens. */
    private suspend fun tryOnce(source: PhotoSource, usedBytes: suspend () -> Long): PhotoAdded? {
        canStart.first { it }
        if (usedBytes() >= mostBytes) return PhotoAdded.Refused(PhotoProblem.AllFull)
        val jpeg = when (val made = maker(source)) {
            is Made.Photo -> made.jpeg
            Made.Nothing -> return PhotoAdded.Refused(PhotoProblem.CameraGaveNoPhoto)
            Made.TooLarge -> return PhotoAdded.Refused(PhotoProblem.TooLarge)
            Made.CannotDecode -> return PhotoAdded.Refused(PhotoProblem.CannotDecode)
            Made.ReadFailed -> return PhotoAdded.Refused(PhotoProblem.CouldNotRead)
        }
        if (usedBytes() + jpeg.size > mostBytes) return PhotoAdded.Refused(PhotoProblem.AllFull)
        // Reading the image takes time, so the writer looks at the gate again just before the key.
        return when (val written = writer.write { it.write(jpeg) }) {
            is FileWritten.Kept -> PhotoAdded.Kept(written.file)
            FileWritten.Locked -> null
            FileWritten.KeysNotUsable -> PhotoAdded.Refused(PhotoProblem.KeysNotUsable)
            FileWritten.NotStored -> PhotoAdded.Refused(PhotoProblem.CouldNotAdd)
        }
    }
}
