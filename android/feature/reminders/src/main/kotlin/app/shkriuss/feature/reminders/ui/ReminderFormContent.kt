package app.shkriuss.feature.reminders.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDatePicker
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkFilterChip
import app.shkriuss.core.design.ShkListDetailScaffold
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkRadioButton
import app.shkriuss.core.design.ShkRadioGroup
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTimePicker
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkUndoSnackbar
import app.shkriuss.core.design.ShkWindowWidth
import app.shkriuss.feature.reminders.FormScreen
import app.shkriuss.feature.reminders.FormSnackbar
import app.shkriuss.feature.reminders.R
import app.shkriuss.feature.reminders.ReminderForm
import app.shkriuss.feature.reminders.ReminderFormViewModel
import app.shkriuss.feature.reminders.ReminderLimits
import app.shkriuss.feature.reminders.Repeat
import app.shkriuss.feature.reminders.TitleProblem
import app.shkriuss.feature.reminders.Weekdays
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * A list of reminders with the reminder form that it opens
 * (docs/apps/reminders/spec.md, "Past", the layout by width):
 *
 * - Under 840dp, [list] alone, and the form as a bottom sheet over it.
 * - From 840dp, `ShkListDetailScaffold`: [list], 360dp wide, and the form
 *   beside it, or "Choose a reminder." while none is open.
 *
 * The snackbars of the form show on [snackbars], as those of the list do.
 * They show on the screen of [list], which gets [snackbars] for it, or on
 * the sheet while it is open: it covers their place on the list, so an
 * **Undo** there would run out unseen. Then [list] gets null.
 *
 * [today] leaves out the year of this year, and is the first day the date
 * picker offers.
 *
 * What the form keeps on the screen, such as an open picker, stays when
 * the phone is turned, and belongs to [form] by its random ID. After
 * Android stopped Reminders there is a new [form]: no reminder is open,
 * and it counts the openings from the start again. So a picker of an old
 * form never opens over the next one.
 */
@Composable
internal fun ListAndForm(
    form: ReminderFormViewModel,
    today: LocalDate,
    snackbars: ShkSnackbarHostState,
    format: RemindersFormat,
    windowWidth: ShkWindowWidth,
    list: @Composable (ShkSnackbarHostState?) -> Unit,
) {
    val screen by form.state.collectAsState()
    FormSnackbars(screen, form, snackbars, format, today)
    val twoPanes = windowWidth == ShkWindowWidth.Expanded
    // One place at a time, so TalkBack announces each snackbar once.
    val onSheet = !twoPanes && screen.showsSheet
    // From 840dp nothing covers the list, and Back leaves the screen. A change in the form would go with it.
    BackHandler(enabled = twoPanes && screen.form?.run { takesPresses && asksBeforeClosing } == true, onBack = form::dismissSheet)
    ShkListDetailScaffold(
        // In one pane the list always shows: the form is a sheet over it.
        detailOpen = twoPanes && screen.form != null,
        onCloseDetail = form::cancel,
        list = { list(snackbars.takeIf { !onSheet }) },
        detail = { onBack -> key(form.id) { FormPane(screen, form, format, today, onBack) } },
        windowWidth = windowWidth,
    )
    if (!twoPanes) key(form.id) { FormSheet(screen, form, format, today, snackbars.takeIf { onSheet }) }
    // At every width: the window can grow while the sheet of the form asks.
    if (screen.form?.asksDiscard == true) DiscardDialog(form)
}

/** True while the form has its sheet, under 840dp. While "Discard your changes?" shows, the sheet has gone. */
private val FormScreen.showsSheet: Boolean
    get() = form?.asksDiscard == false

/**
 * "Discard your changes?", with **Discard** and **Keep editing**, when a
 * form with a change is closed by Back, a swipe down or a tap outside, or
 * by a tap on the list beside it. Back and a tap outside the dialog keep
 * editing.
 */
@Composable
private fun DiscardDialog(model: ReminderFormViewModel) {
    ShkDialog(
        title = stringResource(R.string.reminders_discard_question),
        confirmAction = ShkDialogAction(text = stringResource(R.string.reminders_discard), onClick = model::discard, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.reminders_keep_editing), onClick = model::keepEditing),
        onDismissRequest = model::keepEditing,
    )
}

/** The form beside the list, from 840dp, or "Choose a reminder." Each form opens at its top, also a new one opened beside a new one. */
@Composable
private fun FormPane(screen: FormScreen, model: ReminderFormViewModel, format: RemindersFormat, today: LocalDate, onBack: (() -> Unit)?) {
    val open = screen.form
    if (open == null) {
        ShkScreen { ShkEmptyState(title = stringResource(R.string.reminders_choose_a_reminder), modifier = Modifier.weight(1f)) }
        return
    }
    key(screen.opening) {
        ShkScreen(topBar = { ShkTopBar(title = formTitle(open), onBack = onBack) }, scrollable = true) {
            FormFields(open, screen.next, model, format, today, visible = true)
        }
    }
}

/**
 * The form as a bottom sheet over the list, under 840dp. What is typed
 * lives in the ViewModel, so it stays when the phone is turned.
 * [snackbars] show on it while it is open, and are null otherwise.
 */
@Composable
private fun FormSheet(
    screen: FormScreen,
    model: ReminderFormViewModel,
    format: RemindersFormat,
    today: LocalDate,
    snackbars: ShkSnackbarHostState?,
) {
    val open = screen.form
    // The sheet slides down after it closes. Until then it shows what it showed.
    var shown by remember { mutableStateOf(screen) }
    if (open != null) shown = screen
    val form = shown.form
    ShkBottomSheet(
        visible = screen.showsSheet,
        onDismissRequest = model::dismissSheet,
        title = form?.let { formTitle(it) },
        snackbarHostState = snackbars,
        roomForSnackbar = true,
    ) {
        if (form != null) key(shown.opening) { FormFields(form, screen.next, model, format, today, visible = screen.showsSheet) }
    }
}

/** "New reminder" or "Edit reminder". */
@Composable
private fun formTitle(form: ReminderForm): String =
    stringResource(if (form.isEdit) R.string.reminders_edit_reminder else R.string.reminders_new_reminder)

/**
 * The fields of the form, from top to bottom (spec, "The reminder form"):
 * the title, the repeat, the date or the days, the time, the line "Next",
 * and the buttons. A wrong field shows its words under it, and TalkBack
 * announces them. A Save refused for the title scrolls to it, and one
 * that wrote nothing to the words that say why. A new reminder starts with
 * the keyboard on the title, but not when it comes back with such words:
 * the keyboard would cover them. The keyboard is asked not to learn the
 * title. [visible] is false while the sheet slides down.
 */
@Composable
private fun FormFields(
    form: ReminderForm,
    next: LocalDateTime?,
    model: ReminderFormViewModel,
    format: RemindersFormat,
    today: LocalDate,
    visible: Boolean,
) {
    var picker by rememberSaveable { mutableStateOf<FormPicker?>(null) }
    val titleField = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (!form.isEdit && !form.saveRefused) titleField.requestFocus() }
    // On a phone held sideways the title is out of sight at Save, and its words would be too.
    val titlePlace = remember { BringIntoViewRequester() }
    LaunchedEffect(form.titleRefusals) { if (form.titleError != null) titlePlace.bringIntoView() }
    ShkTextField(
        value = form.title,
        onValueChange = model::onTitleChange,
        label = stringResource(R.string.reminders_title),
        errorText = form.titleError?.let { titleProblemText(it, format) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        modifier = Modifier.focusRequester(titleField).bringIntoViewRequester(titlePlace),
        // The title is the user's own text: the keyboard is asked not to learn it (the owner's decision 13).
        keyboardLearns = false,
    )

    ShkSectionHeader(stringResource(R.string.reminders_repeat))
    ShkRadioGroup {
        Repeat.entries.forEach { repeat ->
            ShkRadioButton(text = format.repeatName(repeat), selected = form.repeat == repeat, onClick = { model.onRepeatChange(repeat) })
        }
    }

    Spacer(Modifier.height(ShkSpacing.Small))
    when (form.repeat) {
        Repeat.ONCE, Repeat.MONTHLY, Repeat.YEARLY -> ShkListItem(
            headline = stringResource(R.string.reminders_date),
            supportingText = format.date(form.date),
            onClick = { picker = FormPicker.DATE },
        )
        Repeat.WEEKLY -> DayChips(form, model, format)
        Repeat.DAILY -> Unit
    }
    ShkListItem(
        headline = stringResource(R.string.reminders_time),
        supportingText = format.time(form.time),
        onClick = { picker = FormPicker.TIME },
    )
    if (form.timeError) ShkErrorLine(stringResource(R.string.reminders_time_passed))
    if (next != null) {
        Spacer(Modifier.height(ShkSpacing.Small))
        ShkText(text = stringResource(R.string.reminders_next, format.dateTime(next, today)), color = ShkTheme.colors.textSecondary)
    }
    FormEnd(form, model, format, visible)

    val close = { picker = null }
    when (picker) {
        FormPicker.DATE -> {
            val lastDate = ReminderLimits.lastPickerDate(today)
            ShkDatePicker(
                title = stringResource(R.string.reminders_date),
                onDateChosen = model::onDateChange,
                onDismissRequest = close,
                // A date before today, of a past reminder or of a repeat that started
                // earlier, cannot be chosen again. The picker then opens on this month
                // with no date chosen, and the form keeps its date until one is.
                selectedDate = form.date.takeIf { it in today..lastDate },
                earliestDate = today,
                latestDate = lastDate,
            )
        }
        FormPicker.TIME -> {
            val passed = stringResource(R.string.reminders_time_passed)
            ShkTimePicker(
                title = stringResource(R.string.reminders_time),
                initialTime = form.time,
                onTimeChosen = model::onTimeChange,
                onDismissRequest = close,
                refuse = { time -> if (model.timeHasPassed(time)) passed else null },
            )
        }
        null -> Unit
    }
}

/**
 * The end of the form: why the last Save wrote nothing, and the buttons.
 * The words come into sight with the buttons.
 */
@Composable
private fun FormEnd(form: ReminderForm, model: ReminderFormViewModel, format: RemindersFormat, visible: Boolean) {
    // A form that comes back, because its Save wrote nothing after its sheet had gone, starts at its top. After a quick
    // Keep editing it stands where it was, but a snackbar took its room from it again. The words come into sight
    // together with the buttons: alone they would stop at the window's edge, under the navigation bar.
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(form.saveRefused, visible) { if (visible && form.saveRefused) place.bringIntoView() }
    Column(Modifier.bringIntoViewRequester(place)) {
        if (form.limitError) {
            Spacer(Modifier.height(ShkSpacing.Small))
            val most = ReminderLimits.MOST_REMINDERS
            ShkErrorLine(pluralStringResource(R.plurals.reminders_limit, most, format.number(most)))
        }
        if (form.saveFailed) {
            Spacer(Modifier.height(ShkSpacing.Small))
            ShkErrorLine(stringResource(R.string.reminders_reminder_not_saved))
        }
        Spacer(Modifier.height(ShkSpacing.Large))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, alignment = Alignment.End),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            if (form.isEdit) ShkTextButton(text = stringResource(R.string.reminders_delete), onClick = model::delete)
            ShkTextButton(text = stringResource(R.string.reminders_cancel), onClick = model::cancel)
            ShkFilledButton(text = stringResource(R.string.reminders_save), onClick = model::save)
        }
        Spacer(Modifier.height(ShkSpacing.Large))
    }
}

/**
 * The seven days of Every week, from the phone's first day of the week,
 * and the words under them when none is chosen. TalkBack reads each chip
 * by the whole day: "Monday, selected".
 */
@Composable
private fun DayChips(form: ReminderForm, model: ReminderFormViewModel, format: RemindersFormat) {
    ShkSectionHeader(stringResource(R.string.reminders_days))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
    ) {
        format.week.forEach { day ->
            val chosen = Weekdays.has(form.weekdays, day)
            val spoken = format.dayName(day)
            ShkFilterChip(
                text = format.dayShort(day),
                selected = chosen,
                onClick = { model.onDayChange(day, !chosen) },
                modifier = Modifier.semantics { contentDescription = spoken },
            )
        }
    }
    if (form.daysError) ShkErrorLine(stringResource(R.string.reminders_choose_a_day))
    Spacer(Modifier.height(ShkSpacing.Small))
}

/** The words under the title field: "Enter a title." or "A title has at most 200 characters." */
@Composable
private fun titleProblemText(problem: TitleProblem, format: RemindersFormat): String = when (problem) {
    TitleProblem.EMPTY -> stringResource(R.string.reminders_title_empty)
    TitleProblem.TOO_LONG -> {
        val most = ReminderLimits.MOST_TITLE_CODE_POINTS
        pluralStringResource(R.plurals.reminders_title_too_long, most, format.number(most))
    }
}

/**
 * Shows the snackbar of the form on [host]: "Reminder set for Wed 18 Nov,
 * 18:30." after a Save, "Reminder deleted" with Undo after a Delete, or
 * "Could not change your reminders. Try again." after a Delete or an Undo
 * that the database refused. TalkBack announces it with its action.
 */
@Composable
private fun FormSnackbars(screen: FormScreen, model: ReminderFormViewModel, host: ShkSnackbarHostState, format: RemindersFormat, today: LocalDate) {
    ShkUndoSnackbar(
        host = host,
        snackbar = screen.snackbar,
        message = { snackbar ->
            when (snackbar) {
                is FormSnackbar.Saved -> stringResource(R.string.reminders_saved, format.dateTime(snackbar.at, today))
                is FormSnackbar.Deleted -> stringResource(R.string.reminders_deleted)
                is FormSnackbar.CouldNotChange -> stringResource(R.string.reminders_could_not_change)
            }
        },
        offersUndo = { it is FormSnackbar.Deleted },
        // The snackbar that was shown, not the newest one, which may have taken its place since.
        onUndo = model::undo,
        onGone = model::snackbarDismissed,
    )
}

/** The pickers of the form. At most one is open; which one is kept while the phone is turned. */
private enum class FormPicker { DATE, TIME }
