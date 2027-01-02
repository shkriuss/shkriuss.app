package app.shkriuss.feature.photos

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

/** What the section **Photos** of Settings shows (docs/apps/photos/spec.md, "Settings"). */
data class PhotosSetting(
    /** Whether [totals] can show. */
    val loading: Loading = Loading.WAITS,
    /** The shown photos, and those in the trash. */
    val totals: PhotosTotals = PhotosTotals(),
    /** The free bytes of the phone, or null if it does not say. */
    val free: Long? = null,
)

/** The ViewModel of the section **Photos** of Settings. */
class SettingsViewModel(
    repository: PhotosRepository,
    /** The folder of the streams. The phone's free room is that of its storage. */
    private val filesFolder: File,
    /** The bytes that are free now where a folder is, or 0 if Android cannot tell. */
    private val freeBytes: (File) -> Long,
    work: CoroutineContext,
) : ViewModel() {
    private val looks = MutableStateFlow(0L)

    /** What the section shows. The free room is asked again after each write, and when Photos comes to the screen. */
    val photos: StateFlow<PhotosSetting> = combine(repository.totals(), looks) { read, _ ->
        PhotosSetting(if (read.isSuccess) Loading.DONE else Loading.FAILED, read.getOrDefault(PhotosTotals()), freeRoom())
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, PhotosSetting())

    /** Photos comes to the screen: other apps may have filled the phone meanwhile. */
    fun lookAgain() = looks.update { it + 1 }

    /** The folder is made with the first photo. Until then its parent is asked, since Android answers 0 for what is not there. */
    private fun freeRoom(): Long? = listOfNotNull(filesFolder, filesFolder.parentFile).map(freeBytes).firstOrNull { it > 0 }
}
