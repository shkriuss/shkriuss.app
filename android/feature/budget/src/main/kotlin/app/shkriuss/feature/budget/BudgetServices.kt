package app.shkriuss.feature.budget

import android.app.Activity
import android.content.Context
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.feature.budget.data.BudgetDatabase
import java.io.File
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Everything of Budget that lives as long as the app: its database, the
 * repository on it, the one snackbar, the clock of the screens, the
 * shown month, which Month and Entries share, and backup and restore. The
 * app class builds one, calls [start] when the app starts, and hands it
 * out through [BudgetHost]. Nothing here is found by a lookup: the
 * ViewModels get what they need through their constructors.
 *
 * [crypto] is the app's one `ShkCrypto`, made with [APP_NAME]: its backup
 * keys lock a backup. [work] runs the reads and writes and the reads of
 * the keys off the main thread, and [zone] is the phone's time zone for
 * the screens. Tests pass their own.
 */
class BudgetServices(
    context: Context,
    /** The app's one database. */
    val database: BudgetDatabase,
    clock: Clock,
    ids: IdSource,
    crypto: ShkCrypto,
    /** Where the reads and writes run. */
    val work: CoroutineContext = Dispatchers.IO,
    zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** The scope of the work that outlives a screen, such as the wipe when an Undo ends. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /** The categories, entries, limits and settings. */
    val repository: BudgetRepository = BudgetRepository(database, clock, ids, background = scope)

    /** The one snackbar of Budget, which every screen shares, and the end of its Undo. */
    val snackbars: BudgetSnackbars = BudgetSnackbars(repository, scope, work)

    /** The phone's clock for the screens: today, this month, and a shown month that follows it. */
    val now: BudgetNow = BudgetNow(clock, scope, zone)

    /** The month that Month and Entries show. Budget starts on this month. */
    val shownMonth: ShownMonth = ShownMonth(now)

    /** Backup and restore, and what Settings shows about the recovery key and the app lock. */
    val backups: BudgetBackups = BudgetBackups(
        Backups(
            context.contentResolver,
            crypto.backups,
            APP_NAME,
            // After a restore, the sweep of every start wipes what is deleted and checkpoints (spec, "Backup contents", point 3).
            BudgetBackupContent(database, clock, ids) { snackbars.sweep() },
            // In the no-backup files folder, next to the keys, and not in the cache folder, which Android may empty
            // at any time (docs/architecture/backup-format.md, "Staging").
            File(context.noBackupFilesDir, STAGING_FOLDER),
            clock,
            work,
        ),
        crypto,
        repository,
        snackbars,
        clock,
        zone,
        work,
    )

    /**
     * Call once in the app class's `onCreate`. It calls `Backups.start()`,
     * which empties what a restore left behind when the app stopped in the
     * middle of it. Then, off the main thread, it finishes a pending move
     * of the file keys, which Budget may do because it stores no files
     * (docs/apps/budget/spec.md, "As in Water, Tasks and Notes", files),
     * and it sweeps: every deleted record that is not wiped yet is wiped,
     * but those of an Undo that is still open, and the write-ahead file is
     * checkpointed (spec, "Deleting and the wipe", point 4). If the sweep
     * fails, the next end of an Undo or the next start tries again
     * ([BudgetSnackbars.sweep]).
     */
    fun start() {
        backups.start()
        scope.launch { backups.keys() }
        scope.launch { snackbars.sweep() }
    }

    companion object {
        /** The name of the app in keys and backups (docs/apps/budget/spec.md). The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("budget")

        /** The folder a restore puts a backup aside in, until the whole of it was checked. Only `Backups` uses it. */
        private const val STAGING_FOLDER = "shk-restore"
    }
}

/**
 * The app class of Budget. Android creates the screens itself, so they
 * reach [BudgetServices] through the app class, as the screens of
 * `core/security` reach its `SecurityHost`.
 */
interface BudgetHost {
    /** The app's one [BudgetServices]. */
    val budget: BudgetServices
}

/** The [BudgetServices] of the app this screen belongs to. */
val Activity.budgetServices: BudgetServices
    get() = (application as? BudgetHost ?: error("The app class must implement BudgetHost")).budget
