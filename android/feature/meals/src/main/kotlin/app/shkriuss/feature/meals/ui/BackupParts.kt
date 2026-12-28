package app.shkriuss.feature.meals.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.backup.BackupDocuments
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkProgressDialog
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.RecoveryKeyFirstNeed
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.security.SecurityScreens
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.meals.AppLockLine
import app.shkriuss.feature.meals.BackupOpen
import app.shkriuss.feature.meals.BackupRefusal
import app.shkriuss.feature.meals.BackupScreen
import app.shkriuss.feature.meals.BackupStep
import app.shkriuss.feature.meals.BackupViewModel
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.RecoveryKeyLine
import app.shkriuss.feature.meals.isWorking

/**
 * The sections "Backup" and "Security" of Settings
 * (docs/apps/water/spec.md, "Settings screen", as
 * docs/apps/meals/spec.md, "As in Water, Tasks and Notes", says), with
 * [between] them, the section "Sync". Nothing of them shows until Meals
 * looked at its keys once, so no row says "Not set up" for a moment in an
 * app that has its recovery key. While the recovery key cannot be read,
 * its row says that, and everything else shows.
 *
 * - **Make a backup**, **Restore a backup** and **App lock** need the
 *   recovery key. Each starts [firstNeed] with what it is for: with the
 *   key there, Meals goes on at once; without it, the dialog of ADR 0035
 *   shows first. The two backup rows stay enabled either way.
 * - **Recovery key** always opens the security screen of `core/security`.
 */
@Composable
internal fun ColumnScope.BackupAndSecuritySections(
    screen: BackupScreen,
    firstNeed: RecoveryKeyFirstNeedState,
    /** What shows between the two: the section "Sync". */
    between: @Composable ColumnScope.() -> Unit = {},
) {
    if (!screen.loaded) return
    val context = LocalContext.current

    ShkSectionHeader(stringResource(R.string.meals_section_backup))
    // A note, not a button, and only while the app has no recovery key (Water's spec, "What Settings shows before it").
    val note = when (screen.recoveryKey) {
        RecoveryKeyLine.NOT_SET_UP -> R.string.meals_backup_note_no_key
        RecoveryKeyLine.UNFINISHED -> R.string.meals_backup_note_unfinished
        RecoveryKeyLine.SET_UP, null -> null
    }
    if (note != null) {
        ShkText(text = stringResource(note), color = ShkTheme.colors.textSecondary, modifier = Modifier.padding(bottom = ShkSpacing.Small))
    }
    ShkListItem(headline = stringResource(R.string.meals_make_backup), onClick = { firstNeed.start(RecoveryKeyNeed.BACKUP) })
    ShkListItem(headline = stringResource(R.string.meals_restore_backup), onClick = { firstNeed.start(RecoveryKeyNeed.RESTORE) })

    between()

    ShkSectionHeader(stringResource(R.string.meals_section_security))
    SettingItem(
        name = stringResource(R.string.meals_recovery_key),
        value = stringResource(
            when (screen.recoveryKey) {
                RecoveryKeyLine.NOT_SET_UP -> R.string.meals_recovery_key_not_set_up
                RecoveryKeyLine.UNFINISHED -> R.string.meals_recovery_key_unfinished
                RecoveryKeyLine.SET_UP -> R.string.meals_recovery_key_set_up
                null -> R.string.meals_recovery_key_not_read
            },
        ),
        onClick = { context.startActivity(SecurityScreens.securityIntent(context)) },
    )
    SettingItem(
        name = stringResource(R.string.meals_app_lock),
        value = stringResource(
            when (screen.appLock) {
                AppLockLine.OFF -> R.string.meals_app_lock_off
                AppLockLine.ON -> R.string.meals_app_lock_on
                AppLockLine.NEEDS_REPAIR -> R.string.meals_app_lock_needs_repair
            },
        ),
        onClick = { firstNeed.start(RecoveryKeyNeed.APP_LOCK) },
    )
}

/** One setting: its [name], and its [value] under it. TalkBack reads both: "Recovery key, Not set up". */
@Composable
private fun SettingItem(name: String, value: String, onClick: () -> Unit) {
    val spoken = stringResource(R.string.meals_field_spoken, name, value)
    ShkListItem(
        headline = name,
        supportingText = value,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/**
 * Everything of a backup and a restore that is not a row of Settings
 * (docs/apps/water/spec.md, "Backup and restore screens" and "The recovery
 * key when first needed", and docs/apps/notes/spec.md, "Writing", which
 * docs/apps/meals/spec.md follows): the first-need dialog of
 * `core/security`, the two screens of Android's file picker, and the
 * dialogs. The first-need dialog for sync goes on in [sync] instead.
 * `MealsScreens` draws it once, inside the app lock's gate, so it does
 * not depend on the destination that shows.
 *
 * While the look through the photos, a backup, its check or a restore
 * runs, its dialog shows a progress bar and the percent, or the circle
 * while the total is not known, and the screen stays on.
 *
 * The result of a picker only tells the ViewModel. It can arrive while
 * the app is locked: the work then goes on and shows nothing until the
 * system prompt. Only the look through the photos waits for it.
 */
@Composable
internal fun BackupFlow(model: BackupViewModel, sync: SyncSectionViewModel, firstNeed: RecoveryKeyFirstNeedState) {
    val screen by model.state.collectAsState()
    val context = LocalContext.current
    val newDocument = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.write(BackupDocuments.uriOf(result.resultCode, result.data, context))
    }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.look(BackupDocuments.uriOf(result.resultCode, result.data, context))
    }

    // With the recovery key there, Meals goes on with what the user started, without another tap.
    RecoveryKeyFirstNeed(firstNeed, onReady = { need -> if (need == RecoveryKeyNeed.SYNC) sync.keysAreThere() else model.goOn(need) })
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

    if (screen.step?.isWorking == true) KeepScreenOn()
    BackupDialog(screen.step, model)
}

/** Keeps the screen on while it is drawn: a backup of many photos takes a while (docs/apps/notes/spec.md, "Writing", point 5). */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** The dialog of [step]: the progress while Meals works, the question before a restore, or how it ended. */
@Composable
private fun BackupDialog(step: BackupStep?, model: BackupViewModel) {
    when (step) {
        null -> Unit
        is BackupStep.CheckingPhotos -> Progress(R.string.meals_backup_checking_photos, step.percent)
        is BackupStep.Writing -> Progress(R.string.meals_backup_writing, step.percent)
        is BackupStep.Checking -> Progress(R.string.meals_backup_checking, step.percent)
        is BackupStep.Restoring -> Progress(R.string.meals_backup_restoring, step.percent)
        is BackupStep.Question -> RestoreQuestion(step, model)
        else -> {
            val (title, text) = wordsOf(step)
            ShkDialog(
                title = title,
                text = text,
                confirmAction = ShkDialogAction(text = stringResource(R.string.meals_ok), onClick = {}),
                onDismissRequest = model::close,
            )
        }
    }
}

/** A dialog with no button: the words, and a bar at [percent] with the percent under it, or the circle while it is null. */
@Composable
private fun Progress(words: Int, percent: Int?) {
    ShkProgressDialog(stringResource(words), fraction = percent?.let { it / PERCENT })
}

/**
 * "Restore this backup?", with when the backup was made and how many
 * meals and photos it holds. **Restore** restores it; **Cancel** changes
 * nothing.
 */
@Composable
private fun RestoreQuestion(question: BackupStep.Question, model: BackupViewModel) {
    val format = rememberMealsFormat()
    ShkDialog(
        title = stringResource(R.string.meals_restore_question_title),
        text = stringResource(
            R.string.meals_restore_question_text,
            format.madeAt(question.madeAt),
            mealsText(question.meals, format),
            photosText(question.photos, format),
        ),
        // The dialog stays until the ViewModel shows the next one: "Restoring the backup".
        confirmAction = ShkDialogAction(text = stringResource(R.string.meals_restore), onClick = model::restore, closesDialog = false),
        dismissAction = ShkDialogAction(text = stringResource(R.string.meals_cancel), onClick = {}),
        onDismissRequest = model::close,
    )
}

/** The title and the text of the dialog that says how a backup or a restore ended. */
@Composable
private fun wordsOf(step: BackupStep): Pair<String, String> {
    val format = rememberMealsFormat()
    return when (step) {
        is BackupStep.Written -> stringResource(R.string.meals_backup_written_title) to withLeftOut(
            stringResource(R.string.meals_backup_written_text, mealsText(step.meals, format), photosText(step.photos, format)),
            step.leftOut,
            format,
        )
        BackupStep.WrittenNotUsable -> words(R.string.meals_backup_not_usable_title, R.string.meals_backup_not_usable_text)
        is BackupStep.WrittenNotChecked -> stringResource(R.string.meals_backup_not_checked_title) to
            withLeftOut(stringResource(R.string.meals_backup_not_checked_text), step.leftOut, format)
        BackupStep.NotWritten -> words(R.string.meals_backup_not_written_title, R.string.meals_backup_not_written_text)
        BackupStep.NotWiped -> words(R.string.meals_backup_not_written_title, R.string.meals_backup_not_wiped_text)
        BackupStep.NoKeys -> words(R.string.meals_backup_no_keys_title, R.string.meals_backup_no_keys_text)
        BackupStep.PhotosStillMoving -> words(R.string.meals_backup_no_keys_title, R.string.meals_backup_photos_moving_text)
        BackupStep.Restored -> words(R.string.meals_restored_title, R.string.meals_restored_text)
        BackupStep.RestoredPhotosLeft -> stringResource(R.string.meals_restored_title) to stringResource(
            R.string.meals_two_sentences,
            stringResource(R.string.meals_restored_text),
            stringResource(R.string.meals_restored_photos_left_text),
        )
        is BackupStep.Refused -> wordsOf(step.reason)
        BackupStep.NotRead -> words(R.string.meals_not_read_title, R.string.meals_not_read_text)
        BackupStep.NoRoom -> words(R.string.meals_no_room_title, R.string.meals_no_room_text)
        BackupStep.Unreadable -> words(R.string.meals_unreadable_title, R.string.meals_unreadable_text)
        // These five have dialogs of their own.
        is BackupStep.CheckingPhotos, is BackupStep.Writing, is BackupStep.Checking, is BackupStep.Restoring, is BackupStep.Question -> "" to ""
    }
}

/** [text], and after it, when [leftOut] is above 0, how many photos are not in the backup. */
@Composable
private fun withLeftOut(text: String, leftOut: Long, format: MealsFormat): String {
    if (leftOut <= 0) return text
    val notIn = pluralStringResource(R.plurals.meals_backup_left_out, quantityOf(leftOut), format.count(leftOut))
    return stringResource(R.string.meals_two_sentences, text, notIn)
}

/** "420 meals". */
@Composable
private fun mealsText(meals: Long, format: MealsFormat): String =
    pluralStringResource(R.plurals.meals_meal_count, quantityOf(meals), format.count(meals))

/** "310 photos". */
@Composable
private fun photosText(photos: Long, format: MealsFormat): String =
    pluralStringResource(R.plurals.meals_photo_count, quantityOf(photos), format.count(photos))

/** The words for a file Meals does not take, as docs/user/backup.md names each answer. */
@Composable
private fun wordsOf(reason: BackupRefusal): Pair<String, String> = when (reason) {
    BackupRefusal.NotABackup -> words(R.string.meals_refused_not_a_backup_title, R.string.meals_refused_not_a_backup_text)
    BackupRefusal.NewerVersion -> words(R.string.meals_refused_newer_title, R.string.meals_refused_newer_text)
    is BackupRefusal.OtherApp -> stringResource(R.string.meals_refused_other_app_title) to
        stringResource(R.string.meals_refused_other_app_text, reason.name)
    is BackupRefusal.OtherRecoveryKey -> stringResource(R.string.meals_refused_other_key_title) to
        stringResource(R.string.meals_refused_other_key_text, reason.shortName)
    BackupRefusal.NoKeys -> words(R.string.meals_refused_no_keys_title, R.string.meals_refused_no_keys_text)
    BackupRefusal.Damaged -> words(R.string.meals_refused_damaged_title, R.string.meals_refused_damaged_text)
}

@Composable
private fun words(title: Int, text: Int): Pair<String, String> = stringResource(title) to stringResource(text)

/** [count] as the quantity of a plural. A backup never holds more meals or photos than fit. */
private fun quantityOf(count: Long): Int = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

private const val PERCENT = 100f
