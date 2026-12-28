package app.shkriuss.feature.repairs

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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One photo of the open form. */
data class FormPhoto(
    /** Its `id`. */
    val id: String,
    /** The length of the JPEG in bytes. */
    val size: Long,
    /** Whether it can be opened, or null while that is not read yet: then it is an empty square. */
    val state: FileState?,
)

/** The section **Photos** of the entry form, and the photo view over it (docs/apps/repairs/spec.md, "The entry form" and "The photo view"). */
data class FormPhotos(
    /** The stored photos in photo order, then the new ones. */
    val photos: List<FormPhoto> = emptyList(),
    /** True while the entry takes one more, a photo being made counted: **Take a photo** and **Choose photos** show. */
    val hasPlace: Boolean = false,
    /** True while those two may be pressed. */
    val canAdd: Boolean = false,
    /** True while the camera or the picker is open, or a photo is being made: **Save** is off. */
    val isAdding: Boolean = false,
    /** True while a photo is being made: one more square, with a progress circle, and "Adding a photo". */
    val isMaking: Boolean = false,
    /** True for "Repairs was stopped, so the new photos were not kept. Add them again." */
    val areLost: Boolean = false,
    /** Which of [photos] the photo view shows, from 0, or null while it is closed. */
    val viewed: Int? = null,
    /** True while **Save a copy** writes. */
    val isCopying: Boolean = false,
    /** True while the states of the photos cannot be read. */
    val areUnread: Boolean = false,
)

/**
 * What of the photos in [queue] shows: whether each can be opened, and
 * **Save a copy**. A copy is written in [writes], which lives as long as the
 * app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PhotosOnScreen(
    private val repository: RepairsRepository,
    private val queue: PhotoQueue,
    private val reader: StreamReader,
    private val snackbars: RepairsSnackbars,
    /** True while Repairs is on the screen and unlocked. The [reader] opens a key only then. */
    private val fileKeysUsable: Flow<Boolean>,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) {
    private val copying = MutableStateFlow(false)

    /** Goes up each time the states are to be read again. */
    private val asked = MutableStateFlow(0)

    /**
     * The state of each shown photo by its `id`, or null while the database
     * refuses the read. It is read again for each form that opens, after an
     * unlock, and after each stream that a restore or sync moves in.
     */
    private val states: Flow<Map<String, FileState>?> = combine(
        queue.state.map { it.form?.opening to it.form?.shown.orEmpty() }.distinctUntilChanged(),
        fileKeysUsable,
        reader.streamsMovedIn,
        asked,
    ) { (_, shown), isUsable, _, _ -> shown.takeIf { isUsable } }
        .filterNotNull()
        .transformLatest { shown -> emitAll(read(shown)) }
        .onStart { emit(emptyMap()) }

    private fun read(shown: List<Photo>): Flow<Map<String, FileState>?> = flow {
        while (true) {
            val read = try {
                shown.associate { it.id to reader.stateOf(it.id, it.size) }
            } catch (_: SQLException) {
                null
            }
            emit(read)
            if (read != null) break
            delay(TRY_AGAIN_MILLIS)
        }
    }

    /** What shows for the form that is open. */
    val shown: Flow<FormPhotos> = combine(queue.state, states, copying) { now, read, isCopying ->
        val form = now.form ?: return@combine FormPhotos()
        val isMaking = form.step == PhotoStep.MAKING
        FormPhotos(
            photos = form.shown.map { FormPhoto(it.id, it.size, read?.get(it.id)) },
            hasPlace = form.freePlaces > (if (isMaking) 1 else 0),
            canAdd = now.canAdd,
            isAdding = form.isAdding,
            isMaking = isMaking,
            areLost = form.areLost,
            viewed = form.shown.indexOfFirst { it.id == form.viewed }.takeIf { it >= 0 },
            isCopying = isCopying,
            areUnread = read == null,
        )
    }

    /** Reads again whether the photos can be opened. */
    fun check() = asked.update { it + 1 }

    /** True while **Save a copy** writes. */
    val isCopying: StateFlow<Boolean> get() = copying

    /**
     * **Save a copy** of the photo [id] into [target], one at a time. After a
     * stop of Repairs, the answer of "create document" can come before the
     * form has read its photos: then the stored one is looked up.
     */
    fun saveCopy(id: String, target: CopyTarget) {
        if (!copying.compareAndSet(expect = false, update = true)) return
        val form = queue.state.value.form
        writes.launch(work) {
            try {
                val photo = form?.shown?.firstOrNull { it.id == id } ?: form?.entryId?.let { storedPhoto(it, id) }
                val result = photo?.let { reader.saveCopy(it.id, it.size, target) } ?: CopyResult.BUSY
                snackbars.tell(RepairsMessage.Copied(if (result == CopyResult.BUSY) notWritten(target) else result))
                // The photo view then says that the photo is damaged.
                if (result == CopyResult.DAMAGED || result == CopyResult.DAMAGED_PART_LEFT) check()
            } finally {
                copying.value = false
            }
        }
    }

    private suspend fun storedPhoto(entryId: String, id: String): Photo? = try {
        repository.findEntry(entryId)?.photos?.firstOrNull { it.id == id }
    } catch (_: SQLException) {
        null
    }

    /** Nothing was written, but the document that the user made for the copy can still be there, and empty. */
    private fun notWritten(target: CopyTarget): CopyResult =
        if (target.keptAsItWas(opened = false)) CopyResult.FAILED else CopyResult.FAILED_PART_LEFT
}
