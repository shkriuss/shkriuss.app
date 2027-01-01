package app.shkriuss.feature.repairs.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.backup.BackupSectionContent
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.security.DamagedFileSection
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.SecuritySectionContent
import app.shkriuss.feature.repairs.Loaded
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsLimits

/**
 * Settings (docs/apps/repairs/spec.md, "Settings"): one column of items
 * under section headers. **Photos** has one line that is not a button, "85
 * photos, 42 MB of 2 GB" or "No photos"; when they cannot be counted, the
 * words say so in its place, so the rest of Settings stays within reach.
 * Then Backup and Security, whose rows start [firstNeed], and About, with
 * [versionName], the version name of the installed app, such as `1.0.0`,
 * and Licences, which [onLicences] opens. The [snackbar] shows on it, or
 * null while it shows elsewhere.
 */
@Composable
internal fun SettingsContent(
    models: RepairsModels,
    versionName: String,
    snackbar: ShkSnackbarHostState?,
    firstNeed: RecoveryKeyFirstNeedState,
    onLicences: () -> Unit,
) {
    val photos by models.settings.photos.collectAsState()
    val keys by models.keys.state.collectAsState()
    val format = rememberRepairsFormat()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.repairs_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        DamagedFileSection(models.databaseFile, RepairsDamagedFile)
        ShkSectionHeader(stringResource(R.string.repairs_photos))
        when (val now = photos) {
            Loaded.Waiting -> Unit
            Loaded.Failed -> ShkErrorState(title = stringResource(R.string.repairs_could_not_open))
            is Loaded.Ready -> {
                val (count, bytes) = now.value
                ShkListItem(
                    headline = if (count == 0) {
                        stringResource(R.string.repairs_no_photos)
                    } else {
                        stringResource(R.string.repairs_photos_line, format.photoCount(count), format.size(bytes), format.size(RepairsLimits.MOST_PHOTO_BYTES))
                    },
                )
            }
        }
        // Nothing until the keys were read once, so no row says "Not set up" for a moment in an app that has its recovery key.
        keys?.let {
            BackupSectionContent(it.recoveryKey, firstNeed)
            SecuritySectionContent(it, firstNeed)
        }
        ShkSectionHeader(stringResource(R.string.repairs_section_about))
        ShkListItem(headline = stringResource(R.string.repairs_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}
