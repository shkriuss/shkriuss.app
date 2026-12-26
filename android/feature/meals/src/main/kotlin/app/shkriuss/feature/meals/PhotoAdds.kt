package app.shkriuss.feature.meals

import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.FileCrypto
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why a photo was not added, or the camera did not start: the words of the snackbar (docs/apps/meals/spec.md, "Photos" and "A write fails"). */
sealed interface PhotoProblem {
    /** "A meal holds at most 4 photos. 2 photos were not added." */
    data class MealFull(val notAdded: Int) : PhotoProblem

    /** "Meals keeps 2 GB of photos. Delete some to add more." */
    data object AllFull : PhotoProblem

    /** "This photo is too large." */
    data object TooLarge : PhotoProblem

    /** "Meals cannot read this photo.": Android cannot decode it. */
    data object CannotDecode : PhotoProblem

    /** "Could not read the photo. Pick it again." */
    data object CouldNotRead : PhotoProblem

    /** "Could not add the photo. The phone may be full." */
    data object CouldNotAdd : PhotoProblem

    /** "Could not start the camera. The phone may be full.": the capture file could not be made. */
    data object CameraNotStarted : PhotoProblem

    /** "No camera app can take a photo. Choose a photo instead." */
    data object NoCameraApp : PhotoProblem

    /** "The camera gave no photo. Take it again.": the camera said that it took a photo, but its file is empty. */
    data object CameraGaveNoPhoto : PhotoProblem

    /** "Meals cannot open its photos now. Open Recovery key in Settings.": no new file key can be sealed now. */
    data object KeysNotUsable : PhotoProblem
}

/** How the making of one photo ended ([PhotoAdds.make]). */
sealed interface PhotoAdded {
    /** It is a new photo of the form: its stream is stored, and Save writes its record. */
    class Kept(val photo: NewPhoto) : PhotoAdded

    /** It is not added, for [problem]. Nothing of it is kept. */
    class Refused(val problem: PhotoProblem) : PhotoAdded
}

/**
 * Makes the stored photo from a taken or picked one
 * (docs/apps/meals/spec.md, "Making the stored photo"). The form makes
 * one at a time and calls [make] for each.
 *
 * A photo starts only while [canStart] says that Meals is on the screen
 * and the gate of the app lock is open, because no new file key is made
 * otherwise. It reads the image and makes the JPEG in memory, then, holding
 * [fileKeys] so that the move of the file keys never finishes while a key
 * is wrapped before its record exists, it reserves the photo's `id`,
 * makes and wraps its key, encrypts the JPEG into `<id>.part`, flushes
 * it and renames it. The `id` stays reserved, and the key is held by the
 * repository, until the form's Save writes the record or the form drops
 * the photo. If the gate closes before the key is made, the photo waits
 * for it and is made again. Once the key is made, the stream is finished
 * also if Meals locks or the caller is cancelled.
 */
class PhotoAdds(
    private val repository: MealsRepository,
    private val files: FileCrypto,
    private val canStart: Flow<Boolean>,
    private val fileKeys: Mutex,
    private val work: CoroutineContext,
    /** Makes the JPEG. Tests pass one that gives a set result. */
    private val maker: (PhotoSource) -> Made = PhotoMaker::make,
) {
    /**
     * Makes [source] into a new photo. [usedBytes] gives the bytes of the
     * shown photos, less those removed in the form, with its new photos:
     * at 2 GB, or past it with this photo, it is refused. The count of a
     * meal's photos is the caller's to check before.
     */
    suspend fun make(source: PhotoSource, usedBytes: suspend () -> Long): PhotoAdded = withContext(work) {
        var added: PhotoAdded? = null
        while (added == null) added = tryOnce(source, usedBytes)
        added
    }

    /** One try of [make]: null if Meals locked just before the key, and the photo is to be made again once the gate opens. */
    private suspend fun tryOnce(source: PhotoSource, usedBytes: suspend () -> Long): PhotoAdded? {
        canStart.first { it }
        if (usedBytes() >= MealLimits.MOST_ALL_PHOTO_BYTES) return PhotoAdded.Refused(PhotoProblem.AllFull)
        val jpeg = when (val made = maker(source)) {
            is Made.Photo -> made.jpeg
            Made.Nothing -> return PhotoAdded.Refused(PhotoProblem.CameraGaveNoPhoto)
            Made.TooLarge -> return PhotoAdded.Refused(PhotoProblem.TooLarge)
            Made.CannotDecode -> return PhotoAdded.Refused(PhotoProblem.CannotDecode)
            Made.ReadFailed -> return PhotoAdded.Refused(PhotoProblem.CouldNotRead)
        }
        if (usedBytes() + jpeg.size > MealLimits.MOST_ALL_PHOTO_BYTES) return PhotoAdded.Refused(PhotoProblem.AllFull)
        // Reading the image takes time, so the gate is looked at again just before the key.
        return fileKeys.withLock { if (canStart.first()) store(jpeg) else null }
    }

    /**
     * Reserves an `id`, makes and wraps a key, and stores [jpeg] under it,
     * holding [fileKeys]. Null if Meals locked just before the key: the
     * photo waits for the gate.
     */
    private suspend fun store(jpeg: ByteArray): PhotoAdded? {
        val id = repository.reservePhotoId()
        var kept = false
        try {
            val key = files.newFileKey()
            val wrapped = try {
                files.wrap(id, key)
            } catch (keys: BlobException) {
                // A lock takes the keys away and then closes the gate: a lock that came after the last look at it.
                val locked = keys.answer == BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW && !canStart.first()
                return if (locked) null else PhotoAdded.Refused(PhotoProblem.KeysNotUsable)
            } catch (_: IOException) {
                // The first file key of an app with no recovery key is stored here: the phone may be full.
                return PhotoAdded.Refused(PhotoProblem.CouldNotAdd)
            }
            // Once the key is made, the stream is finished, also if Meals locks or the form goes meanwhile.
            return withContext(NonCancellable) {
                val part = try {
                    repository.store.startPart(id)
                } catch (_: IOException) {
                    return@withContext PhotoAdded.Refused(PhotoProblem.CouldNotAdd)
                }
                try {
                    key.encryptingStream(id, part.output).use { it.write(jpeg) }
                    part.finish()
                } catch (cancelled: CancellationException) {
                    part.abandon()
                    throw cancelled
                } catch (_: IOException) {
                    part.abandon()
                    repository.store.remove(id)
                    return@withContext PhotoAdded.Refused(PhotoProblem.CouldNotAdd)
                }
                kept = true
                PhotoAdded.Kept(repository.keepNewPhoto(id, jpeg.size.toLong(), wrapped))
            }
        } finally {
            if (!kept) repository.releasePhotoId(id)
        }
    }
}
