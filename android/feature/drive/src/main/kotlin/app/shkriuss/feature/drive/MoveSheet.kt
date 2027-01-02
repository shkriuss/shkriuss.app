package app.shkriuss.feature.drive

import android.database.SQLException
import app.shkriuss.feature.drive.data.FolderHead
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why **Move here** moved nothing: the line in the sheet (docs/apps/drive/spec.md, "Moving"). */
enum class MoveProblem {
    /** "Folders go 20 levels deep. Choose another place." */
    TOO_DEEP,

    /** "Could not change your files. Try again." */
    NOT_MOVED,
}

/** What the sheet of **Move** shows: the folders of one level, without those that move. */
data class MoveScreen(
    /** The items that move. */
    val items: List<DriveItem>,
    /** The `id` of the folder that is open in the sheet, or [FIRST_LEVEL]. What shows follows it a moment later. */
    val open: String,
    /** Whether [folders] can show. */
    val loading: Loading = Loading.WAITS,
    /** The folder that [folders] are in. **Move here** moves into it. */
    val folder: String = open,
    /** The folders from the first level down to [folder], with it. */
    val path: List<FolderHead> = emptyList(),
    /** The folders in it. */
    val folders: List<FolderHead> = emptyList(),
    /** Why the last **Move here** moved nothing. It goes when another folder opens. */
    val problem: MoveProblem? = null,
    /** True while **Move here** writes. The sheet then takes no other press. */
    val isMoving: Boolean = false,
) {
    /** False while the folder is not read, and in the folder where all of the items are already. */
    val canMoveHere: Boolean
        get() = loading == Loading.DONE && folder == open && !isMoving && items.any { it.place != folder }

    /** The folder above the one that shows, or null on the first level. */
    val above: String?
        get() = if (folder == FIRST_LEVEL) null else path.dropLast(1).lastOrNull()?.id ?: FIRST_LEVEL
}

/**
 * The bottom sheet of **Move**, over whatever shows. It starts where the
 * items are, or on the first level if they are in several places. The write
 * runs in [writes], which lives as long as the app.
 */
class MoveSheet internal constructor(
    private val repository: DriveRepository,
    private val snackbars: DriveSnackbars,
    private val phone: DriveOnPhone,
    private val language: PhoneLanguage,
    model: CoroutineScope,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) {
    private val sheet = MutableStateFlow<MoveScreen?>(null)

    /** The sheet, or null while it is not open. */
    val state: StateFlow<MoveScreen?> = sheet.asStateFlow()

    /** What follows once the items moved. Only the main thread uses it. */
    private var onMoved: () -> Unit = {}

    init {
        model.launch(work) { follow() }
    }

    /** What was read of the folder [id]. [open] is null if it is not shown any more. */
    private class ReadLevel(val id: String, val open: Result<OpenLevel?>)

    private class OpenLevel(val path: List<FolderHead>, val folders: List<FolderHead>)

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun follow() = sheet.map { it?.open }.distinctUntilChanged().flatMapLatest { id ->
        if (id == null) return@flatMapLatest emptyFlow()
        combine(repository.folder(id), phone.order, language.current) { read, order, locale ->
            ReadLevel(id, read.map { open -> open?.let { OpenLevel(it.path, DriveLists(order, locale).places(it.folders.map(FolderInside::folder))) } })
        }
    }.collect { level -> sheet.update { it?.showing(level) } }

    private fun MoveScreen.showing(level: ReadLevel): MoveScreen {
        if (level.id != open) return this
        val read = level.open.getOrElse { return copy(loading = Loading.FAILED, folder = level.id, path = emptyList(), folders = emptyList()) }
        // The folder went away: the first level is always there.
        if (read == null) return copy(open = FIRST_LEVEL)
        val moving = items.mapTo(HashSet()) { it.id }
        return copy(loading = Loading.DONE, folder = level.id, path = read.path, folders = read.folders.filter { it.id !in moving })
    }

    /** **Move** of [items], as the screen shows them. [onMoved] runs once they moved, on any thread. */
    fun open(items: List<DriveItem>, onMoved: () -> Unit = {}) {
        if (items.isEmpty()) return
        val start = items.map { it.place }.distinct().singleOrNull() ?: FIRST_LEVEL
        if (sheet.compareAndSet(null, MoveScreen(items, start))) this.onMoved = onMoved
    }

    /** A tap on the row of the folder [id], in the sheet. */
    fun openFolder(id: String) = sheet.update { shown -> shown?.takeUnless { it.isMoving }?.copy(open = id, problem = null) ?: shown }

    /** Back in the sheet. False on the first level, so that Back closes the sheet. */
    fun goUp(): Boolean {
        val above = sheet.value?.above ?: return false
        openFolder(above)
        return true
    }

    /** **Move here**. If nothing moved, the sheet stays and says why. */
    fun moveHere() {
        val shown = sheet.value?.takeIf { it.canMoveHere } ?: return
        if (!sheet.compareAndSet(shown, shown.copy(isMoving = true, problem = null))) return
        val whenMoved = onMoved
        writes.launch(work) {
            val problem = move(shown, whenMoved)
            sheet.update { now -> if (problem == null) null else now?.copy(isMoving = false, problem = problem) }
        }
    }

    /** Null if the sheet may close. */
    private suspend fun move(shown: MoveScreen, whenMoved: () -> Unit): MoveProblem? = try {
        when (val moved = repository.move(shown.items.map { it.id }, shown.folder)) {
            is Moved.Done -> {
                whenMoved()
                // None moved if all of them went to the trash, or came here in another way, in that moment.
                if (moved.items > 0) snackbars.show(DriveMessage.ItemsMoved(moved.items, shown.path.lastOrNull()?.name.orEmpty()))
                null
            }
            Moved.TooDeep -> MoveProblem.TOO_DEEP
            Moved.PlaceIsGone -> MoveProblem.NOT_MOVED
        }
    } catch (_: SQLException) {
        MoveProblem.NOT_MOVED
    }

    /** **Cancel**, or the sheet was swiped away. While **Move here** writes, the answer of the write decides. */
    fun cancel() = sheet.update { shown -> shown?.takeIf { it.isMoving } }
}
