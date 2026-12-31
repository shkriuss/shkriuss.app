package app.shkriuss.core.money

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.text.Collator
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** One row of the currency dialog: "Georgian lari (GEL)", or the code alone when Android has no name (docs/apps/budget/spec.md, "Money", point 8). */
data class CurrencyRow(
    /** The currency's code. */
    val code: String,
    /** Its name in the phone's language, or null. */
    val name: String?,
)

/** The currency dialog (docs/apps/budget/spec.md, "The currency dialog"). */
data class CurrencyDialog(
    /** The field **Search currencies**, as typed. */
    val search: String,
    /** Under **In use**: the rows that match the search, by name. */
    val inUse: List<CurrencyRow>,
    /** Under **All currencies**: the rows that match the search, by name. With none in either list: "No currency matches." */
    val all: List<CurrencyRow>,
    /** True when the dialog offers only some of the currencies, so that the screen can say why. */
    val offersOnlySome: Boolean = false,
) {
    /** True when the search keeps no row: "No currency matches." */
    val noMatch: Boolean
        get() = inUse.isEmpty() && all.isEmpty()
}

/**
 * What opened the currency dialog. Each app names its own, such as the
 * constants of an enum. A dialog that a form or another dialog opened
 * closes with it ([CurrencyDialogViewModel.closeIfOpenedBy]).
 */
interface CurrencyDialogOpener

/**
 * The currency dialog, which every form and setting of an app with a
 * currency opens. **In use** holds the currencies that [currenciesInUse]
 * gives, read when it opens; it may throw a [SQLException] when the
 * database cannot be read. **All currencies** holds every currency of the
 * table ([Currencies]). Each list is by name in the phone's language
 * order, the order of [locale], which is read again at each value of
 * [readAgain]: a flow that has a value from the start, such as the clock
 * of the app's screens. A tap on a row chooses it, hands it to what
 * opened the dialog, and closes the dialog.
 *
 * What opens it can offer only some currencies ([open]). Then both lists
 * hold only those.
 */
class CurrencyDialogViewModel(
    private val currenciesInUse: suspend () -> Set<String>,
    readAgain: Flow<*>,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val locale: () -> Locale = Locale::getDefault,
) : ViewModel() {
    /** The open dialog's search and the currencies in use, or null while it is closed. */
    private val open = MutableStateFlow<Opened?>(null)

    /** What a chosen currency goes to. */
    private var chosen: ((String) -> Unit)? = null

    /** What opened the open dialog. */
    private var openedBy: CurrencyDialogOpener? = null

    /** Counts the times the dialog opened, so a read for an earlier one changes nothing. */
    private var openings = 0L

    /** The dialog, while it is open. */
    val state: StateFlow<CurrencyDialog?> = combine(open, readAgain) { opened, _ ->
        opened?.let { dialogOf(it, locale()) }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /**
     * A tap on a row **Currency** of [opener]: the dialog opens with an
     * empty search, and [then] gets the currency chosen. **In use** starts
     * with [first], such as the settings currency, until the currencies in
     * use are read. A read that the database refuses leaves it with
     * [first] only, so a currency can still be chosen.
     */
    fun open(opener: CurrencyDialogOpener, first: String, then: (String) -> Unit) = open(opener, first, only = null, then)

    /**
     * As above, but the dialog offers no currency that is not in [only],
     * such as when what is stored already means something in the currency
     * that it has. With null it offers every currency.
     */
    fun open(opener: CurrencyDialogOpener, first: String, only: Set<String>?, then: (String) -> Unit) {
        chosen = then
        openedBy = opener
        val number = ++openings
        open.value = Opened(number, search = "", inUse = setOf(first), only)
        viewModelScope.launch(work) {
            val inUse = try {
                currenciesInUse()
            } catch (_: SQLException) {
                return@launch
            }
            // What was typed while the read ran stays.
            open.update { current -> if (current?.number == number) current.copy(inUse = inUse) else current }
        }
    }

    /** The user typed in **Search currencies**. */
    fun onSearchChange(text: String) {
        open.value = open.value?.copy(search = text)
    }

    /** A tap on the row of [code]: it is chosen, and the dialog closes. */
    fun choose(code: String) {
        val opened = open.value ?: return
        if (!Currencies.isCode(code) || !opened.offers(code)) return
        val then = chosen
        close()
        then?.invoke(code)
    }

    /** **Cancel**: the dialog closes and nothing is chosen. */
    fun cancel() = close()

    /**
     * [opener] closed, as when the record it edits is deleted elsewhere.
     * A dialog it opened closes and nothing is chosen, since there is
     * nothing left to take the choice.
     */
    fun closeIfOpenedBy(opener: CurrencyDialogOpener) {
        if (open.value != null && openedBy == opener) close()
    }

    private fun close() {
        chosen = null
        openedBy = null
        open.value = null
    }

    /** The search and the currencies in use of the open dialog, the [number]th to open, and the [only] currencies that it offers, or null for all. */
    private data class Opened(val number: Long, val search: String, val inUse: Set<String>, val only: Set<String>?) {
        fun offers(code: String): Boolean = only == null || code in only
    }

    private companion object {
        /** The dialog for [opened], with its rows by name in the order of [locale]. */
        fun dialogOf(opened: Opened, locale: Locale): CurrencyDialog {
            val collator = Collator.getInstance(locale)
            val rows = Currencies.codes.filter(opened::offers).map { CurrencyRow(it, CurrencyNames.nameOf(it, locale)) }
                .filter { CurrencyNames.matches(opened.search, it.code, it.name) }
                .sortedWith(Comparator<CurrencyRow> { a, b -> collator.compare(a.name ?: a.code, b.name ?: b.code) }.thenBy { it.code })
            return CurrencyDialog(opened.search, inUse = rows.filter { it.code in opened.inUse }, all = rows, offersOnlySome = opened.only != null)
        }
    }
}
