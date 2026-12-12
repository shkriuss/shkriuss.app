package app.shkriuss.feature.budget

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.text.Collator
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** One row of the currency dialog: "Georgian lari (GEL)", or the code alone when Android has no name ("Money", point 8). */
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
) {
    /** True when the search keeps no row: "No currency matches." */
    val noMatch: Boolean
        get() = inUse.isEmpty() && all.isEmpty()
}

/** What opened the currency dialog. One opened from the form or the limit dialog closes with it. */
enum class CurrencyOpener {
    /** The row **Currency** of the entry form. */
    FORM,

    /** The row **Currency** of the limit dialog. */
    LIMIT_DIALOG,

    /** The row **Currency** of Settings. */
    SETTINGS,
}

/**
 * The currency dialog, which the form, the limit dialog and Settings
 * open. **In use** holds the settings currency and the currency of each
 * entry and limit that is not deleted, read when it opens; **All
 * currencies** every currency of Budget's table. Each list is by name in
 * the phone's language order, the order of [locale] at each reading of
 * [now]. A tap on a row chooses it, hands it to what opened the dialog,
 * and closes the dialog.
 */
class CurrencyDialogViewModel(
    private val repository: BudgetRepository,
    now: BudgetNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val locale: () -> Locale = Locale::getDefault,
) : ViewModel() {
    /** The open dialog's search and the currencies in use, or null while it is closed. */
    private val open = MutableStateFlow<Opened?>(null)

    /** What a chosen currency goes to. */
    private var chosen: ((String) -> Unit)? = null

    /** What opened the open dialog. */
    private var openedBy: CurrencyOpener? = null

    /** Counts the times the dialog opened, so a read for an earlier one changes nothing. */
    private var openings = 0L

    /** The dialog, while it is open. */
    val state: StateFlow<CurrencyDialog?> = combine(open, now.reading) { opened, _ ->
        opened?.let { dialogOf(it, locale()) }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /**
     * A tap on a row **Currency** of [opener]: the dialog opens with an
     * empty search, and [then] gets the currency chosen. A read of the
     * currencies in use that the database refuses leaves **In use** with
     * the settings currency only, [settingsCurrency], so a currency can
     * still be chosen.
     */
    fun open(opener: CurrencyOpener, settingsCurrency: String, then: (String) -> Unit) {
        chosen = then
        openedBy = opener
        val number = ++openings
        open.value = Opened(number, search = "", inUse = setOf(settingsCurrency))
        viewModelScope.launch(work) {
            val inUse = try {
                repository.currenciesInUse()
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
        if (open.value == null || !Currencies.isCode(code)) return
        val then = chosen
        close()
        then?.invoke(code)
    }

    /** **Cancel**: the dialog closes and nothing is chosen. */
    fun cancel() = close()

    /**
     * [opener] closed, as when its entry or category is deleted elsewhere.
     * A dialog it opened closes and nothing is chosen, since there is
     * nothing left to take the choice.
     */
    fun closeIfOpenedBy(opener: CurrencyOpener) {
        if (open.value != null && openedBy == opener) close()
    }

    private fun close() {
        chosen = null
        openedBy = null
        open.value = null
    }

    /** The search and the currencies in use of the open dialog, the [number]th to open. */
    private data class Opened(val number: Long, val search: String, val inUse: Set<String>)

    private companion object {
        /** The dialog for [opened], with its rows by name in the order of [locale]. */
        fun dialogOf(opened: Opened, locale: Locale): CurrencyDialog {
            val collator = Collator.getInstance(locale)
            val rows = Currencies.codes.map { CurrencyRow(it, CurrencyNames.nameOf(it, locale)) }
                .filter { CurrencyNames.matches(opened.search, it.code, it.name) }
                .sortedWith(Comparator<CurrencyRow> { a, b -> collator.compare(a.name ?: a.code, b.name ?: b.code) }.thenBy { it.code })
            return CurrencyDialog(opened.search, inUse = rows.filter { it.code in opened.inUse }, all = rows)
        }
    }
}
