package app.shkriuss.feature.shelf.ui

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
import app.shkriuss.feature.shelf.Loading
import app.shkriuss.feature.shelf.R

/**
 * Settings (docs/apps/shelf/spec.md, "Settings"): one column of items under
 * section headers. **Photos** has one line that is not a button, "310
 * photos, 160 MB of 2 GB" or "No photos". When they cannot be counted, only
 * that section says "Could not open your items.", and the rest stays within
 * reach. Then Backup and Security, whose rows start [firstNeed], and About,
 * with [versionName], the version name of the installed app, such as
 * `1.0.0`, and Licences, which [onLicences] opens. The [snackbar] shows on
 * it, or null while it shows elsewhere.
 */
@Composable
internal fun SettingsContent(
    models: ShelfModels,
    versionName: String,
    snackbar: ShkSnackbarHostState?,
    firstNeed: RecoveryKeyFirstNeedState,
    onLicences: () -> Unit,
) {
    val photos by models.settings.photos.collectAsState()
    val keys by models.keys.state.collectAsState()
    val format = rememberShelfFormat()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.shelf_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        DamagedFileSection(models.databaseFile, ShelfDamagedFile)
        ShkSectionHeader(stringResource(R.string.shelf_photos))
        when (photos.loading) {
            Loading.WAITS -> Unit
            Loading.FAILED -> ShkErrorState(title = stringResource(R.string.shelf_could_not_open))
            Loading.DONE -> ShkListItem(headline = format.photosLine(photos.totals))
        }
        // Nothing until the keys were read once, so no row says "Not set up" for a moment in an app that has its recovery key.
        keys?.let {
            BackupSectionContent(it.recoveryKey, firstNeed)
            SecuritySectionContent(it, firstNeed)
        }
        ShkSectionHeader(stringResource(R.string.shelf_section_about))
        ShkListItem(headline = stringResource(R.string.shelf_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}
