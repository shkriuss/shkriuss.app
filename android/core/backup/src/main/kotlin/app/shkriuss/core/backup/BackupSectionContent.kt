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
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed

/**
 * The section "Backup" of an app's Settings (docs/apps/water/spec.md,
 * "Settings screen"), the same in every app that uses [BackupFlow]: a
 * note, while [recoveryKey] says that the app has no recovery key or that
 * its setup stopped half way, and the rows **Make a backup** and **Restore
 * a backup**.
 *
 * Both need the recovery key. Each starts [firstNeed] with what it is for:
 * with the key there, [BackupFlow] goes on at once; without it, the dialog
 * of ADR 0035 shows first. The rows stay enabled either way.
 *
 * The app draws the section only once it has read its keys. Otherwise the
 * note could show for a moment in an app that has its recovery key.
 *
 * [start] is what a tap on a row does. An app that can be busy with its
 * files then says so instead of starting [firstNeed].
 */
@Composable
fun ColumnScope.BackupSectionContent(
    recoveryKey: RecoveryKeyLine,
    firstNeed: RecoveryKeyFirstNeedState,
    start: (RecoveryKeyNeed) -> Unit = firstNeed::start,
) {
    ShkSectionHeader(stringResource(R.string.backup_section))
    val note = when (recoveryKey) {
        RecoveryKeyLine.NOT_SET_UP -> R.string.backup_note_no_key
        RecoveryKeyLine.UNFINISHED -> R.string.backup_note_unfinished
        RecoveryKeyLine.SET_UP, RecoveryKeyLine.NOT_READ -> null
    }
    if (note != null) {
        // Text, not a button.
        ShkText(
            text = stringResource(note),
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.padding(bottom = ShkSpacing.Small),
        )
    }
    ShkListItem(headline = stringResource(R.string.backup_make_backup), onClick = { start(RecoveryKeyNeed.BACKUP) })
    ShkListItem(headline = stringResource(R.string.backup_restore_backup), onClick = { start(RecoveryKeyNeed.RESTORE) })
}
