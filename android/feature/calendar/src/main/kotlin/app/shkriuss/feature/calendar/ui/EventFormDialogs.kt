package app.shkriuss.feature.calendar.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkDatePicker
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkRadioButton
import app.shkriuss.core.design.ShkRadioGroup
import app.shkriuss.core.design.ShkTimePicker
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.CalendarLimits
import app.shkriuss.feature.calendar.EndProblem
import app.shkriuss.feature.calendar.EventForm
import app.shkriuss.feature.calendar.EventFormScreen
import app.shkriuss.feature.calendar.EventFormViewModel
import app.shkriuss.feature.calendar.FormNotice
import app.shkriuss.feature.calendar.LeftOutDate
import app.shkriuss.feature.calendar.MY_CALENDAR
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.ShownDays
import app.shkriuss.feature.calendar.TextProblem
import java.time.LocalDate
import java.time.LocalTime

/** The pickers and lists of the form. At most one is open; which one is kept while the phone is turned. */
internal enum class FormPart { START_DAY, START_TIME, END_DAY, END_TIME, LAST_DAY, REMINDER, CALENDAR }

/** The dialog that chooses [part] of the form (docs/apps/calendar/spec.md, "The event form", points 3 to 7). */
@Composable
internal fun FormPartDialog(
    part: FormPart,
    form: EventForm,
    screen: EventFormScreen,
    model: EventFormViewModel,
    format: CalendarFormat,
    onClose: () -> Unit,
) {
    val fields = form.fields
    when (part) {
        FormPart.START_DAY -> DayPicker(stringResource(R.string.calendar_start_date), fields.startDay, model::onStartDayChange, onClose)
        FormPart.END_DAY -> DayPicker(stringResource(R.string.calendar_end_date), fields.endDay, model::onEndDayChange, onClose)
        FormPart.LAST_DAY -> fields.lastDay?.let {
            DayPicker(stringResource(R.string.calendar_last_date), it, model::onLastDayChange, onClose, earliest = fields.startDay)
        }
        FormPart.START_TIME -> TimeOfDayPicker(stringResource(R.string.calendar_start_time), fields.startTime, model::onStartTimeChange, onClose)
        FormPart.END_TIME -> TimeOfDayPicker(stringResource(R.string.calendar_end_time), fields.endTime, model::onEndTimeChange, onClose)
        FormPart.REMINDER -> ReminderDialog(form, model, format, onClose)
        FormPart.CALENDAR -> CalendarChoice(screen, model, format, onClose)
    }
}

/** A picker of a date from [earliest] to 31 December 2100. If [day] is outside them, it opens with no date chosen. */
@Composable
private fun DayPicker(title: String, day: LocalDate, onChosen: (LocalDate) -> Unit, onClose: () -> Unit, earliest: LocalDate = ShownDays.FIRST) {
    ShkDatePicker(
        title = title,
        onDateChosen = onChosen,
        onDismissRequest = onClose,
        selectedDate = day.takeIf { it in earliest..ShownDays.LAST },
        earliestDate = earliest,
        latestDate = ShownDays.LAST,
    )
}

@Composable
private fun TimeOfDayPicker(title: String, time: LocalTime, onChosen: (LocalTime) -> Unit, onClose: () -> Unit) {
    ShkTimePicker(title = title, initialTime = time, onTimeChosen = onChosen, onDismissRequest = onClose)
}

/** "Add a reminder": the choices that are not taken. A tap on one adds it and closes the dialog. */
@Composable
private fun ReminderDialog(form: EventForm, model: EventFormViewModel, format: CalendarFormat, onClose: () -> Unit) {
    ShkDialog(
        title = stringResource(R.string.calendar_add_reminder),
        // The only button is the way out.
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_cancel), onClick = {}),
        onDismissRequest = onClose,
    ) {
        form.fields.reminderChoices.forEach { minutes ->
            ShkListItem(
                headline = format.reminder(minutes, form.fields.allDay),
                onClick = {
                    model.addReminder(minutes)
                    onClose()
                },
            )
        }
    }
}

/**
 * The dialog "Calendar": My calendar and every calendar, by name, each with
 * its mark. A tap on one chooses it and closes the dialog. An event whose
 * calendar is gone shows My calendar chosen, as the form does.
 */
@Composable
private fun CalendarChoice(screen: EventFormScreen, model: EventFormViewModel, format: CalendarFormat, onClose: () -> Unit) {
    val chosen = screen.calendar?.id ?: MY_CALENDAR
    val choose = { id: String ->
        model.onCalendarChange(id)
        onClose()
    }
    ShkDialog(
        title = stringResource(R.string.calendar_calendar),
        // The only button is the way out.
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_cancel), onClick = {}),
        onDismissRequest = onClose,
    ) {
        ShkRadioGroup {
            ShkRadioButton(
                text = format.calendarName(null),
                selected = chosen == MY_CALENDAR,
                onClick = { choose(MY_CALENDAR) },
                mark = CalendarColour.TEAL.mark,
            )
            screen.calendars.forEach { calendar ->
                ShkRadioButton(text = calendar.name, selected = chosen == calendar.id, onClick = { choose(calendar.id) }, mark = calendar.colour.mark)
            }
        }
    }
}

/** "Discard your changes?", with **Discard** and **Keep editing**. Back and a tap outside the dialog keep editing. */
@Composable
internal fun DiscardDialog(model: EventFormViewModel) {
    ShkDialog(
        title = stringResource(R.string.calendar_discard_question),
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_discard), onClick = model::discard, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.calendar_keep_editing), onClick = {}),
        onDismissRequest = model::keepEditing,
    )
}

/**
 * "Delete the dates you changed?", when a new repeat leaves out [dates]
 * that were changed on their own, with **Delete and save** and **Cancel**
 * (docs/apps/calendar/spec.md, "The event form", rule 9).
 */
@Composable
internal fun LeftOutDialog(dates: List<LeftOutDate>, model: EventFormViewModel, format: CalendarFormat, today: LocalDate) {
    val days = dates.mapNotNull { it.item.changedDay }.sorted()
    ShkDialog(
        title = stringResource(R.string.calendar_left_out_question),
        text = format.leftOut(days, today),
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_delete_and_save), onClick = model::deleteAndSave, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.calendar_cancel), onClick = {}),
        onDismissRequest = model::keepTheDates,
    )
}

/** The words under the title and the place, or under the note: "Use at most 200 characters." */
@Composable
internal fun textProblem(problem: TextProblem, isNote: Boolean, format: CalendarFormat): String = when (problem) {
    // Only the title must have a text.
    TextProblem.EMPTY -> stringResource(R.string.calendar_title_empty)
    TextProblem.TOO_LONG -> if (isNote) {
        format.plural(R.plurals.calendar_note_too_long, CalendarLimits.MOST_NOTE)
    } else {
        format.plural(R.plurals.calendar_line_too_long, CalendarLimits.MOST_LINE)
    }
}

/** The words under **Ends**. */
@Composable
internal fun endProblem(problem: EndProblem, format: CalendarFormat): String = when (problem) {
    EndProblem.BEFORE_START -> stringResource(R.string.calendar_end_before_start)
    EndProblem.TOO_LONG -> format.plural(R.plurals.calendar_event_too_long, CalendarLimits.MOST_DAYS.toInt())
    EndProblem.TOO_LONG_FOR_A_REPEAT -> format.plural(R.plurals.calendar_repeating_event_too_long, CalendarLimits.MOST_DAYS_OF_A_REPEAT.toInt())
}

/** The words under **Every**: "Enter a number from 1 to 99." */
@Composable
internal fun everyProblem(format: CalendarFormat): String =
    stringResource(R.string.calendar_every_wrong, format.number(CalendarLimits.EVERY.first), format.number(CalendarLimits.EVERY.last))

/** The words above the buttons, after a Save that wrote nothing. */
@Composable
internal fun noticeText(notice: FormNotice, format: CalendarFormat): String = when (notice) {
    FormNotice.COULD_NOT_SAVE -> stringResource(R.string.calendar_event_not_saved)
    FormNotice.CHANGED_ELSEWHERE -> stringResource(R.string.calendar_changed_elsewhere)
    FormNotice.NO_DATE_LEFT -> stringResource(R.string.calendar_no_date_left)
    FormNotice.TOO_MANY_EVENTS -> format.plural(R.plurals.calendar_events_limit, CalendarLimits.MOST_EVENTS)
    FormNotice.TOO_MANY_DATES -> format.plural(R.plurals.calendar_single_dates_limit, CalendarLimits.MOST_SINGLE_DATES)
}
