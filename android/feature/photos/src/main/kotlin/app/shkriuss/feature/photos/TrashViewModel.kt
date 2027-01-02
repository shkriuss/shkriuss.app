package app.shkriuss.feature.photos

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.photos.files.TrashAge
import app.shkriuss.feature.photos.data.TrashedPhoto
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One square of **Trash**. */
data class TrashSquare(
    /** The photo. */
    val photo: TrashedPhoto,
    /** "12 days left", or 0 for "Less than a day left". */
    val daysLeft: Int,
)

/** The question "Erase 3 photos?" (docs/apps/photos/spec.md, "Trash", point 5). */
data class EraseQuestion(
    /** The `id`s of the photos it asks about. */
    val ids: Set<String>,
    /** What would go: "This erases 2 photos and 1 video, 24 MB." */
    val photos: PhotosCount,
)

/** What **Trash** shows (docs/apps/photos/spec.md, "Trash"). */
data class TrashScreen(
    /** Whether [squares] can show. */
    val loading: Loading = Loading.WAITS,
    /** What is in the trash, the latest trashed first. */
    val squares: List<TrashSquare> = emptyList(),
    /** The `id`s of the photos that are chosen. */
    val chosen: Set<String> = emptySet(),
    /** The open question, or null. */
    val erasing: EraseQuestion? = null,
) {
    /** True while a tap on a photo chooses it or leaves it out. */
    val isChoosing: Boolean get() = chosen.isNotEmpty()
}

/**
 * The ViewModel of the destination **Trash**. The days left follow the
 * [times] of the phone. The writes run in [writes], which lives as long as
 * the app.
 */
class TrashViewModel(
    private val repository: PhotosRepository,
    private val snackbars: PhotosSnackbars,
    times: Flow<PhoneTime>,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    private val screen = MutableStateFlow(TrashScreen())

    /** What the screen shows. */
    val state: StateFlow<TrashScreen> = screen.asStateFlow()

    init {
        viewModelScope.launch(work) {
            combine(repository.trash(), times) { read, time ->
                read.map { photos -> photos.map { TrashSquare(it, TrashAge.daysLeft(it.trashedAt, time.now)) } }
            }.collect(::show)
        }
    }

    private fun show(read: Result<List<TrashSquare>>) = screen.update { before ->
        val squares = read.getOrElse { return@update before.copy(loading = Loading.FAILED, squares = emptyList(), chosen = emptySet()) }
        // What went away is chosen no more.
        val chosen = if (before.isChoosing) squares.mapNotNullTo(HashSet()) { square -> square.photo.id.takeIf { it in before.chosen } } else emptySet()
        before.copy(loading = Loading.DONE, squares = squares, chosen = chosen)
    }

    /** A long press on a photo, or a tap on one while something is chosen: it is chosen, or left out if it was. */
    fun choose(id: String) = screen.update { shown ->
        if (shown.squares.none { it.photo.id == id }) shown else shown.copy(chosen = if (id in shown.chosen) shown.chosen - id else shown.chosen + id)
    }

    /** **Choose all**. */
    fun chooseAll() = screen.update { it.copy(chosen = it.allIds()) }

    /** **Cancel** of the choosing, and Back. */
    fun endChoosing() = screen.update { it.copy(chosen = emptySet()) }

    /** **Restore** of the photos [ids]. The choosing ends at the press, so a second one finds nothing. */
    fun restore(ids: Set<String>) {
        endChoosing()
        writes.launch(work) {
            try {
                // 0 if all of them were erased by age in that moment: their squares go.
                repository.restore(ids).takeIf { it > 0 }?.let { snackbars.show(PhotosMessage.Restored(it)) }
            } catch (_: SQLException) {
                snackbars.show(PhotosMessage.NotChanged)
            }
        }
    }

    /** **Erase now** of the photos [ids]: it counts what would go, and asks. */
    fun askErase(ids: Set<String>) {
        viewModelScope.launch(work) {
            try {
                val photos = repository.toErase(ids)
                if (photos.count > 0) screen.update { if (it.erasing == null) it.copy(erasing = EraseQuestion(ids, photos)) else it }
            } catch (_: SQLException) {
                snackbars.show(PhotosMessage.NotChanged)
            }
        }
    }

    /** **Empty trash**: it asks the same, for everything there. */
    fun askEmpty() = askErase(screen.value.allIds())

    /** **Cancel** in the question. */
    fun keep() = screen.update { it.copy(erasing = null) }

    /** **Erase** in the question, which closes at once, so a second press finds none. It erases what of it is still in the trash. */
    fun erase() {
        val ids = screen.getAndUpdate { if (it.erasing == null) it else it.copy(erasing = null, chosen = emptySet()) }.erasing?.ids ?: return
        writes.launch(work) {
            try {
                repository.erase(ids)
            } catch (_: SQLException) {
                snackbars.show(PhotosMessage.NotChanged)
            }
        }
    }

    private fun TrashScreen.allIds(): Set<String> = squares.mapTo(HashSet()) { it.photo.id }
}
