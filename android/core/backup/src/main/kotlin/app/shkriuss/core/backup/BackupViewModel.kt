package app.shkriuss.core.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.security.RecoveryKeyNeed
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A screen of Android or of `core/security` that the screen must open once, after the recovery key is there. */
sealed interface BackupOpen {
    /** Android's "create document" screen, with the suggested [name], such as `water-2026-11-13.shkbackup`. */
    data class NewDocument(val name: String) : BackupOpen

    /** Android's "open document" screen. */
    data object Document : BackupOpen

    /** The app lock screen of `core/security`. */
    data object AppLock : BackupOpen
}

/**
 * Where a backup or a restore stands (docs/apps/water/spec.md, "Backup and
 * restore screens"), and what the screen must open next.
 */
data class BackupScreen(
    /** The dialog of a backup or a restore that shows now, or null. */
    val step: BackupStep? = null,
    /** A screen to open once. The screen opens it and calls [BackupViewModel.opened]. */
    val open: BackupOpen? = null,
)

/**
 * The ViewModel of backup and restore, the same in every app that uses
 * [BackupRunner]. [BackupFlow] draws what it says.
 *
 * A backup, a restore and the app lock need the recovery key. Whether the
 * app has one is asked by the first-need dialog of `core/security`
 * (ADR 0035). Once the key is there it calls [goOn], and this ViewModel
 * asks the screen to open what the user started, through
 * [BackupScreen.open].
 *
 * The work runs in the ViewModel's scope, so it goes on when the app leaves
 * the screen. Only the look at the files of an app that stores some may
 * wait then ([BackupFiles.Stored.lookAtFiles]).
 *
 * [readKeys] is the app's: it reads the keys again for what Settings shows
 * about them, as each time the app's screen starts, and first ends a
 * pending move of the file keys ([BackupRunner.finishPendingFileKeyMove]),
 * or goes on with it ([BackupFiles.Stored.moveFileKeys]). While one is
 * pending, no backup is made. So it returns only once the read has ended,
 * and never just starts one: the next screen opens when it returns. Keys
 * that cannot be read now must not stop it: it returns, and leaves what
 * Settings shows.
 */
class BackupViewModel(
    private val backups: BackupRunner,
    private val readKeys: suspend () -> Unit,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val screen = MutableStateFlow(BackupScreen())

    /** The one state of the dialogs and of the screen to open. */
    val state: StateFlow<BackupScreen> = screen.asStateFlow()

    /** The file picked for a restore, between the question and the restore. It is never shown. */
    private var picked: Uri? = null

    /**
     * True from [goOn] until the screen has opened what it asked for
     * ([opened]). Read and written on the main thread only.
     */
    private var goingOn = false

    /**
     * The app has its keys from a recovery key, and the user started
     * [need]. The app goes on with it, without another tap (Water's spec,
     * "After the flow"): the "create document" screen, the "open document"
     * screen, or the app lock screen. Before that, the keys are read again,
     * which finishes a pending move of the file keys.
     *
     * Settings can be tapped while the keys are read. A second [goOn]
     * before the screen has opened the first is ignored, as a second start
     * of the first-need dialog is: so only one screen opens.
     */
    fun goOn(need: RecoveryKeyNeed) {
        // Sync goes on through a function of the app, which BackupFlow calls instead.
        if (need == RecoveryKeyNeed.SYNC || goingOn) return
        goingOn = true
        viewModelScope.launch(work) {
            readKeys()
            val next = when (need) {
                RecoveryKeyNeed.BACKUP -> BackupOpen.NewDocument(backups.suggestedName())
                RecoveryKeyNeed.RESTORE -> BackupOpen.Document
                RecoveryKeyNeed.APP_LOCK -> BackupOpen.AppLock
                RecoveryKeyNeed.SYNC -> return@launch
            }
            screen.update { it.copy(open = next) }
        }
    }

    /** The screen has opened what [BackupScreen.open] asked for. A new [goOn] may follow. */
    fun opened() {
        goingOn = false
        screen.update { it.copy(open = null) }
    }

    /**
     * The user picked the place [to] for a new backup, or left the picker
     * (null). The backup is written, and then the file is read again and
     * checked. In an app that stores files, they are looked at first.
     */
    fun write(to: Uri?) {
        if (to == null || screen.value.step != null) return
        show(backups.firstStep)
        viewModelScope.launch(work) {
            show(backups.write(to, ::show))
        }
    }

    /**
     * The user picked the file [from] to restore, or left the picker
     * (null). The whole file is checked first. A good one gives the
     * question "Restore this backup?".
     */
    fun look(from: Uri?) {
        if (from == null || screen.value.step != null) return
        show(BackupStep.Checking())
        viewModelScope.launch(work) {
            val found = backups.look(from, ::show)
            picked = if (found is BackupStep.Question) from else null
            show(found)
        }
    }

    /**
     * **Restore** at the question: the picked file is restored, if it
     * still holds the backup the question shows. If it holds another one
     * by now, the question shows again, with what it holds now.
     */
    fun restore() {
        val from = picked ?: return
        val question = screen.value.step as? BackupStep.Question ?: return
        picked = null
        show(BackupStep.Restoring())
        viewModelScope.launch(work) {
            val ended = backups.restore(from, question, ::show)
            if (ended is BackupStep.Question) picked = from
            show(ended)
        }
    }

    /** **OK** in a dialog that ended, or **Cancel** at the question: the dialog closes. Nothing else changes. */
    fun close() {
        if (screen.value.step is BackupStep.Working) return
        picked = null
        show(null)
    }

    /** Shows [step]. One that equals the step that shows, such as the same percent again, changes nothing. */
    private fun show(step: BackupStep?) {
        screen.update { it.copy(step = step) }
    }
}
