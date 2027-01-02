package app.shkriuss.feature.drive

import androidx.lifecycle.ViewModel
import app.shkriuss.core.photos.files.Adding
import app.shkriuss.core.photos.files.FileAdds
import app.shkriuss.core.photos.files.FilesOnPhone
import app.shkriuss.core.photos.files.FilesPicked
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The ViewModel of **Add files** and of the line of adding
 * (docs/apps/drive/spec.md, "Adding files" and "The line of adding"). The
 * adding itself lives as long as the app ([FileAdds]).
 */
class AddingViewModel(private val adds: FileAdds<String, PickedRecord>, private val phone: FilesOnPhone) : ViewModel() {
    private val showsList = MutableStateFlow(false)

    /** The line of adding, or null while there is none. */
    val line: StateFlow<Adding?> = adds.state

    /** True while the dialog with the files that were not added is open. */
    val showsNotAdded: StateFlow<Boolean> = showsList.asStateFlow()

    /** True until the dialog about the originals was shown: **Add files** opens it before the picker. */
    fun mustTellOfOriginals(): Boolean = !phone.originalsWereShown()

    /** **Continue** in the dialog about the originals. It shows once. */
    fun toldOfOriginals() = phone.keepOriginalsShown()

    /** The picker gave [files], for the folder [folder], which was open at the press. */
    fun add(files: FilesPicked, folder: String) = adds.add(files, folder)

    /** **Stop** in the line. */
    fun stop() = adds.stop()

    /** **Close** of the line. */
    fun close() {
        showsList.value = false
        adds.close()
    }

    /** **Show** in the line: each file that was not added, and why. */
    fun showNotAdded() {
        showsList.value = true
    }

    /** **OK** in that dialog. */
    fun hideNotAdded() {
        showsList.value = false
    }
}
