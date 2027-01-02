package app.shkriuss.feature.drive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus

/** What the section **Files** of Settings shows (docs/apps/drive/spec.md, "Settings"). */
data class FilesSetting(
    /** Whether [totals] can show. */
    val loading: Loading = Loading.WAITS,
    /** The shown files, and those in the trash. */
    val totals: DriveTotals = DriveTotals(),
    /** The free bytes of the phone, or null if it does not say. */
    val free: Long? = null,
)

/** The ViewModel of the section **Files** of Settings. */
class SettingsViewModel(
    repository: DriveRepository,
    /** The folder of the streams. The phone's free room is that of its storage. */
    private val filesFolder: File,
    /** The bytes that are free now where a folder is, or 0 if Android cannot tell. */
    private val freeBytes: (File) -> Long,
    work: CoroutineContext,
) : ViewModel() {
    private val looks = MutableStateFlow(0L)

    /** What the section shows. The free room is asked again after each write, and when Drive comes to the screen. */
    val files: StateFlow<FilesSetting> = combine(repository.totals(), looks) { read, _ ->
        FilesSetting(if (read.isSuccess) Loading.DONE else Loading.FAILED, read.getOrDefault(DriveTotals()), freeRoom())
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, FilesSetting())

    /** Drive comes to the screen: other apps may have filled the phone meanwhile. */
    fun lookAgain() = looks.update { it + 1 }

    /** The folder is made with the first file. Until then its parent is asked, since Android answers 0 for what is not there. */
    private fun freeRoom(): Long? = listOfNotNull(filesFolder, filesFolder.parentFile).map(freeBytes).firstOrNull { it > 0 }
}
