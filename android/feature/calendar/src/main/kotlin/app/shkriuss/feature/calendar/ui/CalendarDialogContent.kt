package app.shkriuss.feature.calendar.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkRadioButton
import app.shkriuss.core.design.ShkRadioGroup
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.CalendarDialog
import app.shkriuss.feature.calendar.CalendarDialogViewModel
import app.shkriuss.feature.calendar.CalendarLimits
import app.shkriuss.feature.calendar.CalendarProblem
import app.shkriuss.feature.calendar.R

/**
 * The calendar dialog, "New calendar" or "Edit calendar"
 * (docs/apps/calendar/spec.md, "The calendar dialog"), or in its place the
 * question of its **Delete**. Nothing shows while [model] is closed.
 */
@Composable
internal fun CalendarDialogContent(model: CalendarDialogViewModel) {
    val dialog by model.state.collectAsState()
    val open = dialog ?: return
    val format = rememberCalendarFormat()
    val deletes = open.deletes
    if (deletes == null) NameAndColour(open, model, format) else DeleteCalendarDialog(open, deletes.size, model, format)
}

/**
 * **Name** and **Colour**, with **Save**, **Cancel** and, when editing,
 * **Delete**. Save checks the name first: a wrong name, the 20 calendars,
 * or a write that failed, says so under the field, and the dialog stays
 * open. The keyboard opens on the field for a new calendar only, and is
 * asked not to learn the name.
 */
@Composable
private fun NameAndColour(open: CalendarDialog, model: CalendarDialogViewModel, format: CalendarFormat) {
    val field = remember { FocusRequester() }
    ShkDialog(
        title = stringResource(if (open.isEdit) R.string.calendar_edit_calendar else R.string.calendar_new_calendar),
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_save), onClick = model::save, closesDialog = false),
        dismissAction = ShkDialogAction(text = stringResource(R.string.calendar_cancel), onClick = {}),
        otherAction = if (open.isEdit) {
            ShkDialogAction(text = stringResource(R.string.calendar_delete), onClick = model::delete, closesDialog = false)
        } else {
            null
        },
        onDismissRequest = model::cancel,
    ) {
        ShkTextField(
            value = open.name,
            onValueChange = model::onNameChange,
            label = stringResource(R.string.calendar_name),
            errorText = open.problem?.let { problemText(it, format) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { model.save() }),
            modifier = Modifier.focusRequester(field),
            // The name is the user's own text: the keyboard is asked not to learn it (spec, "The calendar dialog", point 1).
            keyboardLearns = false,
        )
        ShkSectionHeader(stringResource(R.string.calendar_colour))
        ShkRadioGroup {
            CalendarColour.entries.forEach { colour ->
                ShkRadioButton(
                    text = stringResource(colour.nameRes),
                    selected = open.colour == colour,
                    onClick = { model.onColourChange(colour) },
                    mark = colour.mark,
                )
            }
        }
        Spacer(Modifier.height(ShkSpacing.Small))
        // In the dialog's own window, once the field is in it.
        if (!open.isEdit) LaunchedEffect(Unit) { field.requestFocus() }
    }
}

/** The words under the field **Name**. */
@Composable
private fun problemText(problem: CalendarProblem, format: CalendarFormat): String = when (problem) {
    CalendarProblem.EMPTY -> stringResource(R.string.calendar_name_empty)
    CalendarProblem.TOO_LONG -> format.plural(R.plurals.calendar_name_too_long, CalendarLimits.MOST_NAME)
    CalendarProblem.TOO_MANY -> format.plural(R.plurals.calendar_calendars_limit, CalendarLimits.MOST_CALENDARS)
    CalendarProblem.COULD_NOT_SAVE -> stringResource(R.string.calendar_calendar_not_saved)
}

/** "Delete the calendar Work?", with "This deletes its 23 events." or "It has no events.", and **Delete** and **Cancel**. */
@Composable
private fun DeleteCalendarDialog(open: CalendarDialog, events: Int, model: CalendarDialogViewModel, format: CalendarFormat) {
    ShkDialog(
        // The name as it is stored. What was typed since is not saved.
        title = stringResource(R.string.calendar_delete_calendar_question, open.stored?.name.orEmpty()),
        text = if (events == 0) stringResource(R.string.calendar_delete_calendar_none) else format.plural(R.plurals.calendar_delete_calendar_events, events),
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_delete), onClick = model::confirmDelete, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.calendar_cancel), onClick = {}),
        onDismissRequest = model::cancelDelete,
    )
}
