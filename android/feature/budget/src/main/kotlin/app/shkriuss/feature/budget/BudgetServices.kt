package app.shkriuss.feature.budget

import android.app.Activity
import android.database.SQLException
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.feature.budget.data.BudgetDatabase
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Everything of Budget that lives as long as the app: its database, the
 * repository on it, the one snackbar, the clock of the screens and the
 * shown month, which Month and Entries share. The app class builds one,
 * calls [start] when the app starts, and hands it out through
 * [BudgetHost]. Nothing here is found by a lookup: the ViewModels get
 * what they need through their constructors.
 *
 * [work] runs the reads and writes off the main thread, and [zone] is the
 * phone's time zone for the screens. Tests pass their own.
 */
class BudgetServices(
    /** The app's one database. */
    val database: BudgetDatabase,
    clock: Clock,
    ids: IdSource,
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

    /**
     * Call once in the app class's `onCreate`. Off the main thread, it
     * sweeps: every deleted record that is not wiped yet is wiped, and
     * the write-ahead file is checkpointed (docs/apps/budget/spec.md,
     * "Deleting and the wipe", point 4). What fails is tried again at the
     * next start.
     */
    fun start() {
        scope.launch { sweep() }
    }

    /** The sweep of every start, which leaves alone the records of an Undo that is still open. */
    private suspend fun sweep() {
        try {
            snackbars.inTurn { openUndo -> repository.sweep(openUndo) }
        } catch (_: SQLException) {
            // Tried again at the next start (docs/apps/budget/spec.md, "A write fails").
        }
    }

    companion object {
        /** The name of the app in keys and backups (docs/apps/budget/spec.md). The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("budget")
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
