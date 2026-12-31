package app.shkriuss.feature.calendar.ui

import android.icu.text.TimeZoneFormat
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.TimeZoneViewModel
import java.time.ZoneOffset
import java.util.Locale

/**
 * The time zone dialog of the event form (docs/apps/calendar/spec.md, "The
 * time zone dialog"): **Search time zones**, then the phone's zone, then
 * every zone that Android names by a city, each with its offset at the
 * start in the form. A tap on a row gives its name to [onChoose] and closes
 * the dialog; **Cancel** is its one button. With no row left by the search
 * it says so, which TalkBack announces. The keyboard is asked not to learn
 * the search, and opens only on a tap on the field, so the rows are in view
 * first. Nothing shows while [model] is closed.
 */
@Composable
internal fun TimeZoneDialog(model: TimeZoneViewModel, onChoose: (String) -> Unit) {
    val screen by model.state.collectAsState()
    if (!screen.isOpen) return
    val offsets = rememberOffsets()
    ShkDialog(
        title = stringResource(R.string.calendar_time_zone),
        // The only button is the way out.
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_cancel), onClick = {}),
        onDismissRequest = model::close,
    ) {
        ShkTextField(
            value = screen.typed,
            onValueChange = model::onSearchChange,
            label = stringResource(R.string.calendar_search_time_zones),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // What is searched is the user's own: the keyboard is asked not to learn it (spec, "The time zone dialog", point 1).
            keyboardLearns = false,
        )
        Spacer(Modifier.height(ShkSpacing.Small))
        if (screen.rows.isEmpty()) {
            ShkText(
                text = stringResource(R.string.calendar_no_time_zone),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val list = rememberLazyListState()
        // The first match of a new search is in sight.
        LaunchedEffect(screen.rows) { list.scrollToItem(0) }
        // Hundreds of rows, so only those in sight are drawn. The dialog scrolls too, so the list has a height of its own.
        val half = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } / 2
        LazyColumn(Modifier.heightIn(max = half), state = list) {
            items(screen.rows, key = { it.zone.id }) { row ->
                ShkListItem(
                    headline = row.zone.city,
                    supportingText = offsets(row.offset),
                    onClick = {
                        onChoose(row.zone.id)
                        model.close()
                    },
                )
            }
        }
    }
}

/** How the phone's language writes an offset: "GMT+1", "GMT+5:30". */
@Composable
private fun rememberOffsets(): (ZoneOffset) -> String {
    val locale: Locale = LocalConfiguration.current.locales[0]
    return remember(locale) {
        val format = TimeZoneFormat.getInstance(locale)
        val write = { offset: ZoneOffset -> format.formatOffsetShortLocalizedGMT(offset.totalSeconds * MILLIS_OF_SECOND) }
        write
    }
}

private const val MILLIS_OF_SECOND = 1_000
