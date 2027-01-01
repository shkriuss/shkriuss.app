package app.shkriuss.feature.drive

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What the dialog **Details** shows (docs/apps/drive/spec.md, "Details"). */
data class DetailsScreen(
    /** The item. */
    val item: DriveItem,
    /** The names of the folders it is in, from the first level down. */
    val path: List<String>,
    /** The file itself, or the shown files in the folder and in all its folders. */
    val files: FileTotals,
    /** When the original last changed, if the picker gave it. */
    val modifiedAt: Long? = null,
)

/**
 * The ViewModel of what the menus of an item do, wherever it shows: the
 * dialogs of a name and of the details, the sheet of **Move**, and **Move
 * to trash**. The writes run in [writes], which lives as long as the app.
 */
class ActionsViewModel(
    private val repository: DriveRepository,
    private val snackbars: DriveSnackbars,
    phone: DriveOnPhone,
    language: PhoneLanguage,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    /** "New folder" and "Rename". */
    val names: NameDialog = NameDialog(repository, writes, work, onGone = { snackbars.show(DriveMessage.NotChanged) })

    /** The sheet of **Move**. */
    val moving: MoveSheet = MoveSheet(repository, snackbars, phone, language, viewModelScope, writes, work)

    private val detailsOf = MutableStateFlow<String?>(null)

    /** The dialog **Details**, or null while it is not open. It closes when the item goes away. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val details: StateFlow<DetailsScreen?> = detailsOf.flatMapLatest { id ->
        // While the database cannot be read, nothing opens: the screen under it says why.
        if (id == null) flowOf(null) else repository.everyItem().map { read -> read.getOrNull()?.detailsOf(id) }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /** **Details** of the item [id]. */
    fun showDetails(id: String) {
        detailsOf.value = id
    }

    /** **OK** in the details. */
    fun closeDetails() {
        detailsOf.value = null
    }

    /** **Move to trash** of the items [ids]. The snackbar offers **Undo**. */
    fun moveToTrash(ids: Set<String>) {
        // Read at the press: if Drive leaves the screen before the move is written, its Undo is over.
        val leaves = snackbars.leaveCount()
        writes.launch(work) {
            try {
                snackbars.offer(leaves, deleting = null) { repository.moveToTrash(ids)?.let(DriveMessage::Trashed) }
            } catch (_: SQLException) {
                snackbars.show(DriveMessage.NotChanged)
            }
        }
    }
}

/** What **Details** says of the shown item [id], or null if there is none. */
private fun EveryItem.detailsOf(id: String): DetailsScreen? {
    fun namesDownTo(place: String) = folders.pathOf(place).map { it.name }
    shownFile(id)?.let { file ->
        val place = folders.placeIn(file.folderId)
        return DetailsScreen(DriveItem.of(file, place), namesDownTo(place), FileTotals(1, file.size), file.modifiedAt)
    }
    val folder = folders[id]?.takeIf { folders.isShown(id) } ?: return null
    val place = folders.placeOf(id)
    return DetailsScreen(DriveItem.of(folder, items = 0, place), namesDownTo(place), shownIn(id))
}
