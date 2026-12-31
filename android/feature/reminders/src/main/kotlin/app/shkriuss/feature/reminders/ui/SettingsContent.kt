package app.shkriuss.feature.reminders.ui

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
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.sync.SyncSectionContent
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.reminders.KeysViewModel
import app.shkriuss.feature.reminders.R

/**
 * Settings (docs/apps/reminders/spec.md, "As in Water", Settings screen):
 * one column of items under section headers. Reminders has no settings of
 * its own: the snooze is fixed. It shows only Backup, Sync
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
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.reminders_settings)) }, scrollable = true) {
        DamagedFileSection(databaseFile, RemindersDamagedFile)
        // The three sections show together, so that none comes in above a row a finger is on.
        if (syncSection.loaded) {
            BackupAndSecuritySections(keysNow, firstNeed) {
                SyncSectionContent(syncSection, sync, firstNeed, stringResource(R.string.reminders_app_name))
            }
        }

        ShkSectionHeader(stringResource(R.string.reminders_section_about))
        ShkListItem(headline = stringResource(R.string.reminders_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}
