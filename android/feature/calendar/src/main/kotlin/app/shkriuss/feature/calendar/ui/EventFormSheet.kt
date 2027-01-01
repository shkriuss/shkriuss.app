package app.shkriuss.feature.calendar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkCheckbox
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkFilterChip
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkRadioButton
import app.shkriuss.core.design.ShkRadioGroup
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSettingRow
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.feature.calendar.EventForm
import app.shkriuss.feature.calendar.EventFormScreen
import app.shkriuss.feature.calendar.EventFormViewModel
import app.shkriuss.feature.calendar.FormProblems
import app.shkriuss.feature.calendar.FormTarget
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.RepeatKind
import java.time.LocalDate

/**
 * The event form, a bottom sheet at every width (docs/apps/calendar/spec.md,
 * "The event form"): "New event", "Edit event", or for one occurrence "Edit
 * Mon 16 Nov". What is typed lives in the ViewModel, so it stays when the
 * phone is turned.
 *
 * It hides while "Discard your changes?" shows. A swipe down, a tap above
 * it and Back close it when nothing changed, and ask first when something
 * did. While Save writes they only move the sheet away: it comes back if
 * the write fails, and says so. It has the [snackbar] of Calendar while it
 * is in front, under its buttons, so the **Undo** of a delete just before
 * stays in reach.
 *
 * The questions of the form and the time zone dialog are drawn here too,
 * after the sheet, so they come over it. The time zone dialog closes with
 * the form, as when its event is deleted elsewhere.
 */
@Composable
internal fun EventFormSheet(models: CalendarModels, snackbar: ShkSnackbarHostState?) {
    val model = models.form
    val screen by model.state.collectAsState()
    val clock by models.now.reading.collectAsState()
    val format = rememberCalendarFormat()
    // The sheet slides down after it closes. Until then it shows what it showed.
    var shown by remember { mutableStateOf(screen) }
    if (screen.form != null) shown = screen
    val saving = screen.form?.saving == true
    var movedAway by remember { mutableStateOf(false) }
    LaunchedEffect(saving) { if (!saving) movedAway = false }
    val isOpen = screen.form != null
    LaunchedEffect(isOpen) { if (!isOpen) models.timeZones.close() }
    ShkBottomSheet(
        visible = isOpen && screen.form?.asksDiscard == false && !(saving && movedAway),
        onDismissRequest = {
            movedAway = saving
            model.cancel()
        },
        title = shown.form?.let { titleOf(it.target, format, clock.today) },
        snackbarHostState = snackbar,
        roomForSnackbar = true,
    ) {
        val form = shown.form ?: return@ShkBottomSheet
        key(form.opening) { FormFields(form, shown, models, format, clock.today, closing = !isOpen) }
    }
    val form = screen.form ?: return
    if (form.asksDiscard) DiscardDialog(model)
    form.leavesOut?.let { LeftOutDialog(it, model, format, clock.today) }
    TimeZoneDialog(models.timeZones, onChoose = model::onZoneChange)
}

/** "New event", "Edit event", or "Edit Mon 16 Nov" for one occurrence, named by its original day. */
@Composable
private fun titleOf(target: FormTarget, format: CalendarFormat, today: LocalDate): String = when (target) {
    is FormTarget.New -> stringResource(R.string.calendar_new_event)
    is FormTarget.Event -> stringResource(R.string.calendar_edit_event)
    is FormTarget.Date -> stringResource(R.string.calendar_edit_date, format.shortDay(target.originalDay, today))
}

/**
 * The fields of the form, from top to bottom, and its buttons. A wrong
 * field shows its words under it, and TalkBack announces them. After a
 * refused Save the first of them is in sight, and after one that wrote
 * nothing the words that say why, with the buttons. A new event starts with
 * the keyboard on the title.
 *
 * The pickers and the lists to choose from show over the form while it is
 * open. Once it is [closing] they go at once, not after the sheet has slid
 * down.
 */
@Composable
private fun FormFields(form: EventForm, screen: EventFormScreen, models: CalendarModels, format: CalendarFormat, today: LocalDate, closing: Boolean) {
    val model = models.form
    val fields = form.fields
    var open by rememberSaveable { mutableStateOf<FormPart?>(null) }
    val places = remember { FieldPlaces() }
    LaunchedEffect(form.refusals) { places.firstWrong(form.problems)?.bringIntoView() }

    if (screen.failed) {
        ShkErrorLine(stringResource(R.string.calendar_could_not_open))
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    TitleField(form, model, format, Modifier.bringIntoViewRequester(places.title))
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkCheckbox(text = stringResource(R.string.calendar_all_day), checked = fields.allDay, onCheckedChange = model::onAllDayChange)
    Times(form, format, places, onOpen = { open = it })
    if (!fields.allDay) TimeZoneField(form, screen, models, format)
    if (!form.isOneDate) Repeat(form, screen, model, format, today, places, onOpen = { open = it })
    Reminders(form, model, format, onAdd = { open = FormPart.REMINDER })
    Spacer(Modifier.height(ShkSpacing.Large))
    if (!form.isOneDate) {
        ShkSettingRow(
            name = stringResource(R.string.calendar_calendar),
            value = format.calendarName(screen.calendar),
            onClick = { open = FormPart.CALENDAR },
        )
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    ShkTextField(
        value = fields.place,
        onValueChange = model::onPlaceChange,
        label = stringResource(R.string.calendar_place),
        modifier = Modifier.bringIntoViewRequester(places.place),
        errorText = form.problems.place?.let { textProblem(it, isNote = false, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        // The place and the note are the user's own text: the keyboard is asked not to learn them (spec, "The event form").
        keyboardLearns = false,
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = fields.note,
        onValueChange = model::onNoteChange,
        label = stringResource(R.string.calendar_note),
        modifier = Modifier.bringIntoViewRequester(places.note),
        singleLine = false,
        errorText = form.problems.note?.let { textProblem(it, isNote = true, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        keyboardLearns = false,
    )
    FormEnd(form, model, format)

    open?.takeUnless { closing }?.let { FormPartDialog(it, form, screen, model, format, onClose = { open = null }) }
}

/** The end of the form: why the last Save wrote nothing, and the buttons. */
@Composable
private fun FormEnd(form: EventForm, model: EventFormViewModel, format: CalendarFormat) {
    // A form that comes back, because its Save wrote nothing after its sheet had gone, starts at its top. After a quick
    // Keep editing it stands where it was. The words come into sight together with the buttons: alone they would stop at
    // the window's edge, under the navigation bar.
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(form.notice, form.asksDiscard) { if (form.notice != null && !form.asksDiscard) place.bringIntoView() }
    Column(Modifier.bringIntoViewRequester(place)) {
        form.notice?.let {
            Spacer(Modifier.height(ShkSpacing.Small))
            ShkErrorLine(noticeText(it, format))
        }
        Spacer(Modifier.height(ShkSpacing.Large))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, alignment = Alignment.End),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            ShkTextButton(text = stringResource(R.string.calendar_cancel), onClick = model::cancel)
            ShkFilledButton(text = stringResource(R.string.calendar_save), onClick = model::save)
        }
        Spacer(Modifier.height(ShkSpacing.Large))
    }
}

/** **Title**, one line. The keyboard opens on it for a new event only, and is asked not to learn it. */
@Composable
private fun TitleField(form: EventForm, model: EventFormViewModel, format: CalendarFormat, modifier: Modifier) {
    val field = remember { FocusRequester() }
    // Not when the form comes back after a Save that wrote nothing: the keyboard would cover the words that say why.
    if (form.target is FormTarget.New) LaunchedEffect(Unit) { if (form.notice == null) field.requestFocus() }
    ShkTextField(
        value = form.fields.title,
        onValueChange = model::onTitleChange,
        label = stringResource(R.string.calendar_title),
        modifier = modifier.focusRequester(field),
        errorText = form.problems.title?.let { textProblem(it, isNote = false, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardLearns = false,
    )
}

/**
 * **Starts** and **Ends**, each a date and, unless it is all day, a time
 * beside it. What is wrong with the end shows under **Ends**, which is the
 * end of [places].
 */
@Composable
private fun Times(form: EventForm, format: CalendarFormat, places: FieldPlaces, onOpen: (FormPart) -> Unit) {
    val fields = form.fields
    DateAndTime(
        name = stringResource(R.string.calendar_starts),
        date = Moment(format.fullDay(fields.startDay), stringResource(R.string.calendar_start_date)) { onOpen(FormPart.START_DAY) },
        time = Moment(format.time(fields.startTime), stringResource(R.string.calendar_start_time)) { onOpen(FormPart.START_TIME) }.takeUnless { fields.allDay },
    )
    if (form.startsWithTheFirstDate) ShkText(stringResource(R.string.calendar_first_date), color = ShkTheme.colors.textSecondary)
    Column(Modifier.bringIntoViewRequester(places.end)) {
        DateAndTime(
            name = stringResource(R.string.calendar_ends),
            date = Moment(format.fullDay(fields.endDay), stringResource(R.string.calendar_end_date)) { onOpen(FormPart.END_DAY) },
            time = Moment(format.time(fields.endTime), stringResource(R.string.calendar_end_time)) { onOpen(FormPart.END_TIME) }.takeUnless { fields.allDay },
        )
        form.problems.end?.let { ShkErrorLine(endProblem(it, format)) }
    }
}

/** A date or a time of the form: its [value], what TalkBack reads before it, [spokenName], and what a tap does. */
private class Moment(val value: String, val spokenName: String, val onClick: () -> Unit)

/** One row of the form with a [date] under its [name], and a [time] beside it. TalkBack reads "Start date, Mon, 16 Nov 2026", then "Start time, 14:00". */
@Composable
private fun DateAndTime(name: String, date: Moment, time: Moment?) {
    // Each reaches past its space as every row does, so the gap keeps the two apart.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ShkSpacing.ExtraLarge)) {
        MomentItem(name, date, Modifier.weight(DATE_SHARE))
        if (time != null) MomentItem(stringResource(R.string.calendar_time), time, Modifier.weight(1f))
    }
}

@Composable
private fun MomentItem(name: String, moment: Moment, modifier: Modifier) {
    val spoken = stringResource(R.string.calendar_spoken_parts, moment.spokenName, moment.value)
    ShkListItem(
        headline = name,
        supportingText = moment.value,
        onClick = moment.onClick,
        modifier = modifier.semantics { contentDescription = spoken },
    )
}

/** **Time zone**, by its city, and under it the times on this phone if they differ. */
@Composable
private fun TimeZoneField(form: EventForm, screen: EventFormScreen, models: CalendarModels, format: CalendarFormat) {
    val zones by models.timeZones.state.collectAsState()
    val fields = form.fields
    ShkSettingRow(
        name = stringResource(R.string.calendar_time_zone),
        value = zones.zones?.cityOf(fields.zone) ?: fields.zone,
        onClick = { models.timeZones.open(fields.startDay.atTime(fields.startTime)) },
    )
    screen.onThisPhone?.let {
        ShkText(stringResource(R.string.calendar_time_on_this_phone, format.elsewhere(it)), color = ShkTheme.colors.textSecondary)
    }
}

/**
 * **Repeat**: how often, and for a repeat **Every**, for a week its days,
 * the **Last date**, and the first dates that come out of it.
 */
@Composable
private fun Repeat(
    form: EventForm,
    screen: EventFormScreen,
    model: EventFormViewModel,
    format: CalendarFormat,
    today: LocalDate,
    places: FieldPlaces,
    onOpen: (FormPart) -> Unit,
) {
    val fields = form.fields
    ShkSectionHeader(stringResource(R.string.calendar_repeat))
    ShkRadioGroup {
        (listOf(null) + RepeatKind.entries).forEach { kind ->
            ShkRadioButton(text = format.repeatChoice(kind), selected = fields.repeat == kind, onClick = { model.onRepeatChange(kind) })
        }
    }
    val kind = fields.repeat ?: return
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkTextField(
        value = fields.every,
        onValueChange = model::onEveryChange,
        label = stringResource(R.string.calendar_every),
        modifier = Modifier.bringIntoViewRequester(places.every),
        errorText = if (form.problems.every) everyProblem(format) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        suffix = format.unit(kind, fields.every),
    )
    if (kind == RepeatKind.WEEKLY) {
        Spacer(Modifier.height(ShkSpacing.Small))
        Weekdays(form, model, format, Modifier.bringIntoViewRequester(places.weekdays))
    }
    Spacer(Modifier.height(ShkSpacing.Small))
    LastDate(form, model, format, Modifier.bringIntoViewRequester(places.lastDay), onPick = { onOpen(FormPart.LAST_DAY) })
    if (screen.dates.days.isNotEmpty()) ShkText(format.dates(screen.dates, today), color = ShkTheme.colors.textSecondary)
}

/** The seven days of Every week, from the phone's first day of the week, and the words under them when none is chosen. TalkBack reads each chip by the whole day. */
@Composable
private fun Weekdays(form: EventForm, model: EventFormViewModel, format: CalendarFormat, modifier: Modifier) {
    Column(modifier) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            format.week.forEach { day ->
                val chosen = day in form.fields.weekdays
                val spoken = format.weekday(day)
                ShkFilterChip(
                    text = format.weekdayShort(day),
                    selected = chosen,
                    onClick = { model.onWeekdayChange(day, !chosen) },
                    modifier = Modifier.semantics { contentDescription = spoken },
                )
            }
        }
        if (form.problems.weekdays) ShkErrorLine(stringResource(R.string.calendar_choose_a_day))
    }
}

/** **Last date**: "No last date" and **Add a last date**, or its date, which a tap changes, and **Remove**. */
@Composable
private fun LastDate(form: EventForm, model: EventFormViewModel, format: CalendarFormat, modifier: Modifier, onPick: () -> Unit) {
    val name = stringResource(R.string.calendar_last_date)
    val day = form.fields.lastDay
    Column(modifier) {
        if (day == null) {
            val none = stringResource(R.string.calendar_no_last_date)
            val spoken = stringResource(R.string.calendar_spoken_parts, name, none)
            ShkListItem(headline = name, supportingText = none, modifier = Modifier.semantics { contentDescription = spoken })
            ShkTextButton(text = stringResource(R.string.calendar_add_last_date), onClick = model::addLastDay)
        } else {
            val remove = stringResource(R.string.calendar_remove_last_date)
            ShkSettingRow(name = name, value = format.fullDay(day), onClick = onPick)
            ShkTextButton(
                text = stringResource(R.string.calendar_remove),
                onClick = model::removeLastDay,
                modifier = Modifier.semantics { contentDescription = remove },
            )
        }
        if (form.problems.lastDay) ShkErrorLine(stringResource(R.string.calendar_last_date_before_start))
    }
}

/** **Reminders**: a row for each with **Remove**, and **Add a reminder** while there is room and a choice left. */
@Composable
private fun Reminders(form: EventForm, model: EventFormViewModel, format: CalendarFormat, onAdd: () -> Unit) {
    val fields = form.fields
    ShkSectionHeader(stringResource(R.string.calendar_reminders))
    fields.reminders.forEach { minutes ->
        val words = format.reminder(minutes, fields.allDay)
        val remove = stringResource(R.string.calendar_remove_reminder, words)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShkText(text = words, modifier = Modifier.weight(1f))
            ShkTextButton(
                text = stringResource(R.string.calendar_remove),
                onClick = { model.removeReminder(minutes) },
                modifier = Modifier.semantics { contentDescription = remove },
            )
        }
    }
    if (fields.reminderChoices.isNotEmpty()) ShkTextButton(text = stringResource(R.string.calendar_add_reminder), onClick = onAdd)
}

/** Where each field is that Save can refuse, so that the first wrong one can come into sight. */
private class FieldPlaces {
    val title = BringIntoViewRequester()
    val end = BringIntoViewRequester()
    val every = BringIntoViewRequester()
    val weekdays = BringIntoViewRequester()
    val lastDay = BringIntoViewRequester()
    val place = BringIntoViewRequester()
    val note = BringIntoViewRequester()

    /** The place of the first field, from the top, that [problems] names, or null for none. */
    fun firstWrong(problems: FormProblems): BringIntoViewRequester? = when {
        problems.title != null -> title
        problems.end != null -> end
        problems.every -> every
        problems.weekdays -> weekdays
        problems.lastDay -> lastDay
        problems.place != null -> place
        problems.note != null -> note
        else -> null
    }
}

/** How much wider a date is than the time beside it. */
private const val DATE_SHARE = 1.6f
