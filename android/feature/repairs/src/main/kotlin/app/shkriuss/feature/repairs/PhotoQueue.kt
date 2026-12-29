package app.shkriuss.feature.repairs

import android.database.SQLException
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
import kotlinx.coroutines.launch

/** What the form does to get a photo. It does one thing at a time. */
internal enum class PhotoStep {
    /** Nothing. */
    NONE,

    /** The camera is open. */
    CAMERA,

    /** The photo picker is open. */
    PICKER,

    /** The photos that one of them gave are being made, one after the other. */
    MAKING,
}

/** The photos of one open form. */
internal data class PhotosInForm(
    /** Which form this is ([EntryForm.opening]). */
    val opening: Long,
    /** The entry of the form, or null for a new one. */
    val entryId: String?,
    /** The stored photos of the entry, in photo order, or null until they are read. */
    val stored: List<Photo>?,
    /** The stored photos that the user removed. They go with the Save. */
    val removed: Set<String> = emptySet(),
    /** The new photos, in the order they were made. They have a stream, and no record yet. */
    val new: List<NewFile> = emptyList(),
    /** True if a stop of Repairs took new photos, until one is added again. */
    val areLost: Boolean = false,
    /** What the form does now. */
    val step: PhotoStep = PhotoStep.NONE,
    /** True while Save writes: nothing changes then. */
    val isFrozen: Boolean = false,
    /** The photo that the photo view shows, or null while it is closed. */
    val viewed: String? = null,
    /** The capture file of this form, while its camera has it or a photo is being made from it. */
    val capture: CaptureFile? = null,
) {
    /** What the form shows: the stored photos, then the new ones. As a Save ends, a photo can be both, and shows once. */
    val shown: List<Photo> by lazy { (stored.orEmpty().filter { it.id !in removed } + new.map { Photo(it.id, it.size) }).distinctBy { it.id } }

    /** How many more photos the entry takes. None while its stored ones are not read. */
    val freePlaces: Int
        get() = if (stored == null) 0 else (RepairsLimits.MOST_PHOTOS - shown.size).coerceAtLeast(0)

    /** True while a photo is on the way. **Save** is off. */
    val isAdding: Boolean
        get() = step != PhotoStep.NONE

    /** True if closing the form loses a photo, or a removal. */
    val isChanged: Boolean
        get() = isAdding || new.isNotEmpty() || removed.isNotEmpty()

    /** This, with the photo view closed if its photo is gone. It does not open again if that photo comes back. */
    fun settled(): PhotosInForm = if (viewed == null || shown.any { it.id == viewed }) this else copy(viewed = null)

    /** This without the photo [id]: a stored one goes with the Save, a new one at once. */
    fun without(id: String): PhotosInForm = when {
        isFrozen || shown.none { it.id == id } -> this
        new.any { it.id == id } -> copy(new = new.filter { it.id != id })
        else -> copy(removed = removed + id)
    }
}

/** What [PhotoQueue] holds: the photos of the open form, and what an earlier one left to do. */
internal data class PhotoQueueState(
    /** The photos of the open form, or null while none is open. */
    val form: PhotosInForm? = null,
    /** The work that is not done: a photo being made, a stream or a capture file that goes. It can be of a form that closed. */
    val jobs: Int = 0,
) {
    /**
     * True while the camera or the picker may open. None opens before every
     * earlier photo and its file are done with, so this screen has at most
     * one capture file.
     */
    val canAdd: Boolean
        get() = form != null && jobs == 0 && !form.isFrozen && !form.isAdding && form.freePlaces > 0
}

/**
 * The photos of the entry form until a Save writes them
 * (docs/apps/repairs/spec.md, "Photos", and docs/apps/meals/spec.md, "The
 * meal form" and "Photos"). It opens the camera and the photo picker one at
 * a time, and makes what they give, one photo after the other.
 *
 * A **new photo** has its stream on the phone and no record. If its form
 * closes without a Save, or the user removes it, the stream goes at once. A
 * photo that is made after its form closed goes too.
 *
 * What it starts runs in [writes], which lives as long as the app, so that
 * no closed screen leaves a stream or a capture file behind. [afterClose]
 * runs once the new photos of a form are gone: the move of the file keys
 * waits for that.
 *
 * It knows of an entry only its photos, so that it can become shared code of
 * the apps with photos one day (ADR 0054).
 */
internal class PhotoQueue(
    private val repository: RepairsRepository,
    private val adds: PhotoAdds,
    private val camera: PhotoCamera,
    private val snackbars: RepairsSnackbars,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
    private val afterClose: suspend () -> Unit,
) {
    private val all = MutableStateFlow(PhotoQueueState())

    /** What it holds now. */
    val state: StateFlow<PhotoQueueState> = all.asStateFlow()

    /** Where the camera that [takePhoto] lets start writes its photo, or null while the form has none. */
    val captureUri: Uri?
        get() = all.value.form?.capture?.uri

    /** A form opens with [photos]. */
    fun open(photos: PhotosInForm) = replaceForm({ true }, photos)

    /** The form [opening] closed without a Save: its new photos go, and its capture file. */
    fun close(opening: Long) = replaceForm({ it.opening == opening }, null)

    /** Puts [next] in the place of the form that [isMeant], or of none, and clears up after that one. */
    private fun replaceForm(isMeant: (PhotosInForm) -> Boolean, next: PhotosInForm?) {
        val before = all.getAndUpdate { now ->
            when {
                now.form == null -> now.copy(form = next)
                isMeant(now.form) -> PhotoQueueState(next, now.jobs + 1)
                else -> now
            }
        }.form
        if (before == null || !isMeant(before)) return
        // First, so that the camera app can write no more.
        before.capture?.end()
        runJob {
            before.capture?.remove()
            repository.files.drop(before.new)
            afterClose()
        }
    }

    /** The stored photos of the form [opening] were read again. */
    fun storedAre(opening: Long, stored: List<Photo>) {
        change(opening) { it.copy(stored = stored).settled() }
    }

    /** What a Save of the form [opening] does to the photos. Nothing changes from here to [thaw], [saved] or [close]. Null while a photo is on the way. */
    fun freeze(opening: Long): PhotoChanges? =
        change(opening) { if (it.isAdding) it else it.copy(isFrozen = true) }?.takeUnless { it.isAdding }?.let { PhotoChanges(it.new, it.removed) }

    /** The Save was refused. The form [opening] goes on with its photos. */
    fun thaw(opening: Long) {
        change(opening) { it.copy(isFrozen = false) }
    }

    /** The Save of the form [opening] is written, and its new photos have records. */
    fun saved(opening: Long) = all.update { if (it.form?.opening == opening) it.copy(form = null) else it }

    /** **Remove** on the photo [id]. A second press finds nothing. */
    fun remove(id: String) {
        val before = all.getAndUpdate { it.copy(form = it.form?.without(id)?.settled()) }.form ?: return
        val dropped = if (before.isFrozen) emptyList() else before.new.filter { it.id == id }
        if (dropped.isNotEmpty()) writes.launch(work) { repository.files.drop(dropped) }
    }

    /** A tap on the photo [id] opens the photo view. Null closes it. */
    fun view(id: String?) = all.update { it.copy(form = it.form?.copy(viewed = id)?.settled()) }

    /** **Take a photo**: makes the empty capture file. True if the camera may start. */
    fun takePhoto(): Boolean {
        val form = begin(PhotoStep.CAMERA) ?: return false
        val capture = try {
            camera.newCapture()
        } catch (_: IOException) {
            change(form.opening) { it.copy(step = PhotoStep.NONE) }
            tell(PhotoProblem.CameraNotStarted)
            return false
        }
        if (change(form.opening) { it.copy(capture = capture) } != null) return true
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
     * The camera returned. The capture file decides, not the answer
     * [tookPhoto]: Android says "cancelled" for a camera app that crashed
     * too. Only a camera that this form opened adds a photo.
     */
    fun cameraReturned(tookPhoto: Boolean) {
        val form = all.value.form
        // The photo that the camera gave is being made already.
        if (form?.step == PhotoStep.MAKING) return
        // First of all, so that the camera app can write no more.
        form?.capture?.end()
        val photo = form?.capture?.let(::CapturedPhoto)
        if (photo != null && (tookPhoto || !photo.isEmpty())) make(PhotoStep.CAMERA, listOf(photo)) else dropCapture()
    }

    /** **Choose photos**: how many the picker may give, or null if it may not open now. */
    fun choosePhotos(): Int? = begin(PhotoStep.PICKER)?.freePlaces

    /** The picker gave [picked], in the picked order, or nothing. Only a picker that this form opened adds photos. */
    fun photosPicked(picked: List<PhotoSource>) = make(PhotoStep.PICKER, picked)

    /** Marks the camera or the picker, [step], open. The form as it was, or null if it may not open now. */
    private fun begin(step: PhotoStep): PhotosInForm? {
        val before = all.getAndUpdate { if (it.canAdd) it.copy(form = it.form?.copy(step = step)) else it }
        return before.form.takeIf { before.canAdd }
    }

    /**
     * The camera gave nothing that counts. No camera starts before its file
     * is gone. If this form opened no camera, what an earlier run of Repairs
     * left goes, if it is still there.
     */
    private fun dropCapture() {
        val capture = all.getAndUpdate { now ->
            val form = now.form?.let { if (it.step == PhotoStep.CAMERA) it.copy(step = PhotoStep.NONE, capture = null) else it }
            PhotoQueueState(form, now.jobs + 1)
        }.form?.capture
        capture?.end()
        runJob { if (capture == null) camera.removeLeftCaptures() else capture.remove() }
    }

    /** Makes photos of [sources], which the camera or the picker, [from], gave the form that opened it. */
    private fun make(from: PhotoStep, sources: List<PhotoSource>) {
        val before = all.getAndUpdate { now ->
            when {
                now.form?.step != from -> now
                sources.isEmpty() -> now.copy(form = now.form.copy(step = PhotoStep.NONE))
                else -> PhotoQueueState(now.form.copy(step = PhotoStep.MAKING), now.jobs + 1)
            }
        }.form
        if (before?.step == from && sources.isNotEmpty()) runJob { makeAll(before.opening, sources) }
    }

    private suspend fun makeAll(opening: Long, sources: List<PhotoSource>) {
        try {
            sources.forEachIndexed { index, source ->
                if (!makeOne(opening, source, left = sources.size - index)) return
            }
        } finally {
            sources.filterIsInstance<CapturedPhoto>().forEach { it.capture.remove() }
            change(opening) { it.copy(step = PhotoStep.NONE, capture = null) }
        }
    }

    /**
     * Makes one photo, the first of [left] that are left. False if no other
     * can follow it. The places are counted now, from what is stored:
     * another photo, or sync, can have taken one since the picker opened.
     */
    private suspend fun makeOne(opening: Long, source: PhotoSource, left: Int): Boolean {
        val added = try {
            val stored = storedPhotos(opening) ?: return false
            val form = formOf(opening) ?: return false
            val count = stored.count { it.id !in form.removed } + form.new.size
            if (count >= RepairsLimits.MOST_PHOTOS) {
                PhotoAdded.Refused(PhotoProblem.NoPlaceLeft(notAdded = left))
            } else {
                adds.make(source) { usedBytes(opening) }
            }
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (_: Exception) {
            // The database refused a read, or Android's image code failed at this picture. The next ones can still be added.
            PhotoAdded.Refused(PhotoProblem.CouldNotAdd)
        }
        return when (added) {
            is PhotoAdded.Kept -> keep(opening, added.photo)
            is PhotoAdded.Refused -> {
                if (formOf(opening) != null) tell(added.problem)
                added.problem !is PhotoProblem.NoPlaceLeft && added.problem != PhotoProblem.AllFull
            }
        }
    }

    /** The stored photos of the entry of the form [opening] now, or null if the form closed or its entry is deleted. */
    private suspend fun storedPhotos(opening: Long): List<Photo>? {
        val form = formOf(opening) ?: return null
        return if (form.entryId == null) emptyList() else repository.findEntry(form.entryId)?.photos
    }

    /** Gives [photo] to the form [opening]. False if it closed meanwhile: then the photo goes. */
    private suspend fun keep(opening: Long, photo: NewFile): Boolean {
        if (change(opening) { it.copy(new = it.new + photo, areLost = false) } != null) return true
        repository.files.drop(listOf(photo))
        afterClose()
        return false
    }

    /** The bytes that count towards the 2 GB: every shown photo but those removed in the form, and its new ones. A form that closed gets no photo. */
    private suspend fun usedBytes(opening: Long): Long {
        val form = formOf(opening) ?: return RepairsLimits.MOST_PHOTO_BYTES
        return repository.photoBytes(form.removed) + form.new.sumOf { it.size }
    }

    private fun formOf(opening: Long): PhotosInForm? = all.value.form?.takeIf { it.opening == opening }

    /** Changes the photos of the form [opening]. What they were, or null if that form is not open. */
    private fun change(opening: Long, change: (PhotosInForm) -> PhotosInForm): PhotosInForm? =
        all.getAndUpdate { now -> if (now.form?.opening == opening) now.copy(form = change(now.form)) else now }.form?.takeIf { it.opening == opening }

    /** Runs [job], which [PhotoQueueState.jobs] counts already, and counts it off at its end. */
    private fun runJob(job: suspend () -> Unit) {
        writes.launch(work) {
            try {
                job()
            } finally {
                all.update { it.copy(jobs = it.jobs - 1) }
            }
        }
    }

    private fun tell(problem: PhotoProblem) = snackbars.tell(RepairsMessage.PhotoNotAdded(problem))
}
