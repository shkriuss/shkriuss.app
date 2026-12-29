package app.shkriuss.core.backup

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.RecoveryKeyNeed

/** The note at the top of the section "Backup", while the app has no recovery key (docs/apps/water/spec.md, "What Settings shows before it"). */
enum class BackupNote {
    /** The app has no recovery key: the user sets it up with the first backup. */
    NO_RECOVERY_KEY,

    /** A setup of the recovery key stopped half way. */
    SETUP_NOT_FINISHED,
}

/**
 * The section "Backup" of an app's Settings (docs/apps/water/spec.md,
 * "Settings screen"), the same in every app that uses [BackupFlow]:
 * [note], if the app has no recovery key yet, and the rows **Make a
 * backup** and **Restore a backup**.
 *
 * Both need the recovery key. Each starts [firstNeed] with what it is for:
 * with the key there, [BackupFlow] goes on at once; without it, the dialog
 * of ADR 0035 shows first. The rows stay enabled either way.
 *
 * The app draws the section only once it has read its keys. Otherwise the
 * note could show for a moment in an app that has its recovery key.
 */
@Composable
fun ColumnScope.BackupSectionContent(note: BackupNote?, firstNeed: RecoveryKeyFirstNeedState) {
    ShkSectionHeader(stringResource(R.string.backup_section))
    if (note != null) {
        // Text, not a button.
        ShkText(
            text = stringResource(
                when (note) {
                    BackupNote.NO_RECOVERY_KEY -> R.string.backup_note_no_key
                    BackupNote.SETUP_NOT_FINISHED -> R.string.backup_note_unfinished
                },
            ),
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.padding(bottom = ShkSpacing.Small),
        )
    }
    ShkListItem(headline = stringResource(R.string.backup_make_backup), onClick = { firstNeed.start(RecoveryKeyNeed.BACKUP) })
    ShkListItem(headline = stringResource(R.string.backup_restore_backup), onClick = { firstNeed.start(RecoveryKeyNeed.RESTORE) })
}
