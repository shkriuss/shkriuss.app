package app.shkriuss.feature.drive

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.Clock
import app.shkriuss.core.photos.files.TrashAge
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One row of **Trash**. */
data class TrashRow(
    /** The item. */
    val item: TrashedItem,
    /** "12 days left", or 0 for "Less than a day left". */
    val daysLeft: Int,
)

/** The question "Erase 3 items?" (docs/apps/drive/spec.md, "Trash", point 6). */
data class EraseQuestion(
    /** The `id`s of the items it asks about. */
    val ids: Set<String>,
    /** The files that would go: "This erases 214 files, 3.2 GB." */
    val files: FileTotals,
)

/** What **Trash** shows (docs/apps/drive/spec.md, "Trash"). */
data class TrashScreen(
    /** Whether [rows] can show. */
    val loading: Loading = Loading.WAITS,
    /** What was moved to the trash itself, the latest first. */
    val rows: List<TrashRow> = emptyList(),
    /** The `id`s of the rows that are chosen. */
    val chosen: Set<String> = emptySet(),
    /** The open question, or null. */
    val erasing: EraseQuestion? = null,
) {
    /** True while a tap on a row chooses it or leaves it out. */
    val isChoosing: Boolean get() = chosen.isNotEmpty()
}

/**
 * The ViewModel of the destination **Trash**. The days left follow within
 * the hour. The writes run in [writes], which lives as long as the app.
 */
class TrashViewModel(
    private val repository: DriveRepository,
    private val snackbars: DriveSnackbars,
    private val clock: Clock,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : ViewModel() {
    private val screen = MutableStateFlow(TrashScreen())
    private val looks = MutableStateFlow(0L)

    /** What the screen shows. */
    val state: StateFlow<TrashScreen> = screen.asStateFlow()

    init {
        viewModelScope.launch(work) {
            combine(repository.trash(), times()) { read, now -> read.map { items -> DriveLists.trash(items).map { TrashRow(it, TrashAge.daysLeft(it.trashedAt, now)) } } }
                .collect(::show)
        }
    }

    /** The time now, again each hour and after each [lookAgain]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun times() = looks.flatMapLatest {
        flow {
            while (true) {
                emit(clock.nowMillis())
                wait(HOUR)
            }
        }
    }

    private fun show(read: Result<List<TrashRow>>) = screen.update { before ->
        val rows = read.getOrElse { return@update before.copy(loading = Loading.FAILED, rows = emptyList(), chosen = emptySet()) }
        // What went away is chosen no more.
        before.copy(loading = Loading.DONE, rows = rows, chosen = rows.mapNotNullTo(HashSet()) { row -> row.item.id.takeIf { it in before.chosen } })
    }

    /** Drive comes to the screen: the days left are counted from now. */
    fun lookAgain() = looks.update { it + 1 }

    /** A long press on a row, or a tap on one while something is chosen: it is chosen, or left out if it was. */
    fun choose(id: String) = screen.update { shown ->
        if (shown.rows.none { it.item.id == id }) shown else shown.copy(chosen = if (id in shown.chosen) shown.chosen - id else shown.chosen + id)
    }

    /** **Choose all**. */
    fun chooseAll() = screen.update { it.copy(chosen = it.allIds()) }

    /** **Cancel** of the choosing, and Back. */
    fun endChoosing() = screen.update { it.copy(chosen = emptySet()) }

    /** **Restore** of the items [ids]. The choosing ends at the press, so a second one finds nothing. */
    fun restore(ids: Set<String>) {
        endChoosing()
        writes.launch(work) {
            try {
                // Null if all of them were erased by age in that moment: their rows go.
                repository.restore(ids)?.let { snackbars.show(DriveMessage.ItemsRestored(it)) }
            } catch (_: SQLException) {
                snackbars.show(DriveMessage.NotChanged)
            }
        }
    }

    /** **Erase now** of the items [ids]: it counts what would go, and asks. */
    fun askErase(ids: Set<String>) {
        viewModelScope.launch(work) {
            try {
                val files = repository.filesToErase(ids)
                screen.update { if (it.erasing == null && ids.isNotEmpty()) it.copy(erasing = EraseQuestion(ids, files)) else it }
            } catch (_: SQLException) {
                snackbars.show(DriveMessage.NotChanged)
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
                snackbars.show(DriveMessage.NotChanged)
            }
        }
    }

    private fun TrashScreen.allIds(): Set<String> = rows.mapTo(HashSet()) { it.item.id }

    private companion object {
        const val HOUR = 60L * 60 * 1_000
    }
}
