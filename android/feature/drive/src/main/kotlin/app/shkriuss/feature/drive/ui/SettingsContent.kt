package app.shkriuss.feature.drive.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.security.DamagedFileSection
import app.shkriuss.feature.drive.Loading
import app.shkriuss.feature.drive.R

/**
 * Settings (docs/apps/drive/spec.md, "Settings"): one column of items under
 * section headers. **Files** has lines that are not buttons: how many files
 * there are, how many are in the trash, and the phone's free room. When they
 * cannot be counted, only that section says so. Then About, with
 * [versionName], the version name of the installed app, such as `1.0.0`, and
 * Licences, which [onLicences] opens.
 */
@Composable
internal fun SettingsContent(
    models: DriveModels,
    versionName: String,
    format: DriveFormat,
    snackbar: ShkSnackbarHostState?,
    onLicences: () -> Unit,
) {
    val files by models.settings.files.collectAsState()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.drive_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        DamagedFileSection(models.databaseFile, DriveDamagedFile)
        ShkSectionHeader(stringResource(R.string.drive_files))
        when (files.loading) {
            Loading.WAITS -> Unit
            Loading.FAILED -> ShkErrorState(title = stringResource(R.string.drive_could_not_open))
            Loading.DONE -> {
                ShkListItem(headline = format.files(files.totals.shown))
                if (files.totals.trash.count > 0) {
                    ShkListItem(headline = stringResource(R.string.drive_in_the_trash, format.files(files.totals.trash)))
                }
                files.free?.let { ShkListItem(headline = stringResource(R.string.drive_free, format.size(it))) }
            }
        }
        ShkSectionHeader(stringResource(R.string.drive_section_about))
        ShkListItem(headline = stringResource(R.string.drive_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}
