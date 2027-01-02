package app.shkriuss.feature.calendar

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.SQLException
import app.shkriuss.core.backup.BackupRunner
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.security.SettingsKeys
import app.shkriuss.core.security.UnreadKeys
import app.shkriuss.core.sync.AndroidSyncApp
import app.shkriuss.core.sync.CourierAnswers
import app.shkriuss.core.sync.DataAppSync
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.sync.SyncParts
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
 * screens, the day chosen in Month, backup and restore, sync, and what
 * Settings shows about the keys. The app class builds one, calls [start]
 * when the app starts, and hands it out through [CalendarHost]. It gives
 * [reminders] to the app's one `Notify`. Nothing here is found by a lookup:
 * the ViewModels get what they need through their constructors.
 *
 * [work] runs the reads and writes and the calls of the Sync app off the
 * main thread, [zone] is the phone's time zone, and [syncApp] is the Sync
 * app on this phone. Tests pass their own.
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
    /** The app's one, made with [APP_NAME]. Its backup keys lock a backup, and its record keys seal what syncs. */
    crypto: ShkCrypto,
    /** Where the reads and writes run. */
    val work: CoroutineContext = Dispatchers.IO,
    zone: () -> ZoneId = ZoneId::systemDefault,
    syncApp: SyncApp = AndroidSyncApp(context),
) {
    /** The scope of the work that outlives a screen, such as the wipe when an Undo ends. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /** The alarms and the notifications of the events, for `Notify`, and what a tap on one is about. */
    val reminders: EventReminders =
        EventReminders(context, ReminderReads(database), ReminderMemory.of(context), { CalendarClock(clock.nowMillis(), zone()) }, open, notify)

    /**
     * The calendars, events, single occurrences and settings. After each
     * write of its own that wrote, a wipe too, the Sync app is poked, but not
     * for what sync itself took (docs/apps/calendar/spec.md, "Settings, pokes
     * and the courier provider").
     */
    val repository: CalendarRepository =
        CalendarRepository(database, clock, ids, background = scope, reminders = reminders, changed = { sync.poke() })

    /** The one snackbar of Calendar, which every screen shares, and the end of its Undo. */
    val snackbars: CalendarSnackbars = CalendarSnackbars(repository, scope, work)

    /** The phone's clock for the screens: now, today and the time zone. */
    val now: CalendarNow = CalendarNow(clock, scope, zone)

    /** The day chosen in Month. Calendar starts on today. */
    val chosenDay: ChosenDay = ChosenDay(now)

    /** Backup and restore. */
    val backups: BackupRunner = BackupRunner(
        context,
        crypto,
        APP_NAME,
        CalendarBackup(repository, snackbars),
        databaseFile,
        CalendarBackupContent(database, clock, ids, ::restoring),
        clock,
        zone,
        work,
    )

    /**
     * What Settings shows about the recovery key and the app lock. A pending
     * move of the file keys ends whenever they are read, because Calendar
     * stores no files ([CalendarBackup.files]). While it is pending, the app
     * lock cannot be turned on and no backup is made.
     */
    val keys: SettingsKeys = SettingsKeys(crypto, work, UnreadKeys.SAY_SO, moveFileKeys = { backups.finishPendingFileKeyMove() })

    private val syncContent = CalendarSyncContent(
        database,
        clock,
        ids,
        reminders,
        deleteLost = { snackbars.inTurn { openUndo -> repository.deleteLost(openUndo) } },
        checkpoint = repository::checkpointAfterSync,
    )

    /** Sync in Calendar: its state in the `sync_` tables of [database], its records sealed with the record keys of the app's `ShkCrypto`. */
    private val syncParts = SyncParts(context, database, syncContent, crypto.records, syncApp, scope, work, clock, zone)

    /** The answers of Calendar's courier provider to the Sync app. */
    val courier: CourierAnswers = syncParts.courier

    /** The Sync section of Settings, and the pokes. */
    val sync: DataAppSync = syncParts.section

    /**
     * Call once in the app class's `onCreate`. Off the main thread it
     * empties what a stopped restore left behind, reads the keys, which ends
     * a pending move of the file keys, and sweeps: every deleted record that
     * is not wiped yet is wiped, but those of an Undo that is still open, a
     * changed occurrence that lost is deleted and wiped, and the write-ahead
     * file is checkpointed (docs/apps/calendar/spec.md, "Deleting and the
     * wipe", points 4 and 6). If the sweep fails, the next end of an Undo or
     * the next start tries again ([UndoSnackbars.sweep]).
     */
    fun start() {
        backups.start(scope)
        scope.launch { keys.now() }
        scope.launch { snackbars.sweep(repository::sweep) }
    }

    /**
     * A restore, [write], and what follows it (docs/apps/calendar/spec.md,
     * "Stopped between two writes"): the sweep of every start, what this
     * phone remembers of the reminders, and the alarms. No Undo is made or
     * written in the middle of it, and no alarm or press is dealt with. The
     * turn of the snackbars comes first, as when an Undo is written.
     *
     * The records are written once [write] is done, so a sweep that the
     * database refuses must not fail the restore. It is tried once more, and
     * then at the next end of an Undo or the next start. At the end the Sync
     * app is poked, so the restored records go.
     */
    private suspend fun restoring(write: suspend () -> Map<String, String>) {
        var isSwept = false
        snackbars.inTurn { openUndo ->
            reminders.followingARestore { write().also { isSwept = trySweep(openUndo) } }
        }
        if (!isSwept) snackbars.sweep(repository::sweep)
        sync.poke()
    }

    /** Sweeps. False if the database refused it. */
    private suspend fun trySweep(openUndo: Set<String>): Boolean = try {
        repository.sweep(openUndo)
        true
    } catch (_: SQLException) {
        false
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
