package app.shkriuss.feature.calendar.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.calendar.FormTarget
import app.shkriuss.feature.calendar.R

/**
 * Upcoming (docs/apps/calendar/spec.md, "Upcoming"): the line about
 * notifications, the events of the next 12 months under their days, with
 * the holidays of those days, and the floating button **Add an event**,
 * which opens the form on today. With no event it says so, and the
 * holidays follow. It is one list at every width.
 */
@Composable
internal fun UpcomingContent(models: CalendarModels, snackbar: ShkSnackbarHostState?) {
    val screen by models.upcoming.state.collectAsState()
    val format = rememberCalendarFormat()
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = stringResource(R.string.calendar_upcoming)) },
        floatingActionButton = {
            AddEventButton(onClick = { models.form.open(FormTarget.New(screen.today)) }, onHeight = { buttonHeight = it })
        },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        when {
            !screen.loaded -> Unit
            // It ends above the floating button, so that its words, scrolled to, are not under it.
            screen.failed -> ShkErrorState(title = stringResource(R.string.calendar_could_not_open), modifier = Modifier.weight(1f).padding(bottom = room))
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                // One item, so that a line that comes above the list moves it down, and does not stay out of sight.
                item(key = "top") {
                    NotificationLine(models.reminders)
                    if (screen.nothingToCome) {
                        ShkEmptyState(
                            title = stringResource(R.string.calendar_nothing_to_come),
                            body = stringResource(R.string.calendar_nothing_to_come_body),
                            modifier = Modifier.fillMaxWidth().padding(vertical = ShkSpacing.ExtraLarge),
                        )
                    }
                }
                screen.days.forEach { day ->
                    item(key = "heading/${day.day}") { ShkSectionHeader(format.comingDay(day.day, screen.today)) }
                    rowsOf(day, format, screen.today, models.sheet::open)
                }
                item(key = "end") { QuietLine(stringResource(R.string.calendar_next_12_months)) }
                roomForButton(room)
            }
        }
    }
}
