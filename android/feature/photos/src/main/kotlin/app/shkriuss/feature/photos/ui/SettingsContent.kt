package app.shkriuss.feature.photos.ui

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
import app.shkriuss.feature.photos.Loading
import app.shkriuss.feature.photos.R

/**
 * Settings (docs/apps/photos/spec.md, "Settings"): one column of items under
 * section headers. **Photos** has lines that are not buttons: how many
 * photos there are, how many are in the trash, and the phone's free room.
 * When they cannot be counted, only that section says so. Then About, with
 * [versionName], the version name of the installed app, such as `1.0.0`, and
 * Licences, which [onLicences] opens.
 */
@Composable
internal fun SettingsContent(
    models: PhotosModels,
    versionName: String,
    format: PhotosFormat,
    snackbar: ShkSnackbarHostState?,
    onLicences: () -> Unit,
) {
    val photos by models.settings.photos.collectAsState()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.photos_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        DamagedFileSection(models.databaseFile, PhotosDamagedFile)
        ShkSectionHeader(stringResource(R.string.photos_photos))
        when (photos.loading) {
            Loading.WAITS -> Unit
            Loading.FAILED -> ShkErrorState(title = stringResource(R.string.photos_could_not_open))
            Loading.DONE -> {
                ShkListItem(headline = format.shownPhotos(photos.totals.shown))
                if (photos.totals.trash.count > 0) ShkListItem(headline = format.inTheTrash(photos.totals.trash))
                photos.free?.let { ShkListItem(headline = format.free(it)) }
            }
        }
        ShkSectionHeader(stringResource(R.string.photos_section_about))
        ShkListItem(headline = stringResource(R.string.photos_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}
