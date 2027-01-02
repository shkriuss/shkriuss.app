package app.shkriuss.feature.drive

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.feature.drive.data.FileHead
import app.shkriuss.feature.drive.data.FolderHead
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a screen has of its data. */
enum class Loading {
    /** The first read is not in. */
    WAITS,

    /** What shows is what is stored. */
    DONE,

    /** The database cannot be read: "Could not open your files." It is tried again until it can. */
    FAILED,
}

/** A shown file or folder, as a row and the menus of it need it. */
data class DriveItem(
    /** The record's `id`. */
    val id: String,
    /** Its name. */
    val name: String,
    /** The `id` of the folder it shows in, or [FIRST_LEVEL]. */
    val place: String,
    /** When it was added or made. */
    val createdAt: Long,
    /** The type of a file, or null for a folder. */
    val mimeType: String?,
    /** The bytes of a file, or 0 for a folder. */
    val size: Long = 0,
    /** How many shown items are in a folder, for its row. 0 for a file. */
    val items: Int = 0,
    /** The names of the folders it is in, from the first level down. Only a search gives them: its rows show the place. */
    val path: List<String>? = null,
) {
    /** True for a folder. */
    val isFolder: Boolean get() = mimeType == null

    /** What a file is, or null for a folder. */
    val kind: FileKind? get() = mimeType?.let(FileKind::of)

    companion object {
        /** The file [file], which shows in the folder [place]. */
        fun of(file: FileHead, place: String, path: List<String>? = null): DriveItem =
            DriveItem(file.id, file.name, place, file.createdAt, file.mimeType, size = file.size, path = path)

        /** The folder [folder] with [items] in it, which shows in the folder [place]. */
        fun of(folder: FolderHead, items: Int, place: String, path: List<String>? = null): DriveItem =
            DriveItem(folder.id, folder.name, place, folder.createdAt, mimeType = null, items = items, path = path)
    }
}

/** What **Files** shows (docs/apps/drive/spec.md, "Files" and "Search"). */
data class FilesScreen(
    /** The `id` of the open folder, or [FIRST_LEVEL]. What shows follows it a moment later. */
    val open: String = FIRST_LEVEL,
    /** The field **Search files**, as typed. */
    val typed: String = "",
    /** Whether [rows] can show. */
    val loading: Loading = Loading.WAITS,
    /** The folder that the rows are of, or [FIRST_LEVEL]. */
    val folder: String = FIRST_LEVEL,
    /** The folders from the first level down to [folder], with it. */
    val path: List<FolderHead> = emptyList(),
    /** What [rows] were searched for, or empty with no search. It is a moment behind [typed]. */
    val search: String = "",
    /** The items, folders first. */
    val rows: List<DriveItem> = emptyList(),
    /** The `id`s of the rows that are chosen. Something is chosen while it is not empty. */
    val chosen: Set<String> = emptySet(),
    /** The order of the lists. */
    val order: ListOrder = ListOrder.NAME,
) {
    /** True while a tap on a row chooses it or leaves it out. */
    val isChoosing: Boolean get() = chosen.isNotEmpty()

    /** The open folder, for the title and the menu of the top bar. Null for the first level, and while the folder could not be read. */
    val folderItem: DriveItem?
        get() = path.lastOrNull()?.takeIf { it.id == folder }?.let { DriveItem.of(it, items = 0, place = path.dropLast(1).lastOrNull()?.id ?: FIRST_LEVEL) }

    /** True for "No files yet" on the first level, and for "This folder is empty." in a folder. */
    val hasNothing: Boolean get() = loading == Loading.DONE && rows.isEmpty() && search.isEmpty()

    /** True for "No files match “ticket”." */
    val hasNoMatch: Boolean get() = loading == Loading.DONE && rows.isEmpty() && search.isNotEmpty()

    /** The folder above [open]. One that was just tapped and is not read yet is in the one that still shows. */
    internal val above: String
        get() = when {
            path.any { it.id == open } -> path.takeWhile { it.id != open }.lastOrNull()?.id ?: FIRST_LEVEL
            folder != open -> folder
            else -> FIRST_LEVEL
        }
}

/**
 * The ViewModel of the destination **Files**: the open folder, its items,
 * the search and what is chosen. What is typed is in [state] at once. The
 * rows are made on [work], since there can be many, and follow. Android
 * keeps which folder is open in [saved], and nothing of a search
 * ("Search", point 3).
 *
 * If the open folder is moved to the trash or erased, the nearest one
 * above it that still shows opens.
 */
class FilesViewModel(
    private val repository: DriveRepository,
    private val phone: DriveOnPhone,
    private val language: PhoneLanguage,
    private val saved: SavedStateHandle,
    work: CoroutineContext,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : ViewModel() {
    private val screen = MutableStateFlow(FilesScreen(open = saved.get<String>(OPEN) ?: FIRST_LEVEL, order = phone.order.value))

    /** What the screen shows. */
    val state: StateFlow<FilesScreen> = screen.asStateFlow()

    init {
        viewModelScope.launch(work) { follow() }
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch { screen.map { it.open }.distinctUntilChanged().collect { saved[OPEN] = it } }
    }

    /** What is read: the folder [folder], or every item for a [search]. */
    private data class Wanted(val folder: String, val search: Search)

    /** What was read for [wanted]. [rows] is null if the folder is not shown any more. */
    private class ReadFiles(val wanted: Wanted, val read: Result<FilesRows?>)

    /** The rows, and the path of the open folder. */
    private class FilesRows(val path: List<FolderHead>, val rows: List<DriveItem>)

    /** The last search whose pause is over. */
    private var waited = Search("")

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun follow() = screen.map { Wanted(it.open, Search(it.typed)) }.distinctUntilChanged()
        // A cleared field shows the folder at once, and the same search goes on at once in another folder.
        .mapLatest { wanted ->
            if (!wanted.search.isEmpty && wanted.search != waited) wait(PAUSE_MILLIS)
            waited = wanted.search
            wanted
        }
        // What was typed and taken back within the pause reads nothing again.
        .distinctUntilChanged()
        .flatMapLatest { wanted -> combine(phone.order, language.current, ::DriveLists).flatMapLatest { lists -> read(wanted, lists) } }
        .collect(::show)

    private fun read(wanted: Wanted, lists: DriveLists): Flow<ReadFiles> = if (wanted.search.isEmpty) {
        repository.folder(wanted.folder).map { read -> ReadFiles(wanted, read.map { open -> open?.let { FilesRows(it.path, lists.rowsOf(it)) } }) }
    } else {
        repository.everyItem().map { read -> ReadFiles(wanted, read.map { all -> found(all, wanted, lists) }) }
    }

    /** What a search found. The folder that is open under it can go away too. */
    private fun found(all: EveryItem, wanted: Wanted, lists: DriveLists): FilesRows? =
        if (all.folders.isShown(wanted.folder)) FilesRows(all.folders.pathOf(wanted.folder), lists.rowsOf(all, wanted.search)) else null

    private fun show(files: ReadFiles) = screen.update { before ->
        val folder = files.wanted.folder
        val read = files.read.getOrElse {
            return@update before.copy(loading = Loading.FAILED, folder = folder, search = files.wanted.search.words, rows = emptyList(), chosen = emptySet())
        }
        if (read == null) return@update if (before.open == folder) before.copy(open = before.above, chosen = emptySet()) else before
        val isTheSameList = before.folder == folder && before.search == files.wanted.search.words
        before.copy(
            loading = Loading.DONE,
            folder = folder,
            path = read.path,
            search = files.wanted.search.words,
            rows = read.rows,
            // What went away is chosen no more, also if an Undo brings it back.
            chosen = if (isTheSameList && before.isChoosing) read.rows.mapNotNullTo(HashSet()) { row -> row.id.takeIf { it in before.chosen } } else emptySet(),
        )
    }

    /** A tap on the row of the folder [id]. Its search ends. */
    fun open(id: String) = screen.update { it.copy(open = id, typed = "", chosen = emptySet()) }

    /**
     * Back. It does one thing: it ends the choosing, or clears the search,
     * or goes to the folder above. False if there was nothing of it to do,
     * so that Back does something else.
     */
    fun back(): Boolean {
        val before = screen.value
        if (!before.goesBack) return false
        screen.update {
            when {
                it.isChoosing -> it.copy(chosen = emptySet())
                it.typed.isNotEmpty() -> it.copy(typed = "")
                else -> it.copy(open = it.above)
            }
        }
        return true
    }

    /** The user typed in the field. It has one line, so a pasted line break becomes a space. */
    fun search(typed: String) = screen.update { it.copy(typed = NameText.oneLine(typed), chosen = emptySet()) }

    /** A long press on a row, or a tap on one while something is chosen: it is chosen, or left out if it was. */
    fun choose(id: String) = screen.update { shown ->
        if (shown.rows.none { it.id == id }) shown else shown.copy(chosen = if (id in shown.chosen) shown.chosen - id else shown.chosen + id)
    }

    /** **Choose all**: every row that shows. */
    fun chooseAll() = screen.update { shown -> shown.copy(chosen = shown.rows.mapTo(HashSet()) { it.id }) }

    /** **Cancel** of the choosing, and the end of it after **Move** and **Move to trash**. */
    fun endChoosing() = screen.update { it.copy(chosen = emptySet()) }

    /** **Sort by**. It holds for every folder, and stays on this phone. */
    fun sortBy(order: ListOrder) {
        phone.keepOrder(order)
        screen.update { it.copy(order = order) }
    }

    private companion object {
        const val OPEN = "openFolder"

        /** How long after the last key the list follows. */
        const val PAUSE_MILLIS = 300L
    }
}

/** True if Back does something in **Files**, and does not leave the app. */
val FilesScreen.goesBack: Boolean get() = isChoosing || typed.isNotEmpty() || open != FIRST_LEVEL

/** The rows of the open folder: folders first, then files. */
private fun DriveLists.rowsOf(open: OpenFolder): List<DriveItem> {
    val place = open.path.lastOrNull()?.id ?: FIRST_LEVEL
    return folders(open.folders).map { DriveItem.of(it.folder, it.items, place) } + files(open.files).map { DriveItem.of(it, place) }
}

/** The rows of a search, each with its place. */
private fun DriveLists.rowsOf(all: EveryItem, search: Search): List<DriveItem> {
    val found = found(all, search)
    return found.folders.map { DriveItem.of(it.folder, it.items, all.folders.placeOf(it.folder.id), it.place) } +
        found.files.map { DriveItem.of(it.file, all.folders.placeIn(it.file.folderId), it.place) }
}
