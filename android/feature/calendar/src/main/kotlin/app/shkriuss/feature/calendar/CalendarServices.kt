package app.shkriuss.feature.calendar

import android.app.Activity
import android.content.Context
import android.content.Intent
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.notify.Notify
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Everything of Calendar that lives as long as the app: its database, the
 * repository on it, the reminders, the one snackbar, the clock of the
 * screens and the day chosen in Month. The app class builds one, calls
 * [start] when the app starts, and hands it out through [CalendarHost]. It
 * gives [reminders] to the app's one `Notify`. Nothing here is found by a
 * lookup: the ViewModels get what they need through their constructors.
 *
 * [work] runs the reads and writes off the main thread, and [zone] is the
 * phone's time zone. Tests pass their own.
 */
class CalendarServices(
    context: Context,
    /** The file of [database], for the question that shows when it is damaged. */
    val databaseFile: DatabaseFile,
    /** The app's one database. */
    val database: CalendarDatabase,
    clock: Clock,
    ids: IdSource,
    /** What a tap on a reminder opens: Calendar's screen, started anew. */
    open: Intent,
    /** The app's one `Notify`. It is made with [reminders], so it is asked for only when something happens. */
    notify: () -> Notify,
    /** Where the reads and writes run. */
    val work: CoroutineContext = Dispatchers.IO,
    zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** The scope of the work that outlives a screen, such as the wipe when an Undo ends. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /** The alarms and the notifications of the events, for `Notify`, and what a tap on one is about. */
    val reminders: EventReminders =
        EventReminders(context, ReminderReads(database), ReminderMemory.of(context), { CalendarClock(clock.nowMillis(), zone()) }, open, notify)

    /** The calendars, events, single occurrences and settings. */
    val repository: CalendarRepository = CalendarRepository(database, clock, ids, background = scope, reminders = reminders)

    /** The one snackbar of Calendar, which every screen shares, and the end of its Undo. */
    val snackbars: CalendarSnackbars = CalendarSnackbars(repository, scope, work)

    /** The phone's clock for the screens: now, today and the time zone. */
    val now: CalendarNow = CalendarNow(clock, scope, zone)

    /** The day chosen in Month. Calendar starts on today. */
    val chosenDay: ChosenDay = ChosenDay(now)

    /**
     * Call once in the app class's `onCreate`. Off the main thread it
     * sweeps: every deleted record that is not wiped yet is wiped, but
     * those of an Undo that is still open, a changed occurrence that lost
     * is deleted and wiped, and the write-ahead file is checkpointed
     * (docs/apps/calendar/spec.md, "Deleting and the wipe", points 4 and
     * 6). If the sweep fails, the next end of an Undo or the next start
     * tries again ([UndoSnackbars.sweep]).
     */
    fun start() {
        scope.launch { snackbars.sweep(repository::sweep) }
    }

    companion object {
        /** The name of the app in keys and backups (docs/apps/calendar/spec.md). The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("calendar")
    }
}

/**
 * The app class of Calendar. Android creates the screens itself, so they
 * reach [CalendarServices] through the app class, as the screens of
 * `core/security` reach its `SecurityHost`.
 */
interface CalendarHost {
    /** The app's one [CalendarServices]. */
    val calendar: CalendarServices
}

/** The [CalendarServices] of the app this screen belongs to. */
val Activity.calendarServices: CalendarServices
    get() = (application as? CalendarHost ?: error("The app class must implement CalendarHost")).calendar
