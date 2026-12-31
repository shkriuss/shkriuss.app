package app.shkriuss.feature.notes.ui

import android.database.SQLException
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.notes.NoteImages
import app.shkriuss.feature.notes.NoteViewModel
import app.shkriuss.feature.notes.NotesListViewModel
import app.shkriuss.feature.notes.NotesNow
import app.shkriuss.feature.notes.NotesServices
import app.shkriuss.feature.notes.NotesSnackbars
import app.shkriuss.feature.notes.OpenNoteViewModel
import app.shkriuss.feature.notes.SettingsViewModel

/**
 * The ViewModels of Notes' screens, made once for the activity [owner]
 * and kept while the phone is turned. Notes has no navigation library
 * (ADR 0003, point 2): the two destinations, the open note and its image
 * view are these ViewModels and the screen's saved state.
 */
class NotesModels(owner: ViewModelStoreOwner, services: NotesServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    private val provider = ViewModelProvider(
        owner,
        viewModelFactory {
            initializer { NotesListViewModel(services.repository, services.snackbars) }
            initializer {
                val repository = services.repository
                // An open note outlives this object when the phone is turned, so it holds the services' parts only.
                OpenNoteViewModel(
                    make = { noteId ->
                        NoteViewModel(
                            repository,
                            services.adds,
                            services.reader,
                            services.snackbars,
                            noteId,
                            services.scope,
                            fileKeysUsable = services.fileKeysUsable,
                            // An open note pokes the Sync app when it closes, not at each save.
                            poke = { services.sync.poke() },
                        )
                    },
                    giveUp = repository::giveUpNewNote,
                    saved = createSavedStateHandle(),
                    reserveNew = {
                        try {
                            repository.reserveNewNote()
                        } catch (_: SQLException) {
                            null
                        }
                    },
                    isStored = { noteId ->
                        try {
                            repository.findNote(noteId) != null
                        } catch (_: SQLException) {
                            // The note opens as it was, and shows that Notes cannot open the notes.
                            true
                        }
                    },
                )
            }
            initializer { SettingsViewModel(services.repository) }
            initializer { KeysViewModel(services.keys) }
            initializer { SyncSectionViewModel(services.sync) }
        },
    )

    /** The list, its search and **New note**. */
    val list: NotesListViewModel = provider[NotesListViewModel::class.java]

    /** The open note, and the image view in its place. */
    val open: OpenNoteViewModel = provider[OpenNoteViewModel::class.java]

    /** Settings: the section Files. */
    val settings: SettingsViewModel = provider[SettingsViewModel::class.java]

    /** What Settings shows about the keys: the rows "Recovery key" and "App lock", and the note of "Backup". */
    val keys: KeysViewModel = provider[KeysViewModel::class.java]

    // Backup has a factory of its own: it reads the keys through the ViewModel above, so that the rows follow.
    private val backupProvider = ViewModelProvider(
        owner,
        viewModelFactory { initializer { BackupViewModel(services.backups, keys::read) } },
    )

    /** Backup and restore, and the ways on after the recovery key was first needed. */
    val backup: BackupViewModel = backupProvider[BackupViewModel::class.java]

    /** The section "Sync" of Settings. */
    val sync: SyncSectionViewModel = provider[SyncSectionViewModel::class.java]

    /** The one snackbar of Notes. */
    val snackbars: NotesSnackbars = services.snackbars

    /** The images of files, decoded in memory. */
    val images: NoteImages = services.images

    /** The phone's clock for the screens. */
    val now: NotesNow = services.now

    /**
     * The clock is read again, so a last change shows in the phone's zone
     * and day now. On the way back from a screen of `core/security` the
     * keys may have changed: Settings reads them again, which lets the move
     * of the file keys go on, and the open note reads the states of its
     * files again. The section "Sync" asks the Sync app again: on the way
     * back from it, the phone may have joined a server. The activity calls
     * it each time it comes to the front.
     */
    fun check() {
        now.check()
        keys.refresh()
        sync.refresh()
        open.open.value?.model?.checkFilesAgain()
    }

    /**
     * Notes leaves the screen: the open note saves what is typed, and a
     * snackbar with **Undo** goes, so its Undo ends (docs/apps/notes/spec.md,
     * "Saving", point 1, and "Removing a file, and the wipe", point 2). The
     * activity calls it when it stops.
     */
    fun leftScreen() {
        open.leftScreen()
        snackbars.endUndo()
    }
}
