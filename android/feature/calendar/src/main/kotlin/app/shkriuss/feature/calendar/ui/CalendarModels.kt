package app.shkriuss.feature.calendar.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.calendar.CalendarDialogViewModel
import app.shkriuss.feature.calendar.CalendarNow
import app.shkriuss.feature.calendar.CalendarServices
import app.shkriuss.feature.calendar.CalendarSnackbars
import app.shkriuss.feature.calendar.EventFormViewModel
import app.shkriuss.feature.calendar.EventSheetViewModel
import app.shkriuss.feature.calendar.MonthViewModel
import app.shkriuss.feature.calendar.RemindersViewModel
import app.shkriuss.feature.calendar.SettingsViewModel
import app.shkriuss.feature.calendar.TimeZoneViewModel
import app.shkriuss.feature.calendar.UpcomingViewModel

/**
 * The ViewModels of Calendar's screens, made once for the activity [owner]
 * and kept while the phone is turned. Calendar has no navigation library
 * (ADR 0003, point 2): the three destinations, the event sheet, the form
 * and the dialogs are these ViewModels and the screen's saved state.
 *
 * There is one sheet, one form and one of each dialog, which every
 * destination opens. The sheet opens the form, and a save of the form can
 * ask for notifications. Each ViewModel outlives this object when the phone
 * is turned, so it holds only the one it needs, never this.
 */
class CalendarModels(owner: ViewModelStoreOwner, services: CalendarServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    /** The phone's clock for the screens. */
    val now: CalendarNow = services.now.also { it.check() }

    /** The one snackbar of Calendar. */
    val snackbars: CalendarSnackbars = services.snackbars

    /** The line about notifications, the question for them, and a tap on a notification. */
    val reminders: RemindersViewModel = ViewModelProvider(
        owner,
        viewModelFactory { initializer { RemindersViewModel(services.reminders, services.repository, services.chosenDay, services.now) } },
    )[RemindersViewModel::class.java]

    /** The event form, a bottom sheet. */
    val form: EventFormViewModel = reminders.let { reminders ->
        ViewModelProvider(
            owner,
            viewModelFactory {
                initializer { EventFormViewModel(services.repository, services.snackbars, services.now, savedWithAReminder = reminders::ask) }
            },
        )[EventFormViewModel::class.java]
    }

    private val provider = form.let { form ->
        ViewModelProvider(
            owner,
            viewModelFactory {
                initializer { EventSheetViewModel(services.repository, services.snackbars, services.now, openForm = form::open, deletes = services.scope) }
                initializer { MonthViewModel(services.repository, services.chosenDay, services.now) }
                initializer { UpcomingViewModel(services.repository, services.now) }
                initializer { TimeZoneViewModel(services.now) }
                initializer { CalendarDialogViewModel(services.repository, services.snackbars, deletes = services.scope) }
                initializer { SettingsViewModel(services.repository, services.snackbars, services.now) }
                initializer { KeysViewModel(services.keys) }
                initializer { SyncSectionViewModel(services.sync) }
            },
        )
    }

    /** The event sheet, a bottom sheet to read. */
    val sheet: EventSheetViewModel = provider[EventSheetViewModel::class.java]

    /** Month: the grid and the chosen day. */
    val month: MonthViewModel = provider[MonthViewModel::class.java]

    /** Upcoming: the next 12 months. */
    val upcoming: UpcomingViewModel = provider[UpcomingViewModel::class.java]

    /** The time zone dialog of the form, and the names of the time zones. */
    val timeZones: TimeZoneViewModel = provider[TimeZoneViewModel::class.java]

    /** The dialog of **New calendar** and of a tap on a calendar in Settings. */
    val calendarDialog: CalendarDialogViewModel = provider[CalendarDialogViewModel::class.java]

    /** Settings: the section Calendars. */
    val settings: SettingsViewModel = provider[SettingsViewModel::class.java]

    /** What Settings shows about the keys: the rows "Recovery key" and "App lock", and the note of "Backup". */
    val keys: KeysViewModel = provider[KeysViewModel::class.java]

    /** The section "Sync" of Settings. */
    val sync: SyncSectionViewModel = provider[SyncSectionViewModel::class.java]

    /** Backup and restore, and the way on once the recovery key is there. It reads the keys through [keys], so that the rows follow. */
    val backup: BackupViewModel = keys.let { keys ->
        ViewModelProvider(owner, viewModelFactory { initializer { BackupViewModel(services.backups, keys::read) } })[BackupViewModel::class.java]
    }

    /**
     * The clock is read again, so today and the time zone are right at
     * once, also if they, or the phone's language, changed while Calendar
     * was away. The line about notifications reads their state again: the
     * user can change it in Android's settings at any moment. Settings reads
     * the keys again: on the way back from a screen of `core/security` the
     * recovery key or the app lock may have changed. The section "Sync" asks
     * the Sync app again: this is also the way back from it. The activity
     * calls it each time it comes to the front.
     */
    fun check() {
        now.check()
        reminders.check()
        keys.refresh()
        sync.refresh()
    }

    /**
     * Calendar leaves the screen: a snackbar with **Undo** goes, and its
     * Undo ends (docs/apps/calendar/spec.md, "Deleting and the wipe"). The
     * activity calls it when it stops, but not for a turn of the phone.
     */
    fun leftScreen() {
        snackbars.endUndo()
    }
}
