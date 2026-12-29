package app.shkriuss.feature.shelf

import android.database.SQLException
import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.keptAsItWas
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One square of **Photos** in the item form. */
data class FormPhoto(
    /** Its `id`. */
    val id: String,
    /** The JPEG's length in bytes. */
    val size: Long,
    /** Whether it can be opened, or null while that is read. It shows no image then. */
    val state: FileState?,
)

/** What the section **Photos** of the item form and the photo view show. */
data class FormPhotosScreen(
    /** The photos: the stored ones in photo order, then the new ones. */
    val photos: List<FormPhoto> = emptyList(),
    /** How many more the item takes, before those on the way. **Take a photo** and **Choose photos** show from 1. */
    val freePlaces: Int = 0,
    /** True while **Take a photo** and **Choose photos** may be pressed. */
    val canAdd: Boolean = false,
    /** True while the camera or the picker is open, or a photo is being made: **Save** is off. */
    val isAdding: Boolean = false,
    /** True while a photo is being made: a square with a progress circle, and "Adding a photo". */
    val isMaking: Boolean = false,
    /** True for "Shelf was stopped, so the new photos were not kept. Add them again." */
    val areLost: Boolean = false,
    /** Which of [photos] the photo view shows, from 0, or null while it is closed: "Photo 2 of 3". */
    val viewed: Int? = null,
    /** True while **Save a copy** writes. */
    val isCopying: Boolean = false,
    /** True while the states of the photos cannot be read. */
    val areUnread: Boolean = false,
)

/**
 * What the item form shows of its [photos], the photo view over it, and
 * **Save a copy** (docs/apps/shelf/spec.md, "The photo view" and
 * "Photos"). The states of the photos are read only while [fileKeysUsable]
 * is true. A copy is written in [writes], which lives as long as the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PhotoViews(
    private val repository: ShelfRepository,
    private val photos: StateFlow<PhotosOfForm>,
    private val reader: StreamReader,
    private val snackbars: ShelfSnackbars,
    private val fileKeysUsable: Flow<Boolean>,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) {
    private val viewed = MutableStateFlow<String?>(null)
    private val copying = MutableStateFlow(false)

    /** Counts the times that the states are to be read again. */
    private val again = MutableStateFlow(0)

    /** The state of each photo by its `id`, or null while they cannot be read. They are read again after each stream that a restore or sync moves in. */
    private val states: Flow<Map<String, FileState>?> =
        combine(photos.map { it.shown }.distinctUntilChanged(), fileKeysUsable, reader.streamsMovedIn, again) { shown, isUsable, _, _ ->
            shown.takeIf { isUsable }.orEmpty()
        }.transformLatest { shown ->
            while (true) {
                val read = readStates(shown)
                emit(read)
                if (read != null) break
                delay(TRY_AGAIN_MILLIS)
            }
        }

    /** What shows. */
    val screen: Flow<FormPhotosScreen> = combine(photos, states, viewed, copying) { now, read, viewedId, isCopying ->
        val shown = now.shown
        FormPhotosScreen(
            photos = shown.map { FormPhoto(it.id, it.size, read?.get(it.id)) },
            freePlaces = now.freePlaces,
            canAdd = now.canAdd,
            isAdding = now.isAdding,
            isMaking = now.isMaking,
            areLost = now.areLost,
            viewed = shown.indexOfFirst { it.id == viewedId }.takeIf { it >= 0 },
            isCopying = isCopying,
            areUnread = read == null,
        )
    }

    /** Null if the database refused a read. The app can leave the screen between two photos: then the next one waits. */
    private suspend fun readStates(shown: List<Photo>): Map<String, FileState>? = try {
        shown.associate { photo ->
            fileKeysUsable.first { it }
            photo.id to reader.stateOf(photo.id, photo.size)
        }
    } catch (_: SQLException) {
        null
    }

    /** Reads the states again, as after a screen of `core/security`, or after an image that met damage. */
    fun check() = again.update { it + 1 }

    /** A tap on the photo [id] opens the photo view. */
    fun view(id: String) {
        viewed.value = id
    }

    /** Back in the photo view, or its form closed. */
    fun closeView() {
        viewed.value = null
    }

    /** A photo that went, removed or deleted elsewhere, does not come back into the view. */
    suspend fun closeViewOfGone() = merge(photos, viewed).collect {
        // Both as they are now: what this follows can still be on its way, such as the photos of a form that just opened.
        val id = viewed.value
        if (id != null && photos.value.shown.none { it.id == id }) viewed.compareAndSet(id, null)
    }

    /** The number of the photo that the view shows, from 1, or null while it is closed. */
    fun viewedNumber(): Int? = photos.value.shown.indexOfFirst { it.id == viewed.value }.takeIf { it >= 0 }?.let { it + 1 }

    /** True while **Save a copy** writes. */
    val isCopying: Boolean
        get() = copying.value

    /**
     * **Save a copy** of the photo [id] into [target], one at a time. After
     * a stop of the app the answer of "create document" can come before the
     * photos of the form are read: then the stored one is looked up. A
     * photo that is not found, as a new one after a stop, gives no copy.
     */
    fun saveCopy(id: String, target: CopyTarget) {
        if (!copying.compareAndSet(expect = false, update = true)) return
        val now = photos.value
        writes.launch(work) {
            try {
                val photo = now.shown.firstOrNull { it.id == id } ?: now.itemId?.let { storedPhoto(it, id) }
                val result = if (photo == null) CopyResult.BUSY else reader.saveCopy(photo.id, photo.size, target)
                snackbars.tell(ShelfMessage.Copied(if (result == CopyResult.BUSY) refused(target) else result))
                if (result == CopyResult.DAMAGED || result == CopyResult.DAMAGED_PART_LEFT) check()
            } finally {
                copying.value = false
            }
        }
    }

    private suspend fun storedPhoto(itemId: String, id: String): Photo? = try {
        repository.findItem(itemId)?.photos?.firstOrNull { it.id == id }
    } catch (_: SQLException) {
        null
    }

    /** Nothing was written. The document that the user made can still be there, and empty. */
    private fun refused(target: CopyTarget): CopyResult =
        if (target.keptAsItWas(opened = false)) CopyResult.FAILED else CopyResult.FAILED_PART_LEFT
}
