package app.shkriuss.feature.calendar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.EventSheet
import app.shkriuss.feature.calendar.EventSheetViewModel
import app.shkriuss.feature.calendar.OwnZone
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.WhichDates
import java.time.ZoneId

/**
 * The event sheet, a bottom sheet at every width (docs/apps/calendar/spec.md,
 * "The event sheet"): what the event holds, to read, with **Edit** and
 * **Delete**, and the dialog that asks which dates are meant. Nothing in
 * its texts is a link. A long note scrolls with the sheet. It has the
 * [snackbar] of Calendar while it is in front, so an **Undo** stays in
 * reach.
 */
@Composable
internal fun EventSheetContent(models: CalendarModels, snackbar: ShkSnackbarHostState?) {
    val model = models.sheet
    val sheet by model.state.collectAsState()
    val clock by models.now.reading.collectAsState()
    val zones by models.timeZones.state.collectAsState()
    val format = rememberCalendarFormat()
    // The sheet slides down after it closes. Until then it shows what it showed.
    var shown by remember { mutableStateOf(sheet) }
    if (sheet != null) shown = sheet
    ShkBottomSheet(
        visible = sheet != null,
        onDismissRequest = model::close,
        title = shown?.opened?.item?.title,
        snackbarHostState = snackbar,
    ) {
        shown?.let { SheetParts(it, format, clock.zone, cityOf = { zone -> zones.zones?.cityOf(zone) ?: zone }, model) }
        if (snackbar != null) SnackbarRoom(models.snackbars)
    }
    sheet?.let { open -> open.asks?.let { WhichDatesDialog(it, format.shortDay(open.opened.originalDay, clock.today), model) } }
}

/** What the event of [sheet] holds, from its time to its note, each part only if there is one, and the two buttons. */
@Composable
private fun SheetParts(sheet: EventSheet, format: CalendarFormat, phone: ZoneId, cityOf: (String) -> String, model: EventSheetViewModel) {
    val item = sheet.opened.item
    val quiet = ShkTheme.colors.textSecondary
    ShkText(format.whenItIs(sheet.occurrence, phone))
    when (val zone = sheet.ownZone) {
        is OwnZone.OtherTimes -> ShkText(stringResource(R.string.calendar_time_in, format.elsewhere(zone.times), cityOf(zone.zone)), color = quiet)
        is OwnZone.Unknown -> ShkText(stringResource(R.string.calendar_zone_not_known, zone.zone), color = quiet)
        null -> Unit
    }
    val repeat = item.timing.repeat
    when {
        item.changedDay != null -> ShkText(stringResource(R.string.calendar_changed_on_its_own), color = quiet)
        repeat != null -> ShkText(format.repeat(repeat), color = quiet)
    }
    Spacer(Modifier.height(ShkSpacing.Small))
    if (item.place.isNotEmpty()) ShkListItem(headline = stringResource(R.string.calendar_place), supportingText = item.place)
    ShkListItem(
        headline = stringResource(R.string.calendar_calendar),
        supportingText = format.calendarName(sheet.opened.calendar),
        mark = (sheet.opened.calendar?.colour ?: CalendarColour.TEAL).mark,
    )
    if (item.reminders.isNotEmpty()) {
        ShkListItem(
            headline = stringResource(R.string.calendar_reminders),
            supportingText = item.reminders.joinToString("\n") { format.reminder(it, item.timing.span.allDay) },
        )
    }
    if (item.note.isNotEmpty()) ShkListItem(headline = stringResource(R.string.calendar_note), supportingText = item.note)
    Spacer(Modifier.height(ShkSpacing.Large))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, alignment = Alignment.End),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
    ) {
        ShkTextButton(text = stringResource(R.string.calendar_delete), onClick = model::delete)
        ShkFilledButton(text = stringResource(R.string.calendar_edit), onClick = model::edit)
    }
    Spacer(Modifier.height(ShkSpacing.Large))
}

/**
 * "Edit the event" or "Delete the event", for an event with more than one
 * date: **Only Mon 16 Nov**, [date], and **All dates**, which for a delete
 * says under it what else goes. **Cancel** is the only button.
 */
@Composable
private fun WhichDatesDialog(asks: WhichDates, date: String, model: EventSheetViewModel) {
    val deletes = asks == WhichDates.DELETE
    ShkDialog(
        title = stringResource(if (deletes) R.string.calendar_delete_the_event else R.string.calendar_edit_the_event),
        confirmAction = ShkDialogAction(text = stringResource(R.string.calendar_cancel), onClick = {}),
        onDismissRequest = model::cancelQuestion,
    ) {
        ShkListItem(headline = stringResource(R.string.calendar_only_date, date), onClick = model::onlyThisDate)
        ShkListItem(
            headline = stringResource(R.string.calendar_all_dates),
            supportingText = if (deletes) stringResource(R.string.calendar_all_dates_delete) else null,
            onClick = model::allDates,
        )
    }
}
