package app.shkriuss.core.photos

import android.net.Uri
import app.shkriuss.core.photos.files.FileSize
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

/**
 * What an app answers about its photos, and does with new ones, for the
 * photos of its form ([PhotoQueue], [PhotosOnScreen]). An owner is what the
 * photos belong to, such as a meal. Each read throws the
 * `android.database.SQLException` of a database that refuses it. Nothing
 * here has a default: a count that is wrong adds a photo that no other
 * phone takes, or refuses one that fits.
 */
interface FormPhotoRecords {
    /** The most photos that one owner has. */
    val mostPhotos: Int

    /** The photos of the owner [ownerId] that are not deleted, as they are stored now, or null if the owner is deleted: then none is added. */
    suspend fun photosOf(ownerId: String): List<FileSize>?

    /** The bytes of every photo of the app that is not deleted, without those [removed] in the form of the owner [ownerId], or of a new one with null. */
    suspend fun bytesWithout(ownerId: String?, removed: Set<String>): Long

    /** Drops [dropped], new photos that no Save will write: their streams go. */
    suspend fun dropNew(dropped: List<NewFile>)
}

/**
 * The photos of an app's form until its Save writes them
 * (docs/apps/meals/spec.md, "The meal form", "Photos" and "A press twice or
 * late"). It opens the camera and the photo picker, one at a time, and
 * makes what they give into new photos, one after the other. The app's
 * ViewModel of the form has the other fields and the Save, and tells it
 * when a form opens, is saved, and closes.
 *
 * A **new photo** has its stream on the phone, and no record yet. It
 * belongs to its form until the Save of that form is written. When the user
 * removes it, or its form closes without a Save, its stream goes at once.
 * So does a photo that is made after its form closed. Until it is made, no
 * other photo is added, also not in the next form.
 *
 * A second window of the app has its own queue, and can have a camera open
 * at the same time. Each camera has a file of its own ([PhotoCamera]), and
 * a queue removes only the files of its own forms.
 *
 * What it starts runs in [lasting], which must live as long as the app, so
 * that the end of a screen never leaves a stream or a capture file behind.
 * [afterClose] runs once the new photos of a form that closed are gone: the
 * move of the file keys waits for that.
 *
 * Every step sees and changes the whole [state] at once, so two presses,
 * or a press and the end of a photo, never both pass.
 */
class PhotoQueue(
    private val records: FormPhotoRecords,
    private val adds: PhotoAdds,
    private val camera: PhotoCamera,
    /** Says in the app's words why a photo was not added. */
    private val notAdded: (PhotoProblem) -> Unit,
    private val lasting: CoroutineScope,
    private val work: CoroutineContext,
    private val afterClose: suspend () -> Unit,
) {
    private val all = MutableStateFlow(PhotoQueueState(records.mostPhotos))

    /** The photos of the open form, and the work that is not done. */
    val state: StateFlow<PhotoQueueState> = all.asStateFlow()

    /** The address of the capture file of the open form, or null while it has none. The camera that [takePhoto] lets start writes into it. */
    val captureUri: Uri?
        get() = all.value.form?.capture?.uri

    /**
     * A form opens with [photos], and with its photo view closed. An app
     * opens one form at a time. If another one is open all the same, that
     * one closes as with [close], unless its Save is writing: then its
     * photos are left to that Save.
     *
     * A form whose Save was refused after [letGo] opens again with what
     * [freeze] gave, under a new number: its new photos are its own again.
     */
    fun open(photos: PhotosInForm) {
        val next = photos.copy(isFrozen = false, viewed = null)
        val before = all.getAndUpdate { now ->
            val closes = now.form != null && !now.form.isFrozen
            now.copy(form = next, jobs = now.jobs + if (closes) 1 else 0)
        }.form
        if (before != null && !before.isFrozen) clearUp(before)
    }

    /**
     * The form [opening] closed, and no Save writes it, or its Save found
     * the owner deleted. Its new photos go, and so does its capture file,
     * also while a photo is being made from it. That photo goes when it is
     * made.
     */
    fun close(opening: Int) {
        val before = all.getAndUpdate { now -> if (now.form?.opening == opening) now.copy(form = null, jobs = now.jobs + 1) else now }.form
        if (before?.opening == opening) clearUp(before)
    }

    /** Removes what [closed] held. The work is counted already. */
    private fun clearUp(closed: PhotosInForm) {
        // First, so that the camera app can write no more.
        closed.capture?.end()
        lasting.launch(work) {
            countedJob {
                closed.capture?.remove()
                records.dropNew(closed.new)
            }
            afterClose()
        }
    }

    /** The stored photos of the owner of the form [opening] were read again. Null if they cannot be read now. */
    fun storedAre(opening: Int, stored: List<FileSize>?) {
        change(opening) { it.copy(stored = stored).settled() }
    }

    /**
     * The Save of the form [opening] starts: what it writes, its new photos
     * and those removed. Nothing of them changes until the app says how the
     * Save ended ([letGo], [thaw] or [close]). Null while a photo is on the
     * way, or another Save writes: then nothing may be saved.
     */
    fun freeze(opening: Int): PhotosInForm? {
        val before = change(opening) { if (it.isAdding) it else it.copy(isFrozen = true) }
        return before?.takeUnless { it.isAdding || it.isFrozen }?.copy(isFrozen = true)
    }

    /** The Save of the form [opening] was refused, and the form goes on with its photos. */
    fun thaw(opening: Int) {
        change(opening) { it.copy(isFrozen = false) }
    }

    /**
     * The form [opening] ends, and its photos stay: its Save is written, and
     * the new photos have records; or the form left the screen while its
     * Save writes, and the app decides what becomes of them.
     */
    fun letGo(opening: Int) = all.update { if (it.form?.opening == opening) it.copy(form = null) else it }

    /** **Remove** on the photo [id]: a stored one goes when Save writes, a new one at once. Once only: a second press finds nothing. */
    fun remove(id: String) {
        val before = all.getAndUpdate { it.copy(form = it.form?.without(id)?.settled()) }.form ?: return
        // Only what this press took out of the form: a photo that the form still holds keeps its stream.
        val dropped = before.new - before.without(id).new.toSet()
        if (dropped.isNotEmpty()) lasting.launch(work) { records.dropNew(dropped) }
    }

    /** A tap on the photo [id]: the photo view shows it. Null: Back in the photo view. */
    fun view(id: String?) = all.update { it.copy(form = it.form?.copy(viewed = id)?.settled()) }

    /**
     * **Take a photo**: makes the empty capture file, and returns true if
     * the camera may start. False if no photo may be added now
     * ([PhotoQueueState.canAdd]): a second press finds the camera open. A
     * capture file that cannot be made says so.
     */
    fun takePhoto(): Boolean {
        val form = begin(PhotoStep.CAMERA)?.form ?: return false
        val capture = try {
            camera.newCapture()
        } catch (_: IOException) {
            change(form.opening) { it.copy(step = PhotoStep.NONE) }
            notAdded(PhotoProblem.CameraNotStarted)
            return false
        }
        if (change(form.opening) { it.copy(capture = capture) } != null) return true
        // The form closed in this moment, and knew nothing of the file.
        capture.remove()
        return false
    }

    /** The camera could not start: no camera app takes the photo. The capture file goes. */
    fun noCameraApp() {
        dropCapture()
        notAdded(PhotoProblem.NoCameraApp)
    }

    /**
     * The camera returned. The capture file decides, not the answer
     * [tookPhoto]: Android says "cancelled" for a camera app that crashed
     * too, so what the file holds is added whatever the answer. An empty
     * file goes, and only if the camera said that it took a photo, the app
     * says that it gave none. When this run of the app did not start the
     * camera, or when the form that started it closed, nothing is added,
     * and a capture file that is left goes.
     */
    fun cameraReturned(tookPhoto: Boolean) {
        val form = all.value.form
        // The photo that the camera gave is being made already: its file goes after that.
        if (form?.step == PhotoStep.MAKING_TAKEN) return
        val capture = form?.capture
        // The provider opens the capture file no more, also for a camera app that writes after it returned.
        capture?.end()
        val photo = capture?.let(::CapturedPhoto)
        if (photo == null || (!tookPhoto && photo.isEmpty())) dropCapture() else make(PhotoStep.CAMERA, PhotoStep.MAKING_TAKEN, listOf(photo))
    }

    /**
     * The camera gave no photo that is used: its capture file goes. Until
     * it is gone no photo is added, so that a form has at most one. If the
     * form has none, an earlier run of the app, or a form that closed,
     * started the camera: what that left goes, if it is still there.
     */
    private fun dropCapture() {
        val capture = all.getAndUpdate { now ->
            val form = now.form?.let { if (it.step == PhotoStep.CAMERA) it.copy(step = PhotoStep.NONE, capture = null) else it }
            now.copy(form = form, jobs = now.jobs + 1)
        }.form?.capture
        // First, so that the camera app can write no more.
        capture?.end()
        lasting.launch(work) { countedJob { if (capture == null) camera.removeLeftCaptures() else capture.remove() } }
    }

    /**
     * **Choose photos**: the number of photos the picker may give, at most
     * the free places, or null when no picker may open now
     * ([PhotoQueueState.canAdd]). A second press finds the picker open.
     */
    fun choosePhotos(): Int? = begin(PhotoStep.PICKER)?.freePlaces

    /**
     * The picker returned [picked], in the picked order, or nothing. They
     * are made one at a time, each counted when it starts. Photos for a
     * form that closed since the picker opened are not added.
     */
    fun photosPicked(picked: List<PhotoSource>) {
        if (picked.isEmpty()) {
            all.update { now -> if (now.form?.step == PhotoStep.PICKER) now.copy(form = now.form.copy(step = PhotoStep.NONE)) else now }
        } else {
            make(PhotoStep.PICKER, PhotoStep.MAKING_CHOSEN, picked)
        }
    }

    /**
     * Marks the camera or the picker, [step], open for the form that is
     * open, in one step with the look at whether a photo may be added now,
     * so that two presses never both pass. What was before, or null if none
     * may open.
     */
    private fun begin(step: PhotoStep): PhotoQueueState? =
        all.getAndUpdate { now -> if (now.canAdd) now.copy(form = now.form?.copy(step = step)) else now }.takeIf { it.canAdd }

    /** Makes [sources], which [from] gave the open form. If that form did not open it, nothing is made. */
    private fun make(from: PhotoStep, making: PhotoStep, sources: List<PhotoSource>) {
        val form = all.getAndUpdate { now ->
            if (now.form?.step == from) now.copy(form = now.form.copy(step = making), jobs = now.jobs + 1) else now
        }.form
        if (form?.step != from) return
        lasting.launch(work) {
            try {
                makeAll(form.opening, sources)
            } finally {
                all.update { now ->
                    val open = now.form?.let { if (it.opening == form.opening) it.copy(step = PhotoStep.NONE, capture = null) else it }
                    now.copy(form = open, jobs = now.jobs - 1)
                }
            }
        }
    }

    private suspend fun makeAll(opening: Int, sources: List<PhotoSource>) {
        sources.forEachIndexed { index, source ->
            val goesOn = try {
                makeOne(opening, source, left = sources.size - index)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A database that refuses, or anything else: the photo is not added, and those after it still can be.
                refused(opening, PhotoProblem.CouldNotAdd)
            } finally {
                if (source is CapturedPhoto) source.capture.remove()
            }
            if (!goesOn) return
        }
    }

    /**
     * Makes [source], the first of [left] that are left, into a new photo of
     * the form [opening], and returns false if none can follow. What the
     * form holds is counted now: another phone, by sync, can have taken a
     * place since the picker opened.
     */
    private suspend fun makeOne(opening: Int, source: PhotoSource, left: Int): Boolean {
        val ownerId = (formOf(opening) ?: return false).ownerId
        val stored = if (ownerId == null) emptyList() else records.photosOf(ownerId) ?: return false
        val form = formOf(opening) ?: return false
        if (stored.count { it.id !in form.removed } + form.new.size >= records.mostPhotos) {
            return refused(opening, PhotoProblem.NoPlaceLeft(notAdded = left))
        }
        return when (val added = adds.make(source) { usedBytes(opening) }) {
            is PhotoAdded.Kept -> keep(opening, added.photo)
            is PhotoAdded.Refused -> refused(opening, added.problem)
        }
    }

    /** Says why a photo of the form [opening] was not added, unless that form closed. False if none can follow it either. */
    private fun refused(opening: Int, problem: PhotoProblem): Boolean {
        if (formOf(opening) == null) return false
        notAdded(problem)
        return problem !is PhotoProblem.NoPlaceLeft && problem != PhotoProblem.AllFull
    }

    /** Gives [photo] to the form [opening]. If that closed meanwhile, the photo goes, and none follows. */
    private suspend fun keep(opening: Int, photo: NewFile): Boolean {
        if (change(opening) { it.copy(new = it.new + photo, areLost = false) } != null) return true
        records.dropNew(listOf(photo))
        afterClose()
        return false
    }

    /** The bytes that count towards the most that the app keeps: those of the form's new photos too. None for a form that closed: its photo goes. */
    private suspend fun usedBytes(opening: Int): Long {
        val form = formOf(opening) ?: return 0
        return records.bytesWithout(form.ownerId, form.removed) + form.new.sumOf { it.size }
    }

    private fun formOf(opening: Int): PhotosInForm? = all.value.form?.takeIf { it.opening == opening }

    /** Changes the photos of the form [opening]. Returns what they were, or null if that form is not open. */
    private fun change(opening: Int, change: (PhotosInForm) -> PhotosInForm): PhotosInForm? =
        all.getAndUpdate { now -> if (now.form?.opening == opening) now.copy(form = change(now.form)) else now }.form?.takeIf { it.opening == opening }

    /** Runs [job], which [PhotoQueueState.jobs] counts already, and counts it off at its end. */
    private suspend fun countedJob(job: suspend () -> Unit) = try {
        job()
    } finally {
        all.update { it.copy(jobs = it.jobs - 1) }
    }
}
