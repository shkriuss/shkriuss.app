package app.shkriuss.core.photos

import android.database.SQLException
import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.keptAsItWas
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the section **Photos** of a form shows ([PhotosSection]), and the photo view over the form ([PhotoView]). */
data class FormPhotos(
    /** The form that they are of ([PhotosInForm.opening]), or null while none is open. */
    val opening: Int? = null,
    /** The photos: the stored ones in photo order, without those removed, then the new ones in the order they were made. */
    val photos: List<FormPhoto> = emptyList(),
    /** How many more photos the owner takes, a photo being made counted. **Take a photo** and **Choose photos** show from 1. */
    val freePlaces: Int = 0,
    /** True while **Take a photo** and **Choose photos** may be pressed. */
    val canAdd: Boolean = false,
    /** True while a photo of this form is on the way: the camera or the picker is open, or one is being made. No Save starts then. */
    val isAdding: Boolean = false,
    /** True while a photo of this form is being made: a square with a progress circle, and "Adding a photo". */
    val isMaking: Boolean = false,
    /** True while a photo is on the way, or work of a form that closed is not done. */
    val isBusy: Boolean = false,
    /** True after Android stopped the app and took the new photos with it, until one is added again. */
    val areLost: Boolean = false,
    /** Which of [photos] the photo view shows, from 0, or null while it is closed: "Photo 2 of 3". */
    val viewed: Int? = null,
    /** True while **Save a copy** writes, also one that an earlier form started: one copy at a time. */
    val isCopying: Boolean = false,
    /** False while the stored photos are not known ([PhotosInForm.stored]): none shows then. */
    val areKnown: Boolean = true,
    /** True while the states of the photos cannot be read. */
    val areUnread: Boolean = false,
) {
    /**
     * These, if they are of the form [opening]. The fields of a form and its
     * photos change one after the other as it opens and closes: in that
     * moment it shows no photo, and takes none.
     */
    fun of(opening: Int?, mostPhotos: Int): FormPhotos =
        if (this.opening == opening) this else FormPhotos(opening, freePlaces = mostPhotos, isBusy = isBusy, isCopying = isCopying)
}

/**
 * What a form shows of the photos in [queue]: whether each can be opened,
 * and which the photo view shows. It also writes **Save a copy**
 * (docs/apps/meals/spec.md, "The photo view", "Photos that cannot be
 * opened" and "Saving a copy"). A copy is written in [lasting], which must
 * live as long as the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PhotosOnScreen(
    private val queue: PhotoQueue,
    private val records: FormPhotoRecords,
    private val reader: StreamReader,
    /** True while the app is on the screen and its gate is open. The states of the photos are read only then. */
    private val fileKeysUsable: Flow<Boolean>,
    /** Says in the app's words how a copy went. */
    private val copied: (CopyResult) -> Unit,
    private val lasting: CoroutineScope,
    private val work: CoroutineContext,
) {
    private val copying = MutableStateFlow(false)

    /** Goes up each time the states are to be read again. */
    private val asked = MutableStateFlow(0)

    /**
     * The state of each photo that shows, read only while the keys may be
     * used, and again each time they may, and after each stream that sync
     * or a restore moved in. Null while the database cannot be read for it:
     * it is tried again every [TRY_AGAIN_MILLIS].
     */
    private val states: Flow<Map<String, FileState>?> = combine(
        queue.state.map { now -> now.form?.shown.orEmpty().map { FileSize(it.id, it.size) } }.distinctUntilChanged(),
        fileKeysUsable,
        asked,
        reader.streamsMovedIn,
    ) { photos, usable, _, _ -> photos.takeIf { usable }.orEmpty() }
        .transformLatest { photos ->
            while (true) {
                val read = try {
                    readStates(photos)
                } catch (_: SQLException) {
                    null
                }
                emit(read)
                if (read != null) break
                delay(TRY_AGAIN_MILLIS)
            }
        }

    /** The state of each of [photos]. The app can leave the screen between two of them: then the next one waits. */
    private suspend fun readStates(photos: List<FileSize>): Map<String, FileState> = photos.associate { photo ->
        fileKeysUsable.first { it }
        photo.id to reader.stateOf(photo.id, photo.size)
    }

    /** What shows now. */
    val shown: Flow<FormPhotos> = combine(queue.state, states, copying) { now, read, isCopying ->
        val form = now.form
        FormPhotos(
            opening = form?.opening,
            photos = form?.shown.orEmpty().map { it.copy(state = read?.get(it.id)) },
            freePlaces = now.freePlaces,
            canAdd = now.canAdd,
            isAdding = form?.isAdding == true,
            isMaking = form?.step?.isMaking == true,
            isBusy = now.isBusy,
            areLost = form?.areLost == true,
            viewed = form?.viewedIndex,
            isCopying = isCopying,
            areKnown = form == null || form.stored != null,
            areUnread = read == null,
        )
    }

    /** True while **Save a copy** writes. */
    val isCopying: Boolean
        get() = copying.value

    /** Reads the states of the photos again, as after a screen of `core/security`, or after an image that met damage. */
    fun check() = asked.update { it + 1 }

    /**
     * **Save a copy** of the photo [id] into [target], then the app says how
     * it went. One copy at a time. After Android stopped the app, the answer
     * of "create document" comes before the form has read its photos again:
     * then the stored one is looked up. A photo that is not found then, such
     * as a new one, which a stop does not keep, saves nothing, and the app
     * says so. So does a copy pressed while one of an earlier screen is still
     * being written. After a copy that met damage the states are read again:
     * **Save a copy** goes.
     */
    fun saveCopy(id: String, target: CopyTarget) {
        if (!copying.compareAndSet(expect = false, update = true)) return
        val form = queue.state.value.form
        val shown = form?.shown?.firstOrNull { it.id == id }?.let { FileSize(it.id, it.size) }
        lasting.launch(work) {
            try {
                val photo = shown ?: form?.ownerId?.let { storedPhoto(it, id) }
                val result = if (photo == null) refused(target) else reader.saveCopy(photo.id, photo.size, target)
                copied(if (result == CopyResult.BUSY) refused(target) else result)
                if (result == CopyResult.DAMAGED || result == CopyResult.DAMAGED_PART_LEFT) check()
            } finally {
                copying.value = false
            }
        }
    }

    /** The photo [id] of the owner [ownerId], or null if it is not there or cannot be read. */
    private suspend fun storedPhoto(ownerId: String, id: String): FileSize? = try {
        records.photosOf(ownerId)?.firstOrNull { it.id == id }
    } catch (_: SQLException) {
        null
    }

    /** What a copy that wrote nothing says: the document the picker made stays, empty or as it was. */
    private fun refused(target: CopyTarget): CopyResult =
        if (target.keptAsItWas(opened = false)) CopyResult.FAILED else CopyResult.FAILED_PART_LEFT
}
