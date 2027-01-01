package app.shkriuss.feature.calendar.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.backup.BackupFlow
import app.shkriuss.core.backup.BackupWords
import app.shkriuss.core.design.ShkDestination
import app.shkriuss.core.design.ShkLicencesScreen
import app.shkriuss.core.design.ShkNavigationScaffold
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkUndoSnackbar
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.core.security.rememberRecoveryKeyFirstNeedState
import app.shkriuss.feature.calendar.CalendarLimits
import app.shkriuss.feature.calendar.CalendarMessage
import app.shkriuss.feature.calendar.CalendarSnackbars
import app.shkriuss.feature.calendar.HiddenCalendar
import app.shkriuss.feature.calendar.Licences
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.Undo
import app.shkriuss.feature.calendar.offeredUndo

/**
 * Every screen of Calendar (docs/apps/calendar/spec.md, "Screens"): Month,
 * Upcoming and Settings, in a navigation bar under 600dp and a rail from
 * 600dp. Month is the start screen.
 *
 * - Each destination keeps its scroll position when the user switches
 *   between them. Changing the destination ends the **Undo** of a snackbar.
 * - Back from Upcoming or Settings goes to Month. A sheet, a form, a
 *   dialog or Licences closes first. Back from Month leaves the app.
 * - The one snackbar of Calendar shows on the screen in front, or on the
 *   sheet that is open over it.
 * - The event sheet, the event form and the dialogs, also those of a
 *   backup and a restore ([BackupFlow]), are drawn once, after the
 *   destinations, and in the order in which one opens another, so each
 *   comes over what opened it.
 *
 * After a tap on a notification the day and the sheet of its event open
 * (spec, "The notification", point 3). They are looked up when this is
 * first drawn, that is after the app lock, and once no dialog of a backup
 * or a restore shows.
 *
 * There is no navigation library (ADR 0003, point 2): the chosen
 * destination is saved state, and the sheet, the form and the dialogs are
 * in the [CalendarModels]. The activity puts this in `DataAppGate`, and
 * every sheet and dialog of Calendar is drawn from inside it. [versionName]
 * is the version name of the installed app, such as `1.0.0`.
 */
@Composable
fun CalendarScreens(models: CalendarModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(CalendarDestination.MONTH) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val go = { to: CalendarDestination ->
        if (to != destination) {
            models.snackbars.endUndo()
            destination = to
        }
    }
    // Drawn only after the app lock. What a tapped notification is about is looked up, and its sheet opens, only once no dialog
    // of a backup or a restore shows: the sheet would lie over that dialog, and its Delete would change what the backup reads.
    LaunchedEffect(models) {
        models.backup.untilNoDialogShows()
        models.reminders.unlocked(models.sheet::open)
    }
    // Licences has a Back of its own.
    BackHandler(enabled = destination != CalendarDestination.MONTH) { go(CalendarDestination.MONTH) }
    val snackbar = rememberShkSnackbarHostState()
    CalendarSnackbar(models.snackbars, snackbar)
    // A sheet covers the bottom of the screen, so the one in front has the snackbar. One place at a time: TalkBack announces it once.
    val inFront = sheetInFront(models)
    val onScreen = snackbar.takeIf { inFront == null }
    val saved = rememberSaveableStateHolder()
    val firstNeed = rememberRecoveryKeyFirstNeedState()
    ShkNavigationScaffold(
        destinations = CalendarDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
        selectedIndex = destination.ordinal,
        onSelect = { go(CalendarDestination.entries[it]) },
    ) {
        val licences = destination == CalendarDestination.SETTINGS && licencesOpen
        // Licences has a saved state of its own, so Settings keeps its scroll position under it.
        saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
            when (destination) {
                CalendarDestination.MONTH -> MonthContent(models, onScreen)
                CalendarDestination.UPCOMING -> UpcomingContent(models, onScreen)
                CalendarDestination.SETTINGS -> if (licences) {
                    ShkLicencesScreen(stringResource(R.string.calendar_app_name), Licences.parts, onBack = { licencesOpen = false })
                } else {
                    SettingsContent(models, versionName, onScreen, firstNeed, onLicences = { licencesOpen = true })
                }
            }
        }
    }
    EventSheetContent(models, snackbar.takeIf { inFront == CalendarSheet.EVENT })
    EventFormSheet(models, snackbar.takeIf { inFront == CalendarSheet.FORM })
    CalendarDialogContent(models.calendarDialog)
    NotificationQuestion(models.reminders)
    // Settings has no section "Sync" yet, so nothing starts the way on for sync.
    BackupFlow(models.backup, firstNeed, CalendarBackupWords, goOnWithSync = {})
}

/** The words of Calendar in the dialogs of a backup and a restore, which `core/backup` draws. */
private val CalendarBackupWords = BackupWords(
    appName = R.string.calendar_app_name,
    counted = R.plurals.calendar_event_count,
    notWiped = R.string.calendar_backup_not_wiped_text,
    files = null,
)

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

/** The bottom sheets of Calendar. */
private enum class CalendarSheet { EVENT, FORM }

/**
 * The sheet that is in front, or null for none. The form is not from the
 * press on **Save** on, since "Event added" belongs to the screen, nor
 * while "Discard your changes?" hides it.
 */
@Composable
private fun sheetInFront(models: CalendarModels): CalendarSheet? {
    val sheet = models.sheet.state.collectAsState()
    val screen = models.form.state.collectAsState()
    // Typing in the form does not draw the screen under it again.
    return remember(sheet, screen) {
        derivedStateOf {
            val form = screen.value.form
            when {
                form != null -> CalendarSheet.FORM.takeUnless { form.saving || form.asksDiscard }
                sheet.value != null -> CalendarSheet.EVENT
                else -> null
            }
        }
    }.value
}

/** The three destinations of Calendar, in the order the navigation shows them. */
private enum class CalendarDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    MONTH(R.string.calendar_month, R.drawable.calendar_icon_month),
    UPCOMING(R.string.calendar_upcoming, R.drawable.calendar_icon_upcoming),
    SETTINGS(R.string.calendar_settings, R.drawable.calendar_icon_settings),
}

/**
 * Shows the snackbar of [snackbars] in [host], and tells it how it went:
 * **Undo** pressed, or gone by itself. A snackbar that another one
 * replaces goes at once. TalkBack announces it with its action.
 */
@Composable
private fun CalendarSnackbar(snackbars: CalendarSnackbars, host: ShkSnackbarHostState) {
    // Each showing once, also the same words shown again.
    val showing by snackbars.showing.collectAsState()
    val format = rememberCalendarFormat()
    ShkUndoSnackbar(
        host = host,
        snackbar = showing,
        message = { messageText(it.message, format) },
        offersUndo = { it.message.offeredUndo != null },
        // The Undo of this snackbar, not of one that may have taken its place since the press.
        onUndo = { snackbars.undo(it.message) },
        onGone = { snackbars.gone(it.message) },
    )
}

/** The words of the snackbar [message] (docs/apps/calendar/spec.md, "Screens" and "A write fails"). */
@Composable
private fun messageText(message: CalendarMessage, format: CalendarFormat): String = when (message) {
    is CalendarMessage.EventAdded -> when (val hidden = message.hiddenIn) {
        null -> stringResource(R.string.calendar_event_added)
        HiddenCalendar.Mine -> stringResource(R.string.calendar_event_added_hidden, format.calendarName(null))
        is HiddenCalendar.Own -> stringResource(R.string.calendar_event_added_hidden, hidden.calendar.name)
    }
    is CalendarMessage.Deleted -> when (message.undo.action) {
        Undo.Action.EVENT_DELETED -> stringResource(R.string.calendar_event_deleted)
        Undo.Action.DATE_DELETED -> stringResource(R.string.calendar_date_deleted)
        Undo.Action.CALENDAR_DELETED -> stringResource(R.string.calendar_calendar_deleted)
    }
    CalendarMessage.CouldNotChange -> stringResource(R.string.calendar_could_not_change)
    // The same words, and Undo with them: the press can be tried again.
    is CalendarMessage.UndoFailed -> stringResource(R.string.calendar_could_not_change)
    CalendarMessage.SettingNotSaved -> stringResource(R.string.calendar_setting_not_saved)
    CalendarMessage.TooManyEvents -> format.plural(R.plurals.calendar_events_limit, CalendarLimits.MOST_EVENTS)
    CalendarMessage.TooManyDates -> format.plural(R.plurals.calendar_single_dates_limit, CalendarLimits.MOST_SINGLE_DATES)
}
