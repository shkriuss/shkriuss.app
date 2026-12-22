package app.shkriuss.feature.reminders

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.SQLException
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.sync.AndroidSyncApp
import app.shkriuss.core.sync.CourierAnswers
import app.shkriuss.core.sync.DataAppSync
import app.shkriuss.core.sync.SyncApp
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.io.File
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Everything of Reminders that lives as long as the app: its database,
 * the phone's clock and time zone, the clock for the screens, the
 * phone-only entries, the repository on them, the notifications, backup
 * and restore, and sync. The app class builds one, calls [start] when the
 * app starts, and hands it out through [RemindersHost]. Nothing here is
 * found by a lookup: the ViewModels get what they need through their
 * constructors.
 *
 * [open] is the screen a tap on a notification opens. [notify] gives the
 * app's one `Notify`, which the app class builds with [alarms], so it is
 * read only when a notification needs it. [crypto] is the app's one
 * `ShkCrypto`, made with [APP_NAME]: its backup keys lock a backup, and
 * its record keys seal what syncs. [syncApp] is the Sync app on this
 * phone. [work] runs the work on the phone-only file, the reads of the
 * keys and the calls of the Sync app, off the main thread. Tests pass
 * their own, and a [zone] they control.
 */
class RemindersServices(
    context: Context,
    /** The file of [database], for the question that shows when it is damaged. */
    val databaseFile: DatabaseFile,
    /** The app's one database. */
    val database: RemindersDatabase,
    clock: Clock,
    ids: IdSource,
    open: Intent,
    notify: () -> Notify,
    crypto: ShkCrypto,
    zone: () -> ZoneId = ZoneId::systemDefault,
    work: CoroutineContext = Dispatchers.IO,
    syncApp: SyncApp = AndroidSyncApp(context),
) {
    private val scope = CoroutineScope(SupervisorJob() + work)

    /**
     * The one lock that the handler of an alarm, a press of a button, the
     * source of the alarms and the work on the phone-only file after each
     * write take turns on (docs/apps/reminders/spec.md, "How Reminders
     * uses core/notify", point 3).
     */
    private val turns = Mutex()

    /** The phone's clock and time zone. */
    val time: RemindersTime = RemindersTime(clock, zone)

    /** The clock for every screen: the one source that the ViewModels observe. */
    val now: RemindersNow = RemindersNow(time, scope)

    /** What this phone remembers of each reminder: its mark, its snooze and its notification on screen. */
    private val book = ReminderBook.of(context)

    /**
     * The reminders, and the phone-only entries that each write changes.
     * After every change, the notifications follow, and the Sync app is
     * poked, but not for what sync itself took (docs/apps/reminders/spec.md,
     * "Pokes").
     */
    val repository: RemindersRepository =
        RemindersRepository(
            database,
            clock,
            ids,
            time,
            book,
            turns,
            work,
            // A write of its own moved the entries: what sync kept of these reminders is followed no more.
            entriesMoved = { moved -> syncContent.forget(moved) },
        ) { change ->
            alarms.afterChange(change)
            if (change.pokesSync) sync.poke()
        }

    /** The notifications: the app's `AlarmSource`, `AlarmHandler` and `ButtonHandler`. */
    val alarms: RemindersAlarms = RemindersAlarms(context, repository, time, book, turns, open, notify, work)

    /** Backup and restore, and what Settings shows about the recovery key and the app lock. */
    val backups: RemindersBackups = RemindersBackups(
        Backups(
            context.contentResolver,
            crypto.backups,
            APP_NAME,
            // After a restore, the reminders it took count from that moment, and the notifications follow.
            RemindersBackupContent(database, clock, ids) { write -> repository.restore(write = write) },
            // In the no-backup files folder, next to the keys, and not in the cache folder, which Android may empty
            // at any time (docs/architecture/backup-format.md, "Staging").
            File(context.noBackupFilesDir, STAGING_FOLDER),
            clock,
            work,
        ),
        crypto,
        time,
        clock,
        zone,
        work,
    )

    /**
     * Sync in Reminders: its state in the `sync_` tables of [database], its
     * records sealed with the record keys of [crypto]. After each page of a
     * fetch the entries and the notifications follow what came
     * (docs/apps/reminders/spec.md, "Every phone reminds").
     */
    private val syncContent = RemindersSyncContent(database, clock, ids) { taken, stillKept, written ->
        repository.afterSync(taken, stillKept = stillKept, written = written)
    }

    private val syncClient = SyncClient(
        database,
        syncContent,
        SyncKeys.ofSealer(crypto.records),
        clock,
        // Reminders fetches no streams, so nothing is ever written here. In the no-backup files folder, as sync's state.
        File(context.noBackupFilesDir, FETCH_FOLDER),
    )

    /** The answers of Reminders' courier provider to the Sync app. */
    val courier: CourierAnswers = CourierAnswers(syncClient)

    /** The Sync section of Settings, and the pokes. */
    val sync: DataAppSync = DataAppSync(syncClient, syncApp, scope, work, clock, zone)

    /**
     * Call once in the app class's `onCreate`. It calls `Backups.start()`,
     * which empties what a restore left behind when the app stopped in the
     * middle of it. Then, off the main thread, it finishes a pending move
     * of the file keys, which Reminders may do because it stores no files
     * (docs/apps/reminders/spec.md, "As in Water", files), and repairs the
     * reminders that an older version stored with a time outside the
     * limits. If it repaired any, it pokes the Sync app.
     *
     * Returns the job of the repair. The app does not wait for it; a test
     * does.
     */
    fun start(): Job {
        backups.start()
        scope.launch { backups.keys() }
        return scope.launch {
            try {
                if (repository.repairRecordsOutsideLimits() > 0) sync.poke()
            } catch (_: SQLException) {
                // The reminders repaired so far stay so. The next start repairs the rest.
            }
        }
    }

    companion object {
        /** The name of the app in keys and backups (docs/apps/reminders/spec.md). The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("reminders")

        /** The folder a restore puts a backup aside in, until the whole of it was checked. Only `Backups` uses it. */
        private const val STAGING_FOLDER = "shk-restore"

        /** The folder where sync would put a stream while it is fetched. Reminders has none, so it stays empty. */
        private const val FETCH_FOLDER = "shk-sync-fetch"
    }
}

/**
 * The app class of Reminders. Android creates the screens itself, so they
 * reach [RemindersServices] through the app class, as the screens of
 * `core/security` reach its `SecurityHost`.
 */
interface RemindersHost {
    /** The app's one [RemindersServices]. */
    val reminders: RemindersServices
}

/** The [RemindersServices] of the app this screen belongs to. */
val Activity.remindersServices: RemindersServices
    get() = (application as? RemindersHost ?: error("The app class must implement RemindersHost")).reminders
