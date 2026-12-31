package app.shkriuss.feature.reminders.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.backup.BackupNote
import app.shkriuss.core.backup.BackupSectionContent
import app.shkriuss.core.backup.BackupWords
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSettingRow
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.security.SecurityScreens
import app.shkriuss.feature.reminders.AppLockLine
import app.shkriuss.feature.reminders.KeysNow
import app.shkriuss.feature.reminders.R
import app.shkriuss.feature.reminders.RecoveryKeyLine

/** The words of Reminders in the dialogs of a backup and a restore, which `core/backup` draws. */
internal val RemindersBackupWords: BackupWords = BackupWords(
    appName = R.string.reminders_app_name,
    counted = R.plurals.reminders_reminder_count,
    files = null,
)

/**
 * The sections "Backup" ([BackupSectionContent]) and "Security" of Settings
 * (docs/apps/water/spec.md, "Settings screen", as
 * docs/apps/reminders/spec.md, "As in Water", says), with [between] them,
 * the section "Sync". Nothing of them shows until the keys were read once,
 * so no row says "Not set up" for a moment in an app that has its recovery
 * key.
 *
 * - **Make a backup**, **Restore a backup** and **App lock** need the
 *   recovery key. Each starts [firstNeed] with what it is for: with the
 *   key there, Reminders goes on at once; without it, the dialog of ADR 0035
 *   shows first. The two backup rows stay enabled either way.
 * - **Recovery key** always opens the security screen of `core/security`.
 */
@Composable
internal fun ColumnScope.BackupAndSecuritySections(
    keys: KeysNow?,
    firstNeed: RecoveryKeyFirstNeedState,
    /** What shows between the two: the section "Sync". */
    between: @Composable ColumnScope.() -> Unit = {},
) {
    if (keys == null) return
    val context = LocalContext.current

    BackupSectionContent(
        note = when (keys.recoveryKey) {
            RecoveryKeyLine.NOT_SET_UP -> BackupNote.NO_RECOVERY_KEY
            RecoveryKeyLine.UNFINISHED -> BackupNote.SETUP_NOT_FINISHED
            RecoveryKeyLine.SET_UP -> null
        },
        firstNeed = firstNeed,
    )

    between()

    ShkSectionHeader(stringResource(R.string.reminders_section_security))
    ShkSettingRow(
        name = stringResource(R.string.reminders_recovery_key),
        value = stringResource(
            when (keys.recoveryKey) {
                RecoveryKeyLine.NOT_SET_UP -> R.string.reminders_recovery_key_not_set_up
                RecoveryKeyLine.UNFINISHED -> R.string.reminders_recovery_key_unfinished
                RecoveryKeyLine.SET_UP -> R.string.reminders_recovery_key_set_up
            },
        ),
        onClick = { context.startActivity(SecurityScreens.securityIntent(context)) },
    )
    ShkSettingRow(
        name = stringResource(R.string.reminders_app_lock),
        value = stringResource(
            when (keys.appLock) {
                AppLockLine.OFF -> R.string.reminders_app_lock_off
                AppLockLine.ON -> R.string.reminders_app_lock_on
                AppLockLine.NEEDS_REPAIR -> R.string.reminders_app_lock_needs_repair
            },
        ),
        onClick = { firstNeed.start(RecoveryKeyNeed.APP_LOCK) },
    )
}
