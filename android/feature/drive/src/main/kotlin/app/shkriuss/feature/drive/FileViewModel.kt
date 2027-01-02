package app.shkriuss.feature.drive

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What the view of the open file shows (docs/apps/drive/spec.md, "A file"). */
data class FileScreen(
    /** The `id` of the file. */
    val id: String,
    /** Whether [file] can show. */
    val loading: Loading = Loading.WAITS,
    /** The file, once it is read. */
    val file: DriveItem? = null,
    /** What shows of a text, or null while it loads, and for a file of another kind. */
    val text: FileText? = null,
)

/**
 * The ViewModel of the open file. If the file is moved to the trash or
 * erased anywhere, its view closes ("A file", point 5), and also when the
 * app locks ("Keys and the app lock" in docs/architecture/large-files.md).
 * Android keeps which file is open in [saved].
 */
class FileViewModel(
    private val repository: DriveRepository,
    /** What shows of the text with an `id` and a size, as [TextFiles.of] gives it. */
    textOf: (id: String, size: Long) -> Flow<FileText?>,
    /** True while the gate of the app lock is open. */
    gateOpen: Flow<Boolean>,
    private val saved: SavedStateHandle,
    work: CoroutineContext,
) : ViewModel() {
    private val openId: StateFlow<String?> = saved.getStateFlow(OPEN, null)
    private var opening: Job? = null

    /** What the last read gave for the open file, or null if it was read for none. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val read: StateFlow<ReadFile?> = openId.flatMapLatest { id ->
        if (id == null) flowOf(null) else repository.file(id).map { ReadFile(id, screenOf(id, it)) }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /** [screen] is null if the file [id] is not shown any more. */
    private class ReadFile(val id: String, val screen: FileScreen?)

    private fun screenOf(id: String, read: Result<ShownFile?>): FileScreen? =
        read.fold({ shown -> shown?.let { FileScreen(id, Loading.DONE, DriveItem.of(it.file, it.place)) } }, { FileScreen(id, Loading.FAILED) })

    private class ReadText(val id: String, val text: FileText?)

    /** What shows of the open file if it is a text. Another name or place of the file does not read it again. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val text: StateFlow<ReadText?> = read.map { it?.screen?.file?.takeIf { file -> file.kind == FileKind.TEXT } }
        .distinctUntilChangedBy { it?.id to it?.size }
        .flatMapLatest { file -> if (file == null) flowOf(null) else textOf(file.id, file.size).map { ReadText(file.id, it) } }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /** The open file, or null: "Choose a file." on a wide screen. */
    val state: StateFlow<FileScreen?> = combine(openId, read, text) { id, read, text ->
        when {
            id == null -> null
            read?.id != id -> FileScreen(id)
            else -> read.screen?.copy(text = text?.takeIf { it.id == id }?.text)
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    init {
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch {
            read.collect { if (it != null && it.screen == null && openId.value == it.id) show(null) }
        }
        // From open to not open: the app locked. At a start it is not open yet.
        viewModelScope.launch { gateOpen.dropWhile { !it }.filterNot { it }.collect { close() } }
    }

    /** A tap on the row of the file [id]. If it went to the trash in that moment, nothing opens. */
    fun open(id: String) {
        opening?.cancel()
        opening = viewModelScope.launch {
            // One that cannot be read opens, and says so.
            if (repository.file(id).first().getOrElse { NOT_READ } != null) show(id)
        }
    }

    /** Back, on a narrow screen, and when another folder opens. */
    fun close() {
        opening?.cancel()
        show(null)
    }

    /** Null is written, never removed: with a missing value Android would start from what another app sent along. */
    private fun show(id: String?) {
        saved[OPEN] = id
    }

    private companion object {
        const val OPEN = "openFile"

        val NOT_READ = Any()
    }
}
