package app.shkriuss.feature.calendar.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyState
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.CalendarSnackbars
import app.shkriuss.feature.calendar.DayRows
import app.shkriuss.feature.calendar.EventRow
import app.shkriuss.feature.calendar.Feast
import app.shkriuss.feature.calendar.Holiday
import app.shkriuss.feature.calendar.Occurrence
import app.shkriuss.feature.calendar.PublicHoliday
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.RemindersViewModel
import java.time.LocalDate

/**
 * The line in Month and Upcoming while a reminder is to come and
 * notifications cannot show (docs/apps/calendar/spec.md, "Month", point
 * 2), with its button: **Allow**, which starts the question, or **Open
 * settings**, which opens Android's page. TalkBack reads the line, then
 * the button. With nothing to say, nothing shows.
 */
@Composable
internal fun NotificationLine(model: RemindersViewModel, modifier: Modifier = Modifier) {
    val screen by model.state.collectAsState()
    val context = LocalContext.current
    val words = when (screen.silent) {
        NotifyState.NotAsked -> R.string.calendar_line_not_asked
        NotifyState.Denied -> R.string.calendar_line_denied
        NotifyState.ChannelOff -> R.string.calendar_line_channel_off
        NotifyState.Ready, null -> return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ShkSpacing.ExtraSmall)) {
        ShkText(text = stringResource(words), color = ShkTheme.colors.textSecondary)
        if (screen.silent == NotifyState.NotAsked) {
            ShkTextButton(text = stringResource(R.string.calendar_allow), onClick = model::ask)
        } else {
            ShkTextButton(
                text = stringResource(R.string.calendar_open_settings),
                onClick = { context.startActivity(model.settingsIntent()) },
            )
        }
    }
}

/**
 * The question for notifications (docs/apps/calendar/spec.md, "As in the
 * other apps", asking for notifications): a dialog that explains, with
 * **Continue** and **Not now**. **Continue** starts Android's own question
 * for `Notify.PERMISSION`, and the answer, yes or no, is passed on. It is
 * drawn once, over every destination, from inside the app lock's gate: a
 * save of the form can start it.
 */
@Composable
internal fun NotificationQuestion(model: RemindersViewModel) {
    val screen by model.state.collectAsState()
    val androidAsks = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.answered() }
    if (!screen.asks) return
    ShkDialog(
        title = stringResource(R.string.calendar_question_title),
        text = stringResource(R.string.calendar_question_text),
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_continue), onClick = { androidAsks.launch(Notify.PERMISSION) }),
        dismissAction = ShkDialogAction(text = stringResource(R.string.calendar_not_now), onClick = {}),
        onDismissRequest = model::closeQuestion,
    )
}

/**
 * The rows of one day (docs/apps/calendar/spec.md, "A day"): the public
 * holidays and the feasts, then the events. A tap on an event calls
 * [onOpen]. The keys hold the day, because Upcoming shows many days in one
 * list.
 */
internal fun LazyListScope.rowsOf(day: DayRows, format: CalendarFormat, today: LocalDate, onOpen: (Occurrence) -> Unit) {
    items(day.holidays, key = { "${day.day}/${it.key}" }) { HolidayItem(it, format) }
    items(day.events, key = { "${day.day}/${it.occurrence.item.id}/${it.occurrence.originalDay}" }) { row ->
        EventItem(row, format, today, onOpen = { onOpen(row.occurrence) })
    }
}

/** What a list knows this holiday by. A public holiday and a feast can have the same name. */
private val Holiday.key: String
    get() = when (this) {
        is PublicHoliday -> "public-holiday-$name"
        is Feast -> "feast-$name"
    }

/** A public holiday or a feast: its name, and what it is. It opens nothing. */
@Composable
private fun HolidayItem(holiday: Holiday, format: CalendarFormat) {
    val spoken = format.holidaySpoken(holiday)
    ShkListItem(
        headline = format.holidayName(holiday),
        supportingText = format.holidayKind(holiday),
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/**
 * An event on one day: its title, and under it the time, the place and the
 * calendar, with a mark in the calendar's colour at the start. TalkBack
 * reads it as one item, and the colour not at all: the row names the
 * calendar.
 */
@Composable
private fun EventItem(row: EventRow, format: CalendarFormat, today: LocalDate, onOpen: () -> Unit) {
    val spoken = format.rowSpoken(row, today)
    ShkListItem(
        headline = row.occurrence.item.title,
        supportingText = format.rowLine(row, today),
        mark = (row.occurrence.calendar?.colour ?: CalendarColour.TEAL).mark,
        onClick = onOpen,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/** The floating button **Add an event**. [onHeight] gets its height, so the end of a list can scroll clear of it. */
@Composable
internal fun AddEventButton(onClick: () -> Unit, onHeight: (Int) -> Unit) {
    ShkExtendedFloatingActionButton(
        text = stringResource(R.string.calendar_add_event),
        icon = painterResource(R.drawable.calendar_icon_add),
        onClick = onClick,
        modifier = Modifier.onSizeChanged { onHeight(it.height) },
    )
}

/** Room under the last row of a list, so it can scroll clear of the floating button. */
internal fun LazyListScope.roomForButton(height: Dp) {
    item(key = "room-for-button") { Spacer(Modifier.height(height)) }
}

/** A quiet line of text among the rows, such as "Nothing on this day." */
@Composable
internal fun QuietLine(text: String) {
    ShkText(text = text, modifier = Modifier.padding(vertical = ShkSpacing.Small), color = ShkTheme.colors.textSecondary)
}

/**
 * Room at the end of a sheet while the snackbar of [snackbars] shows on it,
 * as high as one with a line of words. Without it **Undo** would lie over
 * the last button of the sheet.
 */
@Composable
internal fun SnackbarRoom(snackbars: CalendarSnackbars) {
    val showing by snackbars.showing.collectAsState()
    if (showing != null) Spacer(Modifier.height(ShkSpacing.MinTouchTarget * LocalDensity.current.fontScale.coerceAtLeast(1f)))
}
