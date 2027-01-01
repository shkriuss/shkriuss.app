package app.shkriuss.core.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkProgressDialog
import app.shkriuss.core.security.RecoveryKeyFirstNeed
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.security.SecurityScreens

/**
 * Everything of a backup and a restore that is not a row of Settings
 * (docs/apps/water/spec.md, "Backup and restore screens" and "The recovery
 * key when first needed"), the same in every app: the first-need dialog of
 * `core/security`, the two screens of Android's file picker, and the
 * dialogs, in which the app names itself with [words].
 *
 * An app draws it once, inside the app lock's gate and after its
 * destinations, so that it does not depend on the destination that shows:
 *
 * ```kotlin
 * BackupFlow(models.backup, firstNeed, WaterBackupWords, goOnWithSync = models.sync::keysAreThere)
 * ```
 *
 * [firstNeed] is the one that the rows of Settings start. Once the
 * recovery key is there, [model] goes on with a backup, a restore or the
 * app lock. [goOnWithSync] is the way on for sync, and turns it on
 * (`SyncSectionViewModel.keysAreThere`). It comes from the app, because
 * `core/sync-client` is built on this module, and it has no default: in an
 * app that forgot it, the switch for sync would never turn sync on.
 * An app that must first read its keys again for sync does so in it.
 *
 * In an app that stores files, a backup or a restore can take a while:
 * its dialogs show the percent, and the screen stays on until it ends.
 *
 * The result of a picker only tells the ViewModel. It can arrive while
 * the app is locked: the work then goes on and shows nothing until the
 * system prompt. Only the look at the files of an app that stores some may
 * wait for it ([BackupFiles.Stored.lookAtFiles]).
 *
 * The dialog belongs to the app, not to this screen. If Android ends the
 * screen, as when the user taps a reminder, the work goes on and the next
 * screen shows its dialog. If Android stops the app, the next start says
 * that the work was not finished.
 */
@Composable
fun BackupFlow(model: BackupViewModel, firstNeed: RecoveryKeyFirstNeedState, words: BackupWords, goOnWithSync: () -> Unit) {
    val screen by model.state.collectAsState()
    val context = LocalContext.current
    val newDocument = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.write(BackupDocuments.uriOf(result.resultCode, result.data, context))
    }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.look(BackupDocuments.uriOf(result.resultCode, result.data, context))
    }

    // With the recovery key there, the app goes on with what the user started, without another tap.
    RecoveryKeyFirstNeed(firstNeed, onReady = { need -> if (need == RecoveryKeyNeed.SYNC) goOnWithSync() else model.goOn(need) })
    val open = screen.open
    LaunchedEffect(open) {
        when (open) {
            null -> return@LaunchedEffect
            is BackupOpen.NewDocument -> newDocument.launch(BackupDocuments.createIntent(open.name))
            BackupOpen.Document -> document.launch(BackupDocuments.openIntent())
            BackupOpen.AppLock -> context.startActivity(SecurityScreens.appLockIntent(context))
        }
        model.opened()
    }

    if (words.files != null && screen.step is BackupStep.Working) KeepScreenOn()
    BackupDialog(screen.step, words, onRestore = model::restore, onClose = model::close)
}

/** Keeps the screen on while it is drawn. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * The dialog of [step]: the progress while the app works, the question
 * before a restore, or how it ended. [onRestore] is **Restore** at the
 * question. [onClose] is every other way out of a dialog; while the app
 * works there is none.
 */
@Composable
internal fun BackupDialog(step: BackupStep?, words: BackupWords, onRestore: () -> Unit, onClose: () -> Unit) {
    when (step) {
        null -> Unit
        is BackupStep.Working -> Progress(step, words)
        is BackupStep.Question -> RestoreQuestion(step, words, onRestore, onClose)
        else -> {
            val (title, text) = wordsOf(step, words)
            ShkDialog(
                title = title,
                text = text,
                confirmAction = ShkDialogAction(text = stringResource(R.string.backup_ok), onClick = {}),
                onDismissRequest = onClose,
            )
        }
    }
}

/** A dialog with no button: what the app does, and a bar with the percent, or a circle while that is not known. */
@Composable
private fun Progress(step: BackupStep.Working, words: BackupWords) {
    val doing = when (step) {
        // An app that stores no files never gets here, and names nothing for it.
        is BackupStep.CheckingFiles -> words.files?.checking ?: R.string.backup_writing
        is BackupStep.Writing -> R.string.backup_writing
        is BackupStep.Checking -> R.string.backup_checking
        is BackupStep.Restoring -> R.string.backup_restoring
    }
    ShkProgressDialog(stringResource(doing), fraction = step.percent?.let { it / PERCENT })
}

/**
 * "Restore this backup?", with when the backup was made and what it holds:
 * how many records, and how many files in an app that stores some.
 * **Restore** restores it; **Cancel** changes nothing.
 */
@Composable
private fun RestoreQuestion(question: BackupStep.Question, words: BackupWords, onRestore: () -> Unit, onClose: () -> Unit) {
    val format = rememberBackupWordsFormat()
    ShkDialog(
        title = stringResource(R.string.backup_restore_question_title),
        text = stringResource(
            R.string.backup_restore_question_text,
            format.madeAt(question.madeAt),
            format.holds(words, question.count, question.backup.files),
        ),
        // The dialog stays until the ViewModel shows the next one: "Restoring the backup".
        confirmAction = ShkDialogAction(text = stringResource(R.string.backup_restore), onClick = onRestore, closesDialog = false),
        dismissAction = ShkDialogAction(text = stringResource(R.string.backup_cancel), onClick = {}),
        onDismissRequest = onClose,
    )
}

/** The title and the text of the dialog that says how a backup or a restore ended. */
@Composable
private fun wordsOf(step: BackupStep, words: BackupWords): Pair<String, String> {
    val app = stringResource(words.appName)
    val format = rememberBackupWordsFormat()
    return when (step) {
        is BackupStep.Written -> stringResource(R.string.backup_written_title) to
            format.withLeftOut(stringResource(R.string.backup_written_text, format.holds(words, step.count, step.files)), words, step.leftOut)
        BackupStep.WrittenNotUsable -> titleAndText(R.string.backup_not_usable_title, R.string.backup_not_usable_text, app)
        is BackupStep.WrittenNotChecked -> stringResource(R.string.backup_not_checked_title) to
            format.withLeftOut(stringResource(R.string.backup_not_checked_text, app), words, step.leftOut)
        BackupStep.NotWritten -> titleAndText(R.string.backup_not_written_title, R.string.backup_not_written_text, app)
        BackupStep.NotFinished -> titleAndText(R.string.backup_not_finished_title, R.string.backup_not_finished_text, app)
        // The title of a backup that was not written, with the app's words for why.
        BackupStep.NotWiped -> titleAndText(R.string.backup_not_written_title, words.notWiped ?: R.string.backup_not_written_text, app)
        BackupStep.NoKeys -> titleAndText(R.string.backup_no_keys_title, R.string.backup_no_keys_text, app)
        // The title of a backup without usable keys, with the app's words for what to do.
        BackupStep.FilesStillMoving -> titleAndText(R.string.backup_no_keys_title, words.files?.stillMoving ?: R.string.backup_no_keys_text, app)
        BackupStep.Restored -> titleAndText(R.string.backup_restored_title, R.string.backup_restored_text, app)
        BackupStep.RestoredFilesLeft -> stringResource(R.string.backup_restored_title) to restoredFilesLeft(words)
        BackupStep.RestoreNotFinished -> titleAndText(R.string.backup_restore_not_finished_title, R.string.backup_restore_not_finished_text, app)
        is BackupStep.Refused -> wordsOf(step.answer, app)
        BackupStep.NotRead -> titleAndText(R.string.backup_not_read_title, R.string.backup_not_read_text, app)
        BackupStep.NoRoom -> titleAndText(R.string.backup_no_room_title, R.string.backup_no_room_text, app)
        BackupStep.Unreadable -> titleAndText(R.string.backup_unreadable_title, R.string.backup_unreadable_text, app)
        // These have dialogs of their own.
        is BackupStep.Working, is BackupStep.Question -> "" to ""
    }
}

/** The text of a restore that ended, and after it that some files did not come in. */
@Composable
private fun restoredFilesLeft(words: BackupWords): String {
    val restored = stringResource(R.string.backup_restored_text)
    val left = words.files?.notMovedIn ?: return restored
    return stringResource(R.string.backup_two_sentences, restored, stringResource(left))
}

/** The words for a file that [app] does not take, as docs/user/backup.md names each answer. */
@Composable
private fun wordsOf(answer: BackupAnswer, app: String): Pair<String, String> = when (answer) {
    BackupAnswer.NotABackup -> titleAndText(R.string.backup_refused_not_a_backup_title, R.string.backup_refused_not_a_backup_text, app)
    BackupAnswer.NewerVersion -> titleAndText(R.string.backup_refused_newer_title, R.string.backup_refused_newer_text, app)
    is BackupAnswer.OtherApp -> stringResource(R.string.backup_refused_other_app_title) to
        stringResource(R.string.backup_refused_other_app_text, app, answer.appName)
    is BackupAnswer.OtherRecoveryKey -> stringResource(R.string.backup_refused_other_key_title) to
        stringResource(R.string.backup_refused_other_key_text, app, answer.keyId.toString())
    BackupAnswer.NoKeysNow -> titleAndText(R.string.backup_refused_no_keys_title, R.string.backup_refused_no_keys_text, app)
    BackupAnswer.Damaged -> titleAndText(R.string.backup_refused_damaged_title, R.string.backup_refused_damaged_text, app)
}

/** The words of a dialog. Both get the name [app], also where they do not name it. */
@Composable
private fun titleAndText(@StringRes title: Int, @StringRes text: Int, app: String): Pair<String, String> =
    stringResource(title, app) to stringResource(text, app)

private const val PERCENT = 100f
