package app.shkriuss.feature.trades.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.money.CurrencyDialogViewModel
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.trades.CurrencyOpener
import app.shkriuss.feature.trades.FillFormViewModel
import app.shkriuss.feature.trades.NewTradeFormViewModel
import app.shkriuss.feature.trades.ResultsViewModel
import app.shkriuss.feature.trades.SettingsViewModel
import app.shkriuss.feature.trades.TradeFormViewModel
import app.shkriuss.feature.trades.TradeViewModel
import app.shkriuss.feature.trades.TradesServices
import app.shkriuss.feature.trades.TradesSnackbars
import app.shkriuss.feature.trades.TradesViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The ViewModels of Trades' screens, made once for the activity [owner]
 * and kept while the phone is turned. Trades has no navigation library
 * (ADR 0003, point 2): the three destinations, the open trade, the forms
 * and the dialogs are these ViewModels and the screen's saved state.
 *
 * There is one of each form and one currency dialog, so a form or a dialog
 * stays open over whatever shows.
 */
class TradesModels(owner: ViewModelStoreOwner, services: TradesServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    // The ViewModels outlive this object when the phone is turned, so they hold the parts of the services only.
    private val provider = with(services) {
        ViewModelProvider(
            owner,
            viewModelFactory {
                initializer { TradesViewModel(repository, work) }
                initializer { TradeViewModel(repository, snackbars, createSavedStateHandle(), scope, work) }
                initializer { ResultsViewModel(repository, shownYear, work) }
                initializer { SettingsViewModel(repository, snackbars, scope, work) }
                initializer { NewTradeFormViewModel(repository, snackbars, now, createSavedStateHandle(), scope, work) }
                initializer { TradeFormViewModel(repository, snackbars, createSavedStateHandle(), scope, work) }
                initializer { FillFormViewModel(repository, snackbars, now, createSavedStateHandle(), scope, work) }
                initializer { CurrencyDialogViewModel(repository::currenciesInUse, now.reading) }
                initializer { KeysViewModel(keys) }
                initializer { SyncSectionViewModel(sync) }
            },
        )
    }

    /** The list of trades. */
    val trades: TradesViewModel = provider[TradesViewModel::class.java]

    /** The open trade, with the question of **Delete trade**. */
    val trade: TradeViewModel = provider[TradeViewModel::class.java]

    /** Results: the cards and the months of the shown year. */
    val results: ResultsViewModel = provider[ResultsViewModel::class.java]

    /** Settings: the section Money. */
    val settings: SettingsViewModel = provider[SettingsViewModel::class.java]

    /** What Settings shows about the keys: the rows "Recovery key" and "App lock", and the note of "Backup". */
    val keys: KeysViewModel = provider[KeysViewModel::class.java]

    /**
     * Backup and restore, and the way on once the recovery key is there. It
     * has a factory of its own, because it reads the keys through [keys], so
     * that the rows follow.
     */
    val backup: BackupViewModel =
        ViewModelProvider(owner, viewModelFactory { initializer { BackupViewModel(services.backups, keys::read) } })[BackupViewModel::class.java]

    /** The section "Sync" of Settings. */
    val sync: SyncSectionViewModel = provider[SyncSectionViewModel::class.java]

    /** The form "New trade". */
    val newTradeForm: NewTradeFormViewModel = provider[NewTradeFormViewModel::class.java]

    /** The form "Edit trade". */
    val tradeForm: TradeFormViewModel = provider[TradeFormViewModel::class.java]

    /** The form of a buy or sell. */
    val fillForm: FillFormViewModel = provider[FillFormViewModel::class.java]

    /** The currency dialog, which the two forms with a currency and Settings open. */
    val currencyDialog: CurrencyDialogViewModel = provider[CurrencyDialogViewModel::class.java]

    /** The one snackbar of Trades. */
    val snackbars: TradesSnackbars = services.snackbars

    private val now = services.now
    private val repository = services.repository

    /**
     * The clock and the phone's region are read again, so today, this
     * year, and the settings currency while none was chosen are right at
     * once, also if the clock, the time zone or the region changed while
     * Trades was away. Settings reads the keys again, and the section "Sync"
     * asks the Sync app again: this is also the way back from a screen of
     * `core/security`, where the recovery key or the app lock may have
     * changed, and from the Sync app. The activity calls it each time it
     * comes to the front.
     */
    fun check() {
        now.check()
        repository.checkRegion()
        keys.refresh()
        sync.refresh()
    }

    /**
     * Trades leaves the screen: a snackbar with **Undo** goes, and its
     * Undo ends (docs/apps/trades/spec.md, "Deleting and the wipe", point
     * 4). The activity calls it when it stops, but not for a turn of the
     * phone.
     */
    fun leftScreen() {
        snackbars.endUndo()
    }

    /** **New trade**. */
    internal fun openNewTrade() = openForm { newTradeForm.open() }

    /** **Edit** of the trade [id], or a tap on its reason or lesson. */
    internal fun openTradeForm(id: String) = openForm { tradeForm.open(id) }

    /** **Add a buy or sell** in the trade [tradeId]. */
    internal fun openNewFill(tradeId: String) = openForm { fillForm.openNew(tradeId) }

    /** A tap on the buy or sell [fillId] of the trade [tradeId]. */
    internal fun openFill(tradeId: String, fillId: String) = openForm { fillForm.openEdit(tradeId, fillId) }

    /** One form at a time: after two quick presses on different buttons, only the first one's form opens. */
    private fun openForm(open: () -> Unit) {
        if (listOf(newTradeForm, tradeForm, fillForm).none { it.isTaken }) open()
    }

    /**
     * Runs while the screens show. A currency dialog that a form opened
     * closes when the form closes, as when its trade is deleted elsewhere:
     * a choice made there would have nothing left to go to.
     */
    suspend fun closeDialogsWithTheirForms(): Unit = coroutineScope {
        launch { closeWith(CurrencyOpener.NEW_TRADE_FORM, newTradeForm.state.map { it.form == null }) }
        launch { closeWith(CurrencyOpener.TRADE_FORM, tradeForm.state.map { it == null }) }
    }

    private suspend fun closeWith(opener: CurrencyOpener, isClosed: Flow<Boolean>) =
        isClosed.distinctUntilChanged().filter { it }.collect { currencyDialog.closeIfOpenedBy(opener) }
}
