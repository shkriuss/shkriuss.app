package app.shkriuss.feature.shelf.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.photos.PhotoImages
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.feature.shelf.ItemFormViewModel
import app.shkriuss.feature.shelf.ItemsViewModel
import app.shkriuss.feature.shelf.PlaceViewModel
import app.shkriuss.feature.shelf.PlacesViewModel
import app.shkriuss.feature.shelf.SettingsViewModel
import app.shkriuss.feature.shelf.ShelfServices
import app.shkriuss.feature.shelf.ShelfSnackbars
import kotlinx.coroutines.flow.Flow

/**
 * The ViewModels of Shelf's screens, made once for the activity [owner]
 * and kept while the phone is turned. Shelf has no navigation library (ADR
 * 0003, point 2): the three destinations, the open place, the form and its
 * photo view are these ViewModels and the screen's saved state.
 *
 * There is one item form, which Items and every place open, so it stays
 * open over whatever shows.
 */
class ShelfModels(owner: ViewModelStoreOwner, services: ShelfServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    // The ViewModels outlive this object when the phone is turned, so they hold the parts of the services only.
    private val provider = with(services) {
        ViewModelProvider(
            owner,
            viewModelFactory {
                initializer { ItemsViewModel(repository, language, work) }
                initializer { PlacesViewModel(repository, language, scope, work) }
                initializer { PlaceViewModel(repository, snackbars, language, createSavedStateHandle(), scope, work) }
                initializer { SettingsViewModel(repository, work) }
                initializer { KeysViewModel(keys) }
                initializer {
                    ItemFormViewModel(
                        repository,
                        adds,
                        camera,
                        reader,
                        snackbars,
                        language,
                        createSavedStateHandle(),
                        scope,
                        work,
                        fileKeysUsable,
                        afterClose = { keyMove.run() },
                    )
                }
            },
        )
    }

    /** Every item, and the search. */
    val items: ItemsViewModel = provider[ItemsViewModel::class.java]

    /** The list of places, with the dialog for **New place** and **Rename**. */
    val places: PlacesViewModel = provider[PlacesViewModel::class.java]

    /** The open place, with the question of **Delete place**. */
    val place: PlaceViewModel = provider[PlaceViewModel::class.java]

    /** The item form, a bottom sheet, and its photo view. */
    val form: ItemFormViewModel = provider[ItemFormViewModel::class.java]

    /** Settings: the section Photos. */
    val settings: SettingsViewModel = provider[SettingsViewModel::class.java]

    /** What Settings shows about the keys: the rows "Recovery key" and "App lock", and the note of "Backup". */
    val keys: KeysViewModel = provider[KeysViewModel::class.java]

    /**
     * Backup and restore, and the way on once the recovery key is there. It
     * has a factory of its own, because it reads the keys through [keys], so
     * that the rows follow.
     */
    val backup: BackupViewModel =
        ViewModelProvider(owner, viewModelFactory { initializer { BackupViewModel(services.backups, keys::read) } })[BackupViewModel::class.java]

    /** The one snackbar of Shelf. */
    val snackbars: ShelfSnackbars = services.snackbars

    /** The streams of the photos, which say when sync or a restore moved one in. */
    internal val reader: StreamReader = services.reader

    /** The images of the photos, decoded in memory. */
    internal val images: PhotoImages = services.images

    /** True while Shelf is on the screen and its gate is open: only then are photos decoded. */
    internal val fileKeysUsable: Flow<Boolean> = services.fileKeysUsable

    /**
     * The keys may have changed while Shelf was away, as on a screen of
     * `core/security`. So Settings reads them again, the move of the file
     * keys goes on, and the form reads the states of its photos again. The
     * activity calls it each time it comes to the front.
     */
    fun check() {
        keys.refresh()
        form.checkPhotos()
    }

    /**
     * Shelf leaves the screen: a snackbar with **Undo** goes, and its Undo
     * ends (docs/apps/shelf/spec.md, "Deleting and the wipe", point 3). The
     * activity calls it when it stops, but not for a turn of the phone.
     */
    fun leftScreen() {
        snackbars.endUndo()
    }
}
