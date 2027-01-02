package app.shkriuss.feature.calendar.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.backup.BackupSectionContent
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.security.DamagedFileSection
import app.shkriuss.core.security.RecoveryKeyFirstNeedState
import app.shkriuss.core.security.SecuritySectionContent
import app.shkriuss.core.sync.SyncSectionContent
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.ShownGroup

/**
 * Settings (docs/apps/calendar/spec.md, "Settings"): one column of items
 * under section headers. The section **Calendars** has a row for My
 * calendar, for each calendar of the user, for the Georgian public holidays
 * and for the Orthodox feasts, each with the tick that shows or hides it,
 * and **New calendar**. Then Backup, Sync and Security, whose rows start
 * [firstNeed], and About, with [versionName], the version name of the
 * installed app, such as `1.0.0`, and Licences, which [onLicences] opens.
 * The [snackbar] says when a tick could not be saved, and offers **Undo**
 * for a deleted calendar.
 */
@Composable
internal fun SettingsContent(
    models: CalendarModels,
    versionName: String,
    snackbar: ShkSnackbarHostState?,
    firstNeed: RecoveryKeyFirstNeedState,
    onLicences: () -> Unit,
) {
    val keys by models.keys.state.collectAsState()
    val sync by models.sync.state.collectAsState()
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.calendar_settings)) }, scrollable = true, snackbarHostState = snackbar) {
        DamagedFileSection(models.databaseFile, CalendarDamagedFile)
        ShkSectionHeader(stringResource(R.string.calendar_section_calendars))
        CalendarsSection(models)

        // Nothing until the keys were read once, so no row says "Not set up" for a moment in an app that has its recovery key.
        // The three sections show together, so that none comes in above a row a finger is on.
        keys?.takeIf { sync.loaded }?.let {
            BackupSectionContent(it.recoveryKey, firstNeed)
            SyncSectionContent(sync, models.sync, firstNeed, stringResource(R.string.calendar_app_name))
            SecuritySectionContent(it, firstNeed)
        }

        ShkSectionHeader(stringResource(R.string.calendar_section_about))
        ShkListItem(headline = stringResource(R.string.calendar_version), supportingText = versionName)
        ShkListItem(headline = stringResource(DesignR.string.shk_licences), onClick = onLicences)
    }
}

/** The rows of the section **Calendars**. While one of the user's events is hidden, a line says that those still remind. */
@Composable
private fun CalendarsSection(models: CalendarModels) {
    val screen by models.settings.state.collectAsState()
    val settings = models.settings
    when {
        !screen.loaded -> return
        screen.failed -> {
            ShkErrorState(title = stringResource(R.string.calendar_could_not_open))
            return
        }
    }
    CalendarItem(
        name = stringResource(R.string.calendar_my_calendar),
        colour = CalendarColour.TEAL,
        shown = screen.groups.mine,
        onFlip = { settings.flipShown(ShownGroup.MINE) },
    )
    screen.calendars.forEach { calendar ->
        CalendarItem(
            name = calendar.name,
            colour = calendar.colour,
            shown = calendar.shown,
            onFlip = { settings.flipShown(calendar.id) },
            onEdit = { models.calendarDialog.openEdit(calendar) },
        )
    }
    CalendarItem(
        name = stringResource(R.string.calendar_georgian_holidays),
        colour = null,
        shown = screen.groups.holidays,
        onFlip = { settings.flipShown(ShownGroup.HOLIDAYS) },
    )
    CalendarItem(
        name = stringResource(R.string.calendar_orthodox_feasts),
        colour = null,
        shown = screen.groups.feasts,
        onFlip = { settings.flipShown(ShownGroup.FEASTS) },
    )
    if (screen.hidesEvents) QuietLine(stringResource(R.string.calendar_hidden_still_reminds))
    ShkTextButton(text = stringResource(R.string.calendar_new_calendar), onClick = { models.calendarDialog.openNew(screen.calendars) })
}

/**
 * One row of **Calendars**: its tick, the mark of its [colour], if it has
 * one, and its [name]. TalkBack reads it as one item with its state, "Work,
 * blue, shown", and offers "Show" or "Hide", and "Edit" where a tap opens
 * the calendar dialog.
 */
@Composable
private fun CalendarItem(name: String, colour: CalendarColour?, shown: Boolean, onFlip: () -> Unit, onEdit: (() -> Unit)? = null) {
    val format = rememberCalendarFormat()
    val spoken = if (colour == null) name else format.calendarSpoken(name, stringResource(colour.nameRes))
    val edit = stringResource(R.string.calendar_edit)
    ShkListItem(
        headline = name,
        mark = colour?.mark,
        checked = shown,
        onCheckedChange = { onFlip() },
        checkedDescription = stringResource(if (shown) R.string.calendar_shown else R.string.calendar_not_shown),
        checkActionLabel = stringResource(if (shown) R.string.calendar_hide else R.string.calendar_show),
        onClick = onEdit,
        modifier = Modifier.semantics {
            contentDescription = spoken
            if (onEdit != null) {
                onClick(label = edit) {
                    onEdit()
                    true
                }
            }
        },
    )
}
