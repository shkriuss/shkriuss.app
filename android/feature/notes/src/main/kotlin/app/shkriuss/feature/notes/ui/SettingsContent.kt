package app.shkriuss.feature.notes.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.security.DamagedFileSection
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.sync.SyncSectionContent
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.notes.FilesLine
import app.shkriuss.feature.notes.KeysViewModel
import app.shkriuss.feature.notes.NoteLimits
import app.shkriuss.feature.notes.R
import app.shkriuss.feature.notes.SettingsViewModel

/**
 * Settings (docs/apps/notes/spec.md, "Settings"): one column of items
 * under section headers, as in Tasks. **Files** comes first, with one line
 * that is not a button, "12 files, 120 MB of 1 GB" or "No files"; when the
 * files cannot be counted, `ShkErrorState` "Could not open your notes." in
 * its place, so the rest of Settings stays within reach. Then Backup,
 * Sync ([SyncSectionContent] of `core/sync-client`) and Security
 * ([BackupAndSecuritySections]), whose rows start [firstNeed], and About,
 * with [versionName], the version name of the installed app, such as
 * `1.0.0`, and Licences, which [onLicences] opens.
 */
@Composable
internal fun SettingsContent(
    databaseFile: DatabaseFile,
    model: SettingsViewModel,
    keysModel: KeysViewModel,
    sync: SyncSectionViewModel,
    firstNeed: RecoveryKeyFirstNeedState,
    versionName: String,
    snackbar: ShkSnackbarHostState,
    onLicences: () -> Unit,
) {
    val files by model.files.collectAsState()
    val keys by keysModel.state.collectAsState()
    val syncSection by sync.state.collectAsState()
    val format = rememberNotesFormat()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.notes_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        DamagedFileSection(databaseFile, NotesDamagedFile)
        ShkSectionHeader(stringResource(R.string.notes_section_files))
        when (val line = files) {
            FilesLine.Loading -> Unit
            // In the section only: Security with the recovery key, and About, stay within reach.
            FilesLine.Failed -> ShkErrorState(title = stringResource(R.string.notes_could_not_open))
            is FilesLine.Counted -> {
                val totals = line.totals
                val words = if (totals.count == 0) {
                    stringResource(R.string.notes_no_files)
                } else {
                    stringResource(
                        R.string.notes_files_line,
                        pluralStringResource(R.plurals.notes_file_count, totals.count, format.number(totals.count)),
                        format.size(totals.bytes),
                        format.size(NoteLimits.MOST_ALL_FILE_BYTES),
                    )
                }
                ShkListItem(headline = words)
            }
        }
        // The three sections show together, so that none comes in above a row a finger is on.
        if (syncSection.loaded) {
            BackupAndSecuritySections(keys, firstNeed) {
                SyncSectionContent(syncSection, sync, firstNeed, stringResource(R.string.notes_app_name))
            }
        }

        ShkSectionHeader(stringResource(R.string.notes_section_about))
        ShkListItem(headline = stringResource(R.string.notes_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}
