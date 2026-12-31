package app.shkriuss.feature.tasks.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.security.DamagedFileSection
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.sync.SyncSectionContent
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.tasks.R

/**
 * Settings (docs/apps/tasks/spec.md, "As in Water and Reminders",
 * Settings screen): one column of items under section headers. Tasks has
 * no settings of its own. It shows only Backup, Sync
 * ([SyncSectionContent] of `core/sync-client`) and Security
 * ([BackupAndSecuritySections]), whose rows start [firstNeed], and About,
 * with [versionName], the version name of the installed app, such as
 * `1.0.0`, and Licences, which [onLicences] opens.
 */
@Composable
internal fun SettingsContent(
    databaseFile: DatabaseFile,
    keys: KeysViewModel,
    sync: SyncSectionViewModel,
    firstNeed: RecoveryKeyFirstNeedState,
    versionName: String,
    onLicences: () -> Unit,
) {
    val keysNow by keys.state.collectAsState()
    val syncSection by sync.state.collectAsState()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.tasks_settings)) }, scrollable = true) {
        DamagedFileSection(databaseFile, TasksDamagedFile)
        // The three sections show together, so that none comes in above a row a finger is on.
        if (syncSection.loaded) {
            BackupAndSecuritySections(keysNow, firstNeed) {
                SyncSectionContent(syncSection, sync, firstNeed, stringResource(R.string.tasks_app_name))
            }
        }

        ShkSectionHeader(stringResource(R.string.tasks_section_about))
        ShkListItem(headline = stringResource(R.string.tasks_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}
