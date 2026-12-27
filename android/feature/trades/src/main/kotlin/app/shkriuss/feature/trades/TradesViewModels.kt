package app.shkriuss.feature.trades

import android.database.SQLException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.money.Currencies
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** What a screen has of its data. */
enum class Loading {
    /** The first read is not in. */
    WAITS,

    /** What shows is what is stored. */
    DONE,

    /** The database cannot be read: "Could not open your trades." It is tried again until it can. */
    FAILED,
}

/** What the list shows (docs/apps/trades/spec.md, "Trades"). */
data class TradesScreen(
    /** Whether [rows] can show. */
    val loading: Loading = Loading.WAITS,
    /** The trades. */
    val rows: TradesRows = TradesRows(),
)

/** The ViewModel of the list, the destination **Trades**. The rows are made on [work], since there can be many. */
class TradesViewModel(repository: TradesRepository, work: CoroutineContext) : ViewModel() {
    /** What the list shows. */
    val state: StateFlow<TradesScreen> = repository.journal()
        .map { read -> read.fold({ TradesScreen(Loading.DONE, TradesRows.of(it.trades)) }, { TradesScreen(Loading.FAILED) }) }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, TradesScreen())
}

/** What the open trade shows (docs/apps/trades/spec.md, "A trade"). */
data class TradeScreen(
    /** The `id` of the trade. */
    val id: String,
    /** Whether [trade] can show. */
    val loading: Loading = Loading.WAITS,
    /** The trade, once it is read. */
    val trade: Trade? = null,
    /** True while the question "Delete the trade AAPL?" shows. It counts the buys and sells of [trade]. */
    val asksDelete: Boolean = false,
)

/**
 * The ViewModel of the open trade, which stays open while its row in the
 * list moves. If it is deleted anywhere, it closes. Android keeps its `id`
 * in [saved], so that a form that comes back after a stop has its trade
 * behind it. Its delete runs in [writes], which lives as long as the app.
 */
class TradeViewModel(
    private val repository: TradesRepository,
    private val snackbars: TradesSnackbars,
    private val saved: SavedStateHandle,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    private val openId: StateFlow<String?> = saved.getStateFlow(OPEN, null)
    private val asksDelete = MutableStateFlow(false)
    private var opening: Job? = null

    /** What the last read of the open trade gave, with its `id`: null inside for a trade that is deleted. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val read: StateFlow<Pair<String, Result<Trade?>>?> = openId
        .flatMapLatest { id -> if (id == null) flowOf(null) else repository.trade(id).map { id to it } }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /** The open trade, or null: "Choose a trade." on a wide screen. */
    val state: StateFlow<TradeScreen?> = combine(openId, read, asksDelete) { id, read, asks ->
        when {
            id == null -> null
            read?.first != id -> TradeScreen(id)
            read.second.isFailure -> TradeScreen(id, Loading.FAILED)
            else -> read.second.getOrNull()?.let { TradeScreen(id, Loading.DONE, it, asks) }
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    init {
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch {
            read.collect { if (it != null && it.second.isSuccess && it.second.getOrNull() == null) closeIfOpen(it.first) }
        }
    }

    /** A tap on the row of the trade [id]. If it was deleted in that moment, nothing opens. */
    fun open(id: String) {
        opening?.cancel()
        opening = viewModelScope.launch {
            val isThere = try {
                withContext(work) { repository.findTrade(id) } != null
            } catch (_: SQLException) {
                // It opens, and says that it cannot be read.
                true
            }
            if (isThere) show(id)
        }
    }

    /** Back, on a narrow screen. */
    fun close() {
        opening?.cancel()
        show(null)
    }

    /** The trade [id] is deleted. An Undo that brings it back does not open it again. */
    private fun closeIfOpen(id: String) {
        if (openId.value == id) show(null)
    }

    private fun show(id: String?) {
        asksDelete.value = false
        saved[OPEN] = id
    }

    /** **Delete trade** in the menu: it asks first. */
    fun delete() {
        asksDelete.value = state.value?.trade != null
    }

    /** **Cancel** in the question. */
    fun keep() {
        asksDelete.value = false
    }

    /** **Delete** in the question, which closes at once, so a second press finds none. The trade closes, and the snackbar offers **Undo**. */
    fun confirmDelete() {
        val id = state.value?.id ?: return
        if (!asksDelete.compareAndSet(expect = true, update = false)) return
        // Read at the press: if Trades leaves the screen before the delete is written, its Undo is over.
        val leaves = snackbars.leaveCount()
        writes.launch(work) {
            try {
                val deleted = snackbars.offer(leaves, deleting = id) { repository.deleteTrade(id)?.let(TradesMessage::Deleted) }
                // Also when an Undo comes so fast that no read sees the trade gone.
                if (deleted != null) viewModelScope.launch { closeIfOpen(id) }
            } catch (_: SQLException) {
                snackbars.show(TradesMessage.NotChanged)
            }
        }
    }

    private companion object {
        const val OPEN = "openTrade"
    }
}

/** What Results shows (docs/apps/trades/spec.md, "Results"). */
data class ResultsScreen(
    /** The shown year and its buttons. */
    val bar: YearBar,
    /** Whether [results] can show. */
    val loading: Loading = Loading.WAITS,
    /** The results of the shown year. */
    val results: YearResults = YearResults(),
)

/** The ViewModel of the destination **Results**. The years move also while the database cannot be read. */
class ResultsViewModel(repository: TradesRepository, private val year: ShownYear, work: CoroutineContext) : ViewModel() {
    /** What the screen shows. */
    val state: StateFlow<ResultsScreen> = combine(year.bar, repository.journal()) { bar, read ->
        read.fold({ ResultsScreen(bar, Loading.DONE, YearResults.of(it, bar.year)) }, { ResultsScreen(bar, Loading.FAILED) })
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, ResultsScreen(year.current))

    /** **Previous year**. */
    fun previous() = year.previous()

    /** **Next year**. */
    fun next() = year.next()

    /** **This year**. */
    fun thisYear() = year.thisYear()
}

/** What the section **Money** of Settings shows: "US dollar (USD)", with "New trades start in this currency." */
data class CurrencySetting(
    /** Whether [currency] can show. */
    val loading: Loading = Loading.WAITS,
    /** The code of the settings currency. */
    val currency: String = "",
)

/** The ViewModel of the section **Money** of Settings (docs/apps/trades/spec.md, "Settings"). */
class SettingsViewModel(
    private val repository: TradesRepository,
    private val snackbars: TradesSnackbars,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    /** What the section shows. */
    val state: StateFlow<CurrencySetting> = repository.currency()
        .map { read -> read.fold({ CurrencySetting(Loading.DONE, it) }, { CurrencySetting(Loading.FAILED) }) }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, CurrencySetting())

    /** The currency dialog chose [currency]. */
    fun onCurrencyChange(currency: String) {
        if (!Currencies.isCode(currency)) return
        writes.launch(work) {
            try {
                repository.setCurrency(currency)
            } catch (_: SQLException) {
                snackbars.show(TradesMessage.CurrencyNotSaved)
            }
        }
    }
}
