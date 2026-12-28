package app.shkriuss.feature.trades

import android.app.Activity
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.feature.trades.data.TradesDatabase
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * What of Trades lives as long as the app: its database, the repository on
 * it, the one snackbar, the clock of the screens and the year that Results
 * shows. The app class builds one, calls [start] when the app starts, and
 * hands it to the screens through [TradesHost].
 */
class TradesServices(
    /** The file of [database], for the question that shows when it is damaged. */
    val databaseFile: DatabaseFile,
    /** The app's one database. */
    val database: TradesDatabase,
    clock: Clock,
    ids: IdSource,
    /** Where the reads and writes run, off the main thread. Tests pass their own. */
    val work: CoroutineContext = Dispatchers.IO,
    zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** The scope of what outlives a screen: a Save, a delete, an Undo and the wipe after it. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)

    /** The trades, their buys and sells, and the settings. */
    val repository: TradesRepository = TradesRepository(database, clock, ids, background = scope)

    /** The one snackbar, which every screen shares. */
    val snackbars: TradesSnackbars = TradesSnackbars(repository, scope, work)

    /** The phone's clock for the screens. */
    val now: TradesNow = TradesNow(clock, scope, zone)

    /** The year that Results shows. */
    val shownYear: ShownYear = ShownYear(now)

    /**
     * Call once in the app class's `onCreate`. Off the main thread it
     * wipes what a stop left deleted and not wiped, and cuts the
     * write-ahead file (docs/apps/trades/spec.md, "Deleting and the wipe",
     * points 5 and 6). If the database refuses that, the next end of an
     * Undo or the next start tries again ([UndoSnackbars.sweep]).
     */
    fun start() {
        scope.launch { snackbars.sweep(repository::sweep) }
    }

    companion object {
        /** The name of the app in keys and backups. The app class makes its `ShkCrypto` with it. */
        val APP_NAME: AppName = AppName.of("trades")
    }
}

/** The app class of Trades. Android makes the screens itself, so they reach [TradesServices] through it. */
interface TradesHost {
    /** The app's one [TradesServices]. */
    val trades: TradesServices
}

/** The [TradesServices] of the app that this screen belongs to. */
val Activity.tradesServices: TradesServices
    get() = (application as? TradesHost ?: error("The app class must implement TradesHost")).trades
