package app.shkriuss.feature.trades.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import app.shkriuss.feature.trades.Licences
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.Side
import app.shkriuss.feature.trades.TradesLimits
import app.shkriuss.feature.trades.TradesMessage
import app.shkriuss.feature.trades.TradesSnackbars
import app.shkriuss.feature.trades.Undo

/**
 * Every screen of Trades (docs/apps/trades/spec.md, "Screens"): Trades,
 * Results and Settings, in a navigation bar under 600dp and a rail from
 * 600dp. Trades is the start screen.
 *
 * - Each destination keeps its scroll position, and Trades its open trade,
 *   when the user switches between them. Changing the destination ends the
 *   **Undo** of a snackbar.
 * - Back from Results or Settings goes to Trades. A form, a dialog, a
 *   trade open in place of the list, or Licences closes first. Back from
 *   the list leaves the app.
 * - The one snackbar of Trades shows on the screen in front, or on the
 *   sheet of an open form.
 * - The forms, the currency dialog, and the dialogs of a backup and a
 *   restore ([BackupFlow]) are drawn once, after the destinations, so each
 *   stays open over whatever shows.
 *
 * There is no navigation library (ADR 0003, point 2): the chosen
 * destination is saved state, and the open trade, the forms and the
 * dialogs are in the [TradesModels]. The activity puts this in
 * `DataAppGate`, and every sheet, dialog and menu of Trades is drawn from
 * inside it. [versionName] is the version name of the installed app, such
 * as `1.0.0`.
 */
@Composable
fun TradesScreens(models: TradesModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(TradesDestination.TRADES) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val go = { to: TradesDestination ->
        if (to != destination) {
            models.snackbars.endUndo()
            destination = to
        }
    }
    LaunchedEffect(models) { models.closeDialogsWithTheirForms() }
    // Back from Results or Settings goes to Trades. An open trade and Licences each have a Back of their own.
    BackHandler(enabled = destination != TradesDestination.TRADES) { go(TradesDestination.TRADES) }
    val snackbar = rememberShkSnackbarHostState()
    TradesSnackbar(models.snackbars, snackbar)
    val place = remember(snackbar) { SnackbarPlace(snackbar) }
    val saved = rememberSaveableStateHolder()
    val firstNeed = rememberRecoveryKeyFirstNeedState()
    ShkNavigationScaffold(
        destinations = TradesDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
        selectedIndex = destination.ordinal,
        onSelect = { go(TradesDestination.entries[it]) },
    ) {
        val licences = destination == TradesDestination.SETTINGS && licencesOpen
        // Licences has a saved state of its own, so Settings keeps its scroll position under it.
        saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
            when (destination) {
                TradesDestination.TRADES -> TradesContent(models, place.onScreen)
                TradesDestination.RESULTS -> ResultsContent(models.results, place.onScreen)
                TradesDestination.SETTINGS -> if (licences) {
                    ShkLicencesScreen(stringResource(R.string.trades_app_name), Licences.parts, onBack = { licencesOpen = false })
                } else {
                    SettingsContent(models, versionName, place.onScreen, firstNeed, onLicences = { licencesOpen = true })
                }
            }
        }
    }
    TradeForms(models, place)
    // Settings has no section "Sync" yet, so nothing starts the way on for sync.
    BackupFlow(models.backup, firstNeed, TradesBackupWords, goOnWithSync = {})
}

/** The words of Trades in the dialogs of a backup and a restore, which `core/backup` draws. */
private val TradesBackupWords = BackupWords(
    appName = R.string.trades_app_name,
    counted = R.plurals.trades_trade_count,
    notWiped = R.string.trades_backup_not_wiped_text,
    files = null,
)

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

/** The three destinations of Trades, in the order the navigation shows them. */
private enum class TradesDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    TRADES(R.string.trades_trades, R.drawable.trades_icon_trades),
    RESULTS(R.string.trades_results, R.drawable.trades_icon_results),
    SETTINGS(R.string.trades_settings, R.drawable.trades_icon_settings),
}

/**
 * Shows the snackbar of [snackbars] in [host], and tells it how it went:
 * **Undo** pressed, or gone by itself. A snackbar that another one
 * replaces goes at once. TalkBack announces it with its action.
 */
@Composable
private fun TradesSnackbar(snackbars: TradesSnackbars, host: ShkSnackbarHostState) {
    // Each showing once, also the same words shown again.
    val showing by snackbars.showing.collectAsState()
    val format = rememberTradesFormat()
    ShkUndoSnackbar(
        host = host,
        snackbar = showing,
        message = { messageText(it.message, format) },
        offersUndo = { it.message is TradesMessage.WithUndo },
        // The Undo of this snackbar, not of one that may have taken its place since the press.
        onUndo = { snackbars.undo(it.message) },
        onGone = { snackbars.gone(it.message) },
    )
}

/** The words of the snackbar [message] (docs/apps/trades/spec.md, "Screens", "Counts" and "When things go wrong"). */
@Composable
private fun messageText(message: TradesMessage, format: TradesFormat): String = when (message) {
    is TradesMessage.Deleted -> stringResource(
        when (message.undo.deleted) {
            Undo.Deleted.TRADE -> R.string.trades_trade_deleted
            Undo.Deleted.BUY -> R.string.trades_buy_deleted
            Undo.Deleted.SELL -> R.string.trades_sell_deleted
        },
    )
    // The same words, and Undo with the first: the press can be tried again.
    is TradesMessage.NotUndone, TradesMessage.NotChanged -> stringResource(R.string.trades_not_changed)
    TradesMessage.TradeAdded -> stringResource(R.string.trades_trade_added)
    TradesMessage.CurrencyNotSaved -> stringResource(R.string.trades_currency_not_saved)
    TradesMessage.TooManyTrades -> format.counted(R.plurals.trades_too_many_trades, TradesLimits.MOST_TRADES)
    TradesMessage.TooManyFills -> format.counted(R.plurals.trades_too_many_fills, TradesLimits.MOST_FILLS)
    TradesMessage.TradeWasDeleted -> stringResource(R.string.trades_trade_was_deleted)
    is TradesMessage.FillWasDeleted -> stringResource(
        when (message.side) {
            Side.BUY -> R.string.trades_buy_was_deleted
            Side.SELL -> R.string.trades_sell_was_deleted
        },
    )
}
