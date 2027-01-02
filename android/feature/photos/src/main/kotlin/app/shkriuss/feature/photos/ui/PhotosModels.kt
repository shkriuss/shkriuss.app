package app.shkriuss.feature.photos.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.feature.photos.ActionsViewModel
import app.shkriuss.feature.photos.AddingViewModel
import app.shkriuss.feature.photos.AlbumsViewModel
import app.shkriuss.feature.photos.PhoneTime
import app.shkriuss.feature.photos.PhotosServices
import app.shkriuss.feature.photos.PhotosSnackbars
import app.shkriuss.feature.photos.SettingsViewModel
import app.shkriuss.feature.photos.SquareLooks
import app.shkriuss.feature.photos.TimelineViewModel
import app.shkriuss.feature.photos.TrashViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

/**
 * The ViewModels of the screens of Photos, made once for the activity
 * [owner] and kept while the phone is turned. Photos has no navigation
 * library (ADR 0003, point 2): the destinations and every dialog are these
 * ViewModels and the screen's saved state.
 */
class PhotosModels(owner: ViewModelStoreOwner, private val services: PhotosServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    // The ViewModels outlive this object when the phone is turned, so they hold the parts of the services only.
    private val provider = with(services) {
        ViewModelProvider(
            owner,
            viewModelFactory {
                initializer { TimelineViewModel(repository, work) }
                initializer { AlbumsViewModel(repository, phoneClock.time.map { it.language }, createSavedStateHandle(), work) }
                initializer { ActionsViewModel(repository, snackbars, scope, work) }
                initializer { AddingViewModel(adds, phone) }
                initializer { TrashViewModel(repository, snackbars, phoneClock.time, scope, work) }
                initializer { SettingsViewModel(repository, databaseFile.filesFolder, freeBytes, work) }
            },
        )
    }

    /** The timeline, and the choosing in it. */
    val timeline: TimelineViewModel = provider[TimelineViewModel::class.java]

    /** The albums, the open one, and the choosing in it. */
    val albums: AlbumsViewModel = provider[AlbumsViewModel::class.java]

    /** What can be done with photos and albums. */
    val actions: ActionsViewModel = provider[ActionsViewModel::class.java]

    /** **Add photos and videos** and the line of adding. */
    val adding: AddingViewModel = provider[AddingViewModel::class.java]

    /** Trash. */
    val trash: TrashViewModel = provider[TrashViewModel::class.java]

    /** Settings: the section Photos. */
    val settings: SettingsViewModel = provider[SettingsViewModel::class.java]

    /** The one snackbar of Photos. */
    val snackbars: PhotosSnackbars = services.snackbars

    /** The thumbnail and the state of each photo whose square shows. */
    internal val looks: SquareLooks = services.looks

    /** The time of the phone. */
    internal val time: StateFlow<PhoneTime> = services.phoneClock.time

    /**
     * The keys, the time and the free room may have changed while Photos was
     * away. The activity calls it each time it comes to the front.
     */
    fun check() {
        services.phoneClock.lookAgain()
        looks.lookAgain()
        settings.lookAgain()
    }

    /**
     * Photos leaves the screen: a snackbar with **Undo** goes, and its Undo
     * ends (docs/apps/drive/spec.md, "The trash", point 2). The activity
     * calls it when it stops, but not for a turn of the phone.
     */
    fun leftScreen() {
        snackbars.endUndo()
    }
}
