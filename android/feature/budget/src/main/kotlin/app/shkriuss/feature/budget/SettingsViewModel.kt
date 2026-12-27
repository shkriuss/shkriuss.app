package app.shkriuss.feature.budget

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.money.Currencies
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What the section **Money** of Settings shows (docs/apps/budget/spec.md, "Settings"). */
data class MoneySettings(
    /** False until the first read of the database is in. */
    val loaded: Boolean,
    /** True while the database cannot be read: "Could not open your budget." It is read again until that works. */
    val failed: Boolean = false,
    /** The settings currency: "Georgian lari (GEL)", with "New entries and limits start in this currency." */
    val currency: String = "",
)

/**
 * The ViewModel of the section **Money** of Settings. A tap on
 * **Currency** opens the currency dialog of `core/money`, and the currency
 * chosen there is written to the settings record
 * ([BudgetRepository.setCurrency]); the currency in use writes nothing. A
 * write the database refuses changes nothing, and the snackbar says so.
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class SettingsViewModel(
    private val repository: BudgetRepository,
    private val snackbars: BudgetSnackbars,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    /** What the section shows. */
    val state: StateFlow<MoneySettings> = repository.currency()
        .map { read -> read.fold({ MoneySettings(loaded = true, currency = it) }, { MoneySettings(loaded = true, failed = true) }) }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, MoneySettings(loaded = false))

    /** The currency dialog chose [currency]: it becomes the settings currency. */
    fun chooseCurrency(currency: String) {
        if (!Currencies.isCode(currency)) return
        viewModelScope.launch(work) {
            try {
                repository.setCurrency(currency)
            } catch (_: SQLException) {
                snackbars.show(BudgetMessage.CurrencyNotSaved)
            }
        }
    }
}
