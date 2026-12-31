package app.shkriuss.feature.reminders.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import app.shkriuss.core.backup.BackupSectionContent
import app.shkriuss.core.backup.BackupWords
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.SecuritySectionContent
import app.shkriuss.feature.reminders.R

/** The words of Reminders in the dialogs of a backup and a restore, which `core/backup` draws. */
internal val RemindersBackupWords: BackupWords = BackupWords(
    appName = R.string.reminders_app_name,
    counted = R.plurals.reminders_reminder_count,
    files = null,
)

/**
 * The sections "Backup" ([BackupSectionContent]) and "Security"
 * ([SecuritySectionContent]) of Settings (docs/apps/water/spec.md,
 * "Settings screen", as docs/apps/reminders/spec.md, "As in Water", says),
 * with [between] them, the section "Sync". Nothing of them shows until the
 * keys were read once, so no row says "Not set up" for a moment in an app
 * that has its recovery key. While the recovery key cannot be read, its row
 * says that, and everything else shows.
 */
@Composable
internal fun ColumnScope.BackupAndSecuritySections(
    keys: KeysNow?,
    firstNeed: RecoveryKeyFirstNeedState,
    /** What shows between the two: the section "Sync". */
    between: @Composable ColumnScope.() -> Unit = {},
) {
    if (keys == null) return
    BackupSectionContent(keys.recoveryKey, firstNeed)
    between()
    SecuritySectionContent(keys, firstNeed)
}
