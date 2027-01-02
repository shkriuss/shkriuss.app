package app.shkriuss.feature.drive.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.feature.drive.ActionsViewModel
import app.shkriuss.feature.drive.AddingViewModel
import app.shkriuss.feature.drive.DriveCopies
import app.shkriuss.feature.drive.DriveItem
import app.shkriuss.feature.drive.DriveServices
import app.shkriuss.feature.drive.DriveSnackbars
import app.shkriuss.feature.drive.FileStates
import app.shkriuss.feature.drive.FileViewModel
import app.shkriuss.feature.drive.FilesViewModel
import app.shkriuss.feature.drive.SettingsViewModel
import app.shkriuss.feature.drive.TrashViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The ViewModels of Drive's screens, made once for the activity [owner]
 * and kept while the phone is turned. Drive has no navigation library (ADR
 * 0003, point 2): the three destinations, the open folder, the open file
 * and every dialog are these ViewModels and the screen's saved state.
 */
class DriveModels(owner: ViewModelStoreOwner, private val context: Context, private val services: DriveServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    // The ViewModels outlive this object when the phone is turned, so they hold the parts of the services only.
    private val provider = with(services) {
        ViewModelProvider(
            owner,
            viewModelFactory {
                initializer { FilesViewModel(repository, phone, language, createSavedStateHandle(), work) }
                initializer { FileViewModel(repository, texts::of, gateOpen, createSavedStateHandle(), work) }
                initializer { ActionsViewModel(repository, snackbars, phone, language, scope, work) }
                initializer { AddingViewModel(adds, phone.files) }
                initializer { TrashViewModel(repository, snackbars, clock, scope, work) }
                initializer { SettingsViewModel(repository, databaseFile.filesFolder, freeBytes, work) }
            },
        )
    }

    /** The open folder, the search and the choosing. */
    val files: FilesViewModel = provider[FilesViewModel::class.java]

    /** The open file. */
    val file: FileViewModel = provider[FileViewModel::class.java]

    /** What the menus of an item do. */
    val actions: ActionsViewModel = provider[ActionsViewModel::class.java]

    /** **Add files** and the line of adding. */
    val adding: AddingViewModel = provider[AddingViewModel::class.java]

    /** Trash. */
    val trash: TrashViewModel = provider[TrashViewModel::class.java]

    /** Settings: the section Files. */
    val settings: SettingsViewModel = provider[SettingsViewModel::class.java]

    /** The one snackbar of Drive. */
    val snackbars: DriveSnackbars = services.snackbars

    /** Whether each file that shows can be opened. */
    internal val states: FileStates = services.states

    /** **Save a copy**. */
    internal val copies: DriveCopies = services.copies

    private val phoneTime = MutableStateFlow(timeNow())

    /** The time zone and the clock of the phone. */
    internal val time: StateFlow<PhoneTime> = phoneTime.asStateFlow()

    private fun timeNow() = PhoneTime(services.zone(), DateFormat.is24HourFormat(context))

    /** A tap on the row of [item]: the folder or the file opens. */
    internal fun open(item: DriveItem) = if (item.isFolder) openFolder(item.id) else file.open(item.id)

    /** Another folder opens. An open file closes, since it is not in that folder. */
    private fun openFolder(id: String) {
        file.close()
        files.open(id)
    }

    /** Back in **Files**, also the button of its top bar. An open file closes with its folder. */
    internal fun back() {
        val before = files.state.value.open
        files.back()
        if (files.state.value.open != before) file.close()
    }

    /**
     * The keys, the clock and the free room may have changed while Drive was
     * away. The activity calls it each time it comes to the front.
     */
    fun check() {
        phoneTime.value = timeNow()
        states.lookAgain()
        trash.lookAgain()
        settings.lookAgain()
    }

    /**
     * Drive leaves the screen: a snackbar with **Undo** goes, and its Undo
     * ends (docs/apps/drive/spec.md, "The trash", point 2). The activity
     * calls it when it stops, but not for a turn of the phone.
     */
    fun leftScreen() {
        snackbars.endUndo()
    }
}
