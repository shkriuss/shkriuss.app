package app.shkriuss.feature.meals.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.meals.MealLimits
import app.shkriuss.feature.meals.PhotosLine
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.SettingsViewModel

/**
 * Settings (docs/apps/meals/spec.md, "Settings"): one column of items
 * under section headers, as in Notes. **Photos** comes first, with one
 * line that is not a button, "310 photos, 160 MB of 2 GB" or "No
 * photos", for the shown photos; when they cannot be counted,
 * `ShkErrorState` "Could not open your meals." in its place, so the rest
 * of Settings stays within reach. Then About, with [versionName], the
 * version name of the installed app, such as `1.0.0`. The [snackbar]
 * shows on it, or null while it shows elsewhere.
 */
@Composable
internal fun SettingsContent(model: SettingsViewModel, versionName: String, snackbar: ShkSnackbarHostState?) {
    val photos by model.photos.collectAsState()
    val format = rememberMealsFormat()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.meals_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        ShkSectionHeader(stringResource(R.string.meals_section_photos))
        when (val line = photos) {
            PhotosLine.Loading -> Unit
            // In the section only: About stays within reach.
            PhotosLine.Failed -> ShkErrorState(title = stringResource(R.string.meals_could_not_open))
            is PhotosLine.Counted -> {
                val totals = line.totals
                val words = if (totals.count == 0) {
                    stringResource(R.string.meals_no_photos)
                } else {
                    stringResource(
                        R.string.meals_photos_line,
                        format.photoCount(totals.count),
                        format.size(totals.bytes),
                        format.size(MealLimits.MOST_ALL_PHOTO_BYTES),
                    )
                }
                ShkListItem(headline = words)
            }
        }
        ShkSectionHeader(stringResource(R.string.meals_section_about))
        ShkListItem(headline = stringResource(R.string.meals_version), supportingText = versionName)
    }
}
