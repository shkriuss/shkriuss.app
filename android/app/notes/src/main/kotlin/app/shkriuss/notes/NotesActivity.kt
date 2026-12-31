package app.shkriuss.notes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.DataAppGate
import app.shkriuss.feature.notes.notesServices
import app.shkriuss.feature.notes.ui.NotesDamagedFile
import app.shkriuss.feature.notes.ui.NotesModels
import app.shkriuss.feature.notes.ui.NotesScreens

/**
 * The one activity of Notes (docs/apps/notes/spec.md, "As in Water and
 * Tasks", navigation). All of its content, with every dialog and menu, is
 * inside [DataAppGate], inside [ShkTheme]: while the app is locked,
 * nothing of it is drawn. `EveryScreenIsBehindTheAppLockTest` checks it.
 *
 * It tells `NotesServices` when it is on the screen, because a picked file
 * starts to be added only then. When it leaves the screen, the open note
 * saves what is typed and the **Undo** of a snackbar ends. Turning the
 * phone is not leaving the screen.
 *
 * Any app can start it, and it reads nothing of the intent that did.
 */
class NotesActivity : ComponentActivity() {
    private lateinit var models: NotesModels

    /**
     * What a ViewModel gets when it is made, without the extras of the
     * intent. AndroidX puts them where a `SavedStateHandle` starts from, so
     * another app could make Notes open a note, or close it with a value of
     * the wrong kind.
     */
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(super.defaultViewModelCreationExtras).also { it[DEFAULT_ARGS_KEY] = Bundle() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = NotesModels(this, notesServices)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                DataAppGate(notesServices.databaseFile, NotesDamagedFile) { NotesScreens(models, versionName) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        notesServices.onScreen(true)
        // A last change shows in the phone's day and zone now, also if the clock changed while Notes was away.
        models.check()
    }

    override fun onStop() {
        notesServices.onScreen(false)
        // Turning the phone, or another change of the window, stops the activity too, but Notes stays on the screen:
        // the open note stays open, and the Undo of a snackbar stays.
        if (!isChangingConfigurations) models.leftScreen()
        super.onStop()
    }
}
