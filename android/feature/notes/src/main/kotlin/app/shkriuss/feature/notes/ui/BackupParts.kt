package app.shkriuss.feature.notes.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import app.shkriuss.core.backup.BackupFileWords
import app.shkriuss.core.backup.BackupSectionContent
import app.shkriuss.core.backup.BackupWords
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.SecuritySectionContent
import app.shkriuss.feature.notes.R

/** The words of Notes in the dialogs of a backup and a restore, which `core/backup` draws. */
internal val NotesBackupWords: BackupWords = BackupWords(
    appName = R.string.notes_app_name,
    counted = R.plurals.notes_note_count,
    notWiped = R.string.notes_backup_not_wiped_text,
    files = BackupFileWords(
        counted = R.plurals.notes_file_count,
        checking = R.string.notes_backup_checking_files,
        leftOut = R.plurals.notes_backup_left_out,
        stillMoving = R.string.notes_backup_files_moving_text,
        notMovedIn = R.string.notes_restored_files_left_text,
    ),
)

/**
 * The sections "Backup" ([BackupSectionContent]) and "Security"
 * ([SecuritySectionContent]) of Settings (docs/apps/water/spec.md,
 * "Settings screen", as docs/apps/notes/spec.md, "As in Water and Tasks",
 * says), with [between] them, the section "Sync". Nothing of them shows
 * until the keys were read once, so no row says "Not set up" for a moment
 * in an app that has its recovery key. While the recovery key cannot be
 * read, its row says that, and everything else shows.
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
