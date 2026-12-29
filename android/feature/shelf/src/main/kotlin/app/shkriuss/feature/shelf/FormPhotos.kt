package app.shkriuss.feature.shelf

import android.net.Uri
import app.shkriuss.core.photos.CaptureFile
import app.shkriuss.core.photos.CapturedPhoto
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.files.NewFile
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/** A system screen of Android that gives photos. */
internal enum class Chooser {
    /** The camera app, after **Take a photo**. */
    CAMERA,

    /** The photo picker, after **Choose photos**. */
    PICKER,
}

/** A photo that is being made for the form [opening]. */
internal class Making(val source: PhotoSource, val opening: Long)

/** The photos of the item form, all in one value: each step of [FormPhotos] sees and changes it as a whole. */
internal data class PhotosOfForm(
    /** Which form this is for ([ItemForm.opening]), or null while none is open. */
    val opening: Long? = null,
    /** The item of the form, or null for a new one. */
    val itemId: String? = null,
    /** The photos that are stored now, in photo order, or null until they are read. */
    val stored: List<Photo>? = null,
    /** The stored photos that the user removed in the form. */
    val removed: Set<String> = emptySet(),
    /** The new photos, in the order they were made. */
    val new: List<NewFile> = emptyList(),
    /** True after a stop of the app took new photos with it, until one is added again. */
    val areLost: Boolean = false,
    /** True while Save writes: nothing changes then. */
    val isSaving: Boolean = false,
    /** The camera or the picker, while it is open for this form. */
    val chooser: Chooser? = null,
    /** The capture file of this form, while its camera has it or it holds a photo that is not made yet. */
    val capture: CaptureFile? = null,
    /** The photos that wait to be made, in the picked order. */
    val waiting: List<PhotoSource> = emptyList(),
    /** The photo that is being made now. It can be of a form that closed. */
    val making: Making? = null,
    /** How many removals of what a form or the camera left still run. */
    val clearing: Int = 0,
) {
    /** The photos that the form shows: the stored ones, then the new ones. While a Save ends, a photo can be both already, and shows once. */
    val shown: List<Photo>
        get() = (stored.orEmpty().filter { it.id !in removed } + new.map { Photo(it.id, it.size) }).distinctBy { it.id }

    /** How many more photos the item takes. None until the stored ones are read. */
    val freePlaces: Int
        get() = if (stored == null) 0 else (ShelfLimits.MOST_PHOTOS - shown.size).coerceAtLeast(0)

    /** True while a photo of this form is on the way: Save is off. */
    val isAdding: Boolean
        get() = chooser != null || waiting.isNotEmpty() || isMaking

    /** True while a photo of this form is being made or waits for that. */
    val isMaking: Boolean
        get() = waiting.isNotEmpty() || (making != null && making.opening == opening)

    /**
     * True while the camera or the picker may open. None opens before the
     * photo of a closed form is made too, and before every file that is
     * not needed is gone. So this screen has at most one capture file.
     */
    val canAdd: Boolean
        get() = opening != null && !isSaving && !isAdding && making == null && clearing == 0 && freePlaces > 0

    /** True if the user removed a photo or has a new one. */
    val isChanged: Boolean
        get() = removed.isNotEmpty() || new.isNotEmpty()

    /** This with no form open. What still runs goes on. */
    fun closed(): PhotosOfForm = PhotosOfForm(making = making, clearing = clearing)
}

/**
 * The photos of the item form until its Save writes them
 * (docs/apps/shelf/spec.md, "Photos" and "The item form", points 5 to 9).
 * It opens the camera and the picker one at a time, and makes the photos
 * that they give one after the other through [adds].
 *
 * A **new photo** has its stream on the phone and no record yet. If the
 * form closes without a Save, or the user removes the photo, its stream
 * goes at once. So does one that is made after its form closed.
 *
 * All of this runs in [writes], which lives as long as the app, so that
 * the end of a screen never cuts it off. [afterClose] runs once the new
 * photos of a form are gone: the move of the file keys goes on.
 *
 * The other apps with photos have a queue like this one. Which of it can
 * be shared is for ADR 0054.
 */
internal class FormPhotos(
    private val repository: ShelfRepository,
    private val adds: PhotoAdds,
    private val camera: PhotoCamera,
    private val snackbars: ShelfSnackbars,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
    private val afterClose: suspend () -> Unit,
) {
    private val all = MutableStateFlow(PhotosOfForm())

    /** The photos now. */
    val state: StateFlow<PhotosOfForm> = all.asStateFlow()

    /** Where the camera that [takePhoto] lets start writes its photo, or null while the form has none. */
    val captureUri: Uri?
        get() = all.value.capture?.uri

    /** The form [opening] opens with [photos]. What an earlier form left to do goes on. */
    fun open(opening: Long, photos: PhotosOfForm) = all.update {
        photos.copy(opening = opening, making = it.making, clearing = it.clearing)
    }

    /** The stored photos of the item of the form [opening] were read again. */
    fun storedAre(opening: Long, photos: List<Photo>) {
        ofForm(opening) { it.copy(stored = photos) }
    }

    /** What Save writes of the photos. From here on nothing changes, until [thaw], [saved] or [close]. Null if a photo is on the way: then Save does nothing. */
    fun freeze(opening: Long): PhotoEdit? {
        val before = ofForm(opening) { if (it.isAdding) it else it.copy(isSaving = true) }
        return if (before.opening != opening || before.isAdding) null else PhotoEdit(before.new, before.removed)
    }

    /** The Save was refused: the form [opening] goes on with its photos. */
    fun thaw(opening: Long) {
        ofForm(opening) { it.copy(isSaving = false) }
    }

    /** The Save of the form [opening] is written, and with it the records of the new photos. */
    fun saved(opening: Long) {
        ofForm(opening) { it.closed() }
    }

    /** The form [opening] closed, and no Save wrote it: its new photos go, and its capture file. */
    fun close(opening: Long) {
        val before = ofForm(opening) { it.closed().copy(clearing = it.clearing + 1) }
        if (before.opening != opening) return
        // First, so that the camera app can write no more.
        before.capture?.end()
        writes.launch(work) {
            clearing {
                before.capture?.remove()
                repository.files.drop(before.new)
            }
            afterClose()
        }
    }

    /** **Remove** on the photo [id]: a stored one goes with the Save, a new one at once. A second press finds nothing. */
    fun remove(id: String) {
        val before = all.getAndUpdate { photos ->
            when {
                photos.opening == null || photos.isSaving -> photos
                photos.new.any { it.id == id } -> photos.copy(new = photos.new.filter { it.id != id })
                photos.stored.orEmpty().any { it.id == id } -> photos.copy(removed = photos.removed + id)
                else -> photos
            }
        }
        if (before.isSaving) return
        val dropped = before.new.filter { it.id == id }
        if (dropped.isNotEmpty()) writes.launch(work) { repository.files.drop(dropped) }
    }

    /** **Take a photo**: makes the empty capture file. True if the camera may start. */
    fun takePhoto(): Boolean {
        if (begin(Chooser.CAMERA) == null) return false
        val capture = try {
            camera.newCapture()
        } catch (_: IOException) {
            all.update { if (it.chooser == Chooser.CAMERA) it.copy(chooser = null) else it }
            tell(PhotoProblem.CameraNotStarted)
            return false
        }
        val before = all.getAndUpdate { if (it.chooser == Chooser.CAMERA) it.copy(capture = capture) else it }
        if (before.chooser == Chooser.CAMERA) return true
        // The form closed in this moment, and knew nothing of the file.
        capture.remove()
        return false
    }

    /** No camera app takes the photo. */
    fun noCameraApp() {
        dropCapture()
        tell(PhotoProblem.NoCameraApp)
    }

    /**
     * The camera returned. What its file holds counts, not its answer
     * [tookPhoto]: Android also says "cancelled" after a camera app that
     * crashed. A camera that this run of Shelf did not start, or whose form
     * closed, adds nothing.
     */
    fun cameraReturned(tookPhoto: Boolean) {
        val capture = all.value.let { if (it.chooser == Chooser.CAMERA) it.capture else null }
        // First, so that the camera app can write no more.
        capture?.end()
        val photo = capture?.let(::CapturedPhoto)
        if (photo == null || (!tookPhoto && photo.isEmpty())) dropCapture() else make(Chooser.CAMERA, listOf(photo))
    }

    /** **Choose photos**: how many the picker may give, or null if it may not open now. */
    fun choosePhotos(): Int? = begin(Chooser.PICKER)

    /** The picker returned [picked], in the picked order, or nothing. Photos for a form that closed meanwhile are not added. */
    fun photosPicked(picked: List<PhotoSource>) = make(Chooser.PICKER, picked)

    /** Marks [chooser] open, unless no photo may be added now. Returns how many places were free, or null. */
    private fun begin(chooser: Chooser): Int? {
        val before = all.getAndUpdate { if (it.canAdd) it.copy(chooser = chooser) else it }
        return before.freePlaces.takeIf { before.canAdd }
    }

    /** [chooser] gave [sources]: they are made one after the other, if it is open for the form that shows. */
    private fun make(chooser: Chooser, sources: List<PhotoSource>) {
        val before = all.getAndUpdate { if (it.chooser == chooser) it.copy(chooser = null, waiting = sources) else it }
        // Nothing opens while photos are made, so no other loop runs.
        if (before.chooser == chooser && sources.isNotEmpty()) writes.launch(work) { makeAll() }
    }

    private suspend fun makeAll() {
        while (true) {
            val now = all.updateAndGet { photos ->
                val next = photos.waiting.firstOrNull()
                photos.copy(waiting = photos.waiting.drop(1), making = if (next == null || photos.opening == null) null else Making(next, photos.opening))
            }.making ?: return
            try {
                makeOne(now)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The database refused a read, or anything else: this photo is not added, and those that wait still are.
                if (isOpen(now)) tell(PhotoProblem.CouldNotAdd)
            } finally {
                if (now.source is CapturedPhoto) done(now.source.capture)
            }
        }
    }

    /** The photo in [capture] is made, or cannot be: the file goes, and the form has none any more. */
    private fun done(capture: CaptureFile) {
        capture.remove()
        all.update { if (it.capture == capture) it.copy(capture = null) else it }
    }

    /** Makes one photo. The counts are looked at now: another photo, or sync, can have taken the place meanwhile. */
    private suspend fun makeOne(now: Making) {
        val photos = all.value
        if (photos.opening != now.opening) return
        // Null: the item was deleted in this moment, and the form closes.
        val stored = if (photos.itemId == null) emptyList() else repository.findItem(photos.itemId)?.photos ?: return
        if (stored.count { it.id !in photos.removed } + photos.new.size >= ShelfLimits.MOST_PHOTOS) {
            if (isOpen(now)) tell(PhotoProblem.NoPlaceLeft(notAdded = 1 + dropWaiting(now)))
            return
        }
        when (val added = adds.make(now.source) { bytes() }) {
            is PhotoAdded.Kept -> keep(added.photo, now)
            is PhotoAdded.Refused -> if (isOpen(now)) {
                if (added.problem == PhotoProblem.AllFull) dropWaiting(now)
                tell(added.problem)
            }
        }
    }

    /** Gives [photo] to its form. If that closed meanwhile, the photo goes. */
    private suspend fun keep(photo: NewFile, now: Making) {
        val before = ofForm(now.opening) { it.copy(new = it.new + photo, areLost = false) }
        if (before.opening == now.opening) return
        repository.files.drop(listOf(photo))
        afterClose()
    }

    /** The bytes that count towards the 2 GB: the shown photos without those removed here, and the new ones. */
    private suspend fun bytes(): Long = all.value.let { photos -> repository.photoBytes(photos.removed) + photos.new.sumOf { it.size } }

    /** Takes the photos that wait off the queue, and returns how many they were. */
    private fun dropWaiting(now: Making): Int =
        ofForm(now.opening) { it.copy(waiting = emptyList()) }.let { before -> if (before.opening == now.opening) before.waiting.size else 0 }

    private fun isOpen(now: Making): Boolean = all.value.opening == now.opening

    /**
     * The camera gave nothing that is used. Until its file is gone, none
     * may start. If this form opened no camera, what an earlier run of
     * Shelf left goes, if it is still there.
     */
    private fun dropCapture() {
        val before = all.getAndUpdate { photos ->
            val left = if (photos.chooser == Chooser.CAMERA) photos.copy(chooser = null, capture = null) else photos
            left.copy(clearing = photos.clearing + 1)
        }
        val capture = if (before.chooser == Chooser.CAMERA) before.capture else null
        capture?.end()
        writes.launch(work) { clearing { if (capture == null) camera.removeLeftCaptures() else capture.remove() } }
    }

    /** Runs [remove], which `clearing` counts already, and counts it off. */
    private suspend fun clearing(remove: suspend () -> Unit) = try {
        remove()
    } finally {
        all.update { it.copy(clearing = it.clearing - 1) }
    }

    private fun tell(problem: PhotoProblem) = snackbars.tell(ShelfMessage.PhotoNotAdded(problem))

    /** Changes the photos of the form [opening], if it is still open. Returns what they were. */
    private fun ofForm(opening: Long, change: (PhotosOfForm) -> PhotosOfForm): PhotosOfForm =
        all.getAndUpdate { if (it.opening == opening) change(it) else it }
}
