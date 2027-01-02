package app.shkriuss.core.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.security.RecoveryKeyNeed
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
 * The work belongs to the app, not to this ViewModel: [backups] runs one
 * backup or restore at a time ([RunningBackup]). So it goes on when the app
 * leaves the screen, and also when Android ends the screen for good, as
 * when the user taps a reminder. The next screen then shows the same
 * dialog. Only the look at the files of an app that stores some may wait
 * until the app is back ([BackupFiles.Stored.lookAtFiles]).
 *
 * [readKeys] is the app's: it reads the keys again for what Settings shows
 * about them, as each time the app's screen starts, and first ends a
 * pending move of the file keys ([BackupRunner.finishPendingFileKeyMove]),
 * or goes on with it ([BackupFiles.Stored.moveFileKeys]). While one is
 * pending, no backup is made. So it returns only once the read has ended,
 * and never just starts one: the next screen opens when it returns. Keys
 * that cannot be read now must not stop it: it returns, and leaves what
 * Settings shows. It runs in the ViewModel's scope, in [work].
 */
class BackupViewModel(
    private val backups: BackupRunner,
    private val readKeys: suspend () -> Unit,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val running = backups.running
    private val open = MutableStateFlow<BackupOpen?>(null)

    /** The one state of the dialogs, which are the app's, and of the screen to open, which is this screen's. */
    val state: StateFlow<BackupScreen> = ScreenState(running.step, open)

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
            open.value = when (need) {
                RecoveryKeyNeed.BACKUP -> BackupOpen.NewDocument(backups.suggestedName())
                RecoveryKeyNeed.RESTORE -> BackupOpen.Document
                RecoveryKeyNeed.APP_LOCK -> BackupOpen.AppLock
                RecoveryKeyNeed.SYNC -> return@launch
            }
        }
    }

    /** The screen has opened what [BackupScreen.open] asked for. A new [goOn] may follow. */
    fun opened() {
        goingOn = false
        open.value = null
    }

    /**
     * The user picked the place [to] for a new backup, or left the picker
     * (null). The backup is written, and then the file is read again and
     * checked. In an app that stores files, they are looked at first. While
     * a dialog shows, nothing begins.
     */
    fun write(to: Uri?) {
        if (to != null) running.write(to)
    }

    /**
     * The user picked the file [from] to restore, or left the picker
     * (null). The whole file is checked first. A good one gives the
     * question "Restore this backup?". While a dialog shows, nothing
     * begins.
     */
    fun look(from: Uri?) {
        if (from != null) running.look(from)
    }

    /**
     * **Restore** at the question: the picked file is restored, if it
     * still holds the backup the question shows. If it holds another one
     * by now, the question shows again, with what it holds now.
     */
    fun restore() = running.restore()

    /** True in an app with large files ([LargeFiles]), whose dialogs say a little more. */
    internal val hasLargeFiles: Boolean get() = backups.hasLargeFiles

    /**
     * **Stop** in the dialog of a backup or a restore. The dialog says at
     * once how it ended, also while the storage app does not answer. If it
     * cannot be stopped any more, nothing happens.
     */
    fun stop() = running.stop()

    /** **OK** in a dialog that ended, or **Cancel** at the question: the dialog closes. Nothing else changes. */
    fun close() = running.close()

    /**
     * Returns once no dialog of a backup or a restore shows, at once if
     * none does. An app waits for it before it looks up and opens what the
     * user tapped in a notification:
     *
     * ```kotlin
     * LaunchedEffect(Unit) {
     *     models.backup.untilNoDialogShows()
     *     models.notifications.showing()
     * }
     * ```
     *
     * That tap ends the screen of a running backup, and the next one shows
     * its dialog. A form that opened then would lie over the dialog, and
     * the user could delete what the backup is reading, with the **Undo**
     * out of reach under the dialog.
     *
     * Right after a start of the app, it also waits until the app knows
     * whether it has to say how the last backup or restore ended
     * ([BackupRunner.start]).
     */
    suspend fun untilNoDialogShows() = running.untilNoDialogShows()
}

/**
 * [step] of the app and [open] of one screen as the one state of that
 * screen. A flow that copies them would be a moment late: right after a tap
 * the state would still be the one before it.
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class ScreenState(private val step: StateFlow<BackupStep?>, private val open: StateFlow<BackupOpen?>) : StateFlow<BackupScreen> {
    override val value: BackupScreen get() = BackupScreen(step.value, open.value)

    override val replayCache: List<BackupScreen> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<BackupScreen>): Nothing {
        combine(step, open, ::BackupScreen).distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}
