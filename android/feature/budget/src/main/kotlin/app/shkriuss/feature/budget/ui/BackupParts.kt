package app.shkriuss.feature.budget.ui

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
import app.shkriuss.feature.budget.AppLockLine
import app.shkriuss.feature.budget.KeysNow
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.RecoveryKeyLine

/** The words of Budget in the dialogs of a backup and a restore, which `core/backup` draws. */
internal val BudgetBackupWords: BackupWords = BackupWords(
    appName = R.string.budget_app_name,
    counted = R.plurals.budget_entry_count,
    notWiped = R.string.budget_backup_not_wiped_text,
    files = null,
)

/**
 * The sections "Backup" ([BackupSectionContent]) and "Security" of Settings
 * (docs/apps/water/spec.md, "Settings screen", as
 * docs/apps/budget/spec.md, "As in Water, Tasks and Notes", says), with
 * [between] them, the section "Sync". Nothing of them shows until the
 * keys were read once, so no row says "Not set up" for a moment in an app
 * that has its recovery key.
 *
 * - **Make a backup**, **Restore a backup** and **App lock** need the
 *   recovery key. Each starts [firstNeed] with what it is for: with the
 *   key there, Budget goes on at once; without it, the dialog of ADR 0035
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

    ShkSectionHeader(stringResource(R.string.budget_section_security))
    ShkSettingRow(
        name = stringResource(R.string.budget_recovery_key),
        value = stringResource(
            when (keys.recoveryKey) {
                RecoveryKeyLine.NOT_SET_UP -> R.string.budget_recovery_key_not_set_up
                RecoveryKeyLine.UNFINISHED -> R.string.budget_recovery_key_unfinished
                RecoveryKeyLine.SET_UP -> R.string.budget_recovery_key_set_up
            },
        ),
        onClick = { context.startActivity(SecurityScreens.securityIntent(context)) },
    )
    ShkSettingRow(
        name = stringResource(R.string.budget_app_lock),
        value = stringResource(
            when (keys.appLock) {
                AppLockLine.OFF -> R.string.budget_app_lock_off
                AppLockLine.ON -> R.string.budget_app_lock_on
                AppLockLine.NEEDS_REPAIR -> R.string.budget_app_lock_needs_repair
            },
        ),
        onClick = { firstNeed.start(RecoveryKeyNeed.APP_LOCK) },
    )
}
