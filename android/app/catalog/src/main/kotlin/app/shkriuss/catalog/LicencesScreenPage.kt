package app.shkriuss.catalog

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkCard
import app.shkriuss.core.design.ShkLicencesScreen
import app.shkriuss.core.design.ShkLicensedPart
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSpacing

/**
 * The Licences screen from `core/design`, full window, with sample parts.
 * It is not the list of what ships in Catalog: the parts, their notices
 * and their licences are made up. Each app gives the screen its own list.
 */
@Composable
fun LicencesScreenPage(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (open) {
        // The screen takes the back gesture itself.
        ShkLicencesScreen(appName = stringResource(R.string.sample_licences_app), parts = sampleParts, onBack = { open = false })
    } else {
        ShkScreen(modifier = modifier, scrollable = true) {
            PageTitle(stringResource(R.string.page_licences_title))
            PageIntro(stringResource(R.string.licences_intro))
            Spacer(Modifier.height(ShkSpacing.Large))
            ShkCard { ShkListItem(headline = stringResource(R.string.sample_licences_open), onClick = { open = true }) }
        }
    }
}

/** Two parts under one short licence, and one with a long name under a licence that is longer than the window. */
private val sampleParts = listOf(
    ShkLicensedPart("clock", R.string.sample_part_clock, R.string.sample_licence_short_name, R.raw.sample_notice_clock, R.raw.sample_licence_short),
    ShkLicensedPart("letters", R.string.sample_part_letters, R.string.sample_licence_long_name, R.raw.sample_notice_letters, R.raw.sample_licence_long),
    ShkLicensedPart("numbers", R.string.sample_part_numbers, R.string.sample_licence_short_name, R.raw.sample_notice_numbers, R.raw.sample_licence_short),
)
