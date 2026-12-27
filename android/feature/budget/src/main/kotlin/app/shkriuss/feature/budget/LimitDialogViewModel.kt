package app.shkriuss.feature.budget

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.ignoreReadFailure
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.AmountText
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.DecimalMarks
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.TypedAmount
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The limit dialog, "Limit for Food" (docs/apps/budget/spec.md, "The limit dialog"). */
data class LimitDialog(
    /** The spending category whose limit it sets. */
    val category: Category,
    /** The month it counts from, which it names: "The limit counts from December 2026." It keeps it across a change of the clock. */
    val month: Int,
    /** The field **Amount**, as typed. */
    val amount: String,
    /** The currency. A tap opens the currency dialog. */
    val currency: String,
    /** True while a limit counts in [month]: **No limit** shows. It follows the database, also what sync brings, but not while a write runs. */
    val hasLimit: Boolean,
    /** After a Save with a wrong amount: the words under the field, in [currency]. */
    val amountProblem: AmountProblem? = null,
    /** After a Save that the database refused: "Could not save the limit. Try again.", under the field. */
    val saveFailed: Boolean = false,
    /** True while Save or **No limit** writes. Another press does nothing then. */
    val saving: Boolean = false,
)

/**
 * The limit dialog of a spending category, from its row **Limit** in this
 * month or a later one. Save and **No limit** set the limit from the
 * dialog's month on ([BudgetRepository.setLimit]); the limit that already
 * counts writes nothing. Once the dialog's month has ended, as after
 * midnight on the 1st, they write nothing, the dialog closes, and the
 * snackbar says so. A write the database refuses keeps the dialog open
 * and says so under the field. The dialog closes if its category is
 * deleted elsewhere while it is open, and **No limit** shows or hides as
 * a limit comes to count in its month or stops counting, also one that
 * sync brings or takes away.
 *
 * [marks] are the phone's decimal marks, read at each use, so they follow
 * the phone's format. Every change runs in [work] on top of the
 * ViewModel's scope. Tests pass `Dispatchers.Unconfined`.
 */
class LimitDialogViewModel(
    private val repository: BudgetRepository,
    private val snackbars: BudgetSnackbars,
    private val now: BudgetNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val marks: () -> DecimalMarks = { DecimalMarks.of(Locale.getDefault()) },
) : ViewModel() {
    private val dialog = MutableStateFlow<LimitDialog?>(null)

    /** Whether a limit counts in the open dialog's month, as the database last said. */
    private val counting = MutableStateFlow<Counting?>(null)

    /** The dialog, while it is open. */
    val state: StateFlow<LimitDialog?> = dialog.asStateFlow()

    init {
        // The dialog closes when its category is deleted elsewhere: there is no limit to set.
        viewModelScope.launch(work) {
            dialog.map { it?.category?.id }.distinctUntilChanged().collectLatest { id ->
                if (id != null) repository.category(id).ignoreReadFailure().filter { it == null }.collect { closeIfOpenOn(id) }
            }
        }
        // **No limit** follows the limit that counts in the dialog's month. A read that fails changes nothing.
        viewModelScope.launch(work) {
            dialog.map { open -> open?.let { it.category.id to it.month } }.distinctUntilChanged().collectLatest { opened ->
                if (opened == null) return@collectLatest
                val (id, month) = opened
                repository.limitIn(id, month).ignoreReadFailure().collect { limit ->
                    val now = Counting(id, month, hasLimit = limit != null)
                    counting.value = now
                    dialog.update { it?.following(now) }
                }
            }
        }
    }

    /**
     * A tap on the row **Limit** of the spending [category] in [month],
     * whose limit that counts is [limit], or null for none. The amount is
     * filled as the form fills it, in the limit's currency, or empty in
     * the [settingsCurrency]. In a month before this month it opens
     * nothing: past months keep their limit.
     */
    fun open(category: Category, month: Int, limit: Money?, settingsCurrency: String) {
        if (category.kind != Kind.SPENDING || month < now.check().thisMonth) return
        dialog.value = LimitDialog(
            category = category,
            month = month,
            amount = limit?.let { AmountText.of(it.minor, it.currency, marks()) }.orEmpty(),
            currency = limit?.currency ?: settingsCurrency,
            hasLimit = limit != null,
        )
    }

    /** The user typed in **Amount**. A shown problem of the amount follows what is typed. */
    fun onAmountChange(text: String) = change { open ->
        open.copy(amount = text, amountProblem = open.amountProblem?.let { problemOf(text, open.currency) })
    }

    /** The user chose [currency] in the currency dialog. A shown problem of the amount follows it. */
    fun onCurrencyChange(currency: String) = change { open ->
        if (!Currencies.isCode(currency)) return@change open
        open.copy(currency = currency, amountProblem = open.amountProblem?.let { problemOf(open.amount, currency) })
    }

    /** **Save**: the amount is checked as the form checks it, then the limit is set from the dialog's month on. */
    fun save() {
        val open = dialog.value ?: return
        if (open.saving || monthHasEnded(open)) return
        when (val read = AmountText.read(open.amount, open.currency, marks(), BudgetLimits.MOST_AMOUNT_MINOR)) {
            is TypedAmount.Refused -> dialog.value = open.copy(amountProblem = read.problem, saveFailed = false)
            is TypedAmount.Amount -> write(open, Money(read.minor, open.currency))
        }
    }

    /** **No limit**, while a limit counts in the dialog's month: no limit from that month on. */
    fun noLimit() {
        val open = dialog.value ?: return
        if (open.saving || !open.hasLimit || monthHasEnded(open)) return
        write(open, null)
    }

    /** **Cancel**: the dialog closes and nothing is written. While a write runs it does nothing: the dialog closes when it ends. */
    fun cancel() {
        if (dialog.value?.saving == true) return
        dialog.value = null
    }

    /**
     * True if the dialog's month is before this month now: then nothing
     * is written, the dialog closes, and the snackbar "December 2026 has
     * ended. Nothing was changed." shows.
     */
    private fun monthHasEnded(open: LimitDialog): Boolean {
        if (open.month >= now.check().thisMonth) return false
        dialog.value = null
        snackbars.show(BudgetMessage.MonthEnded(open.month))
        return true
    }

    /** Sets the limit of [open] to [money], or to no limit for null, then closes. A refused write keeps the dialog open. */
    private fun write(open: LimitDialog, money: Money?) {
        val writing = open.copy(amountProblem = null, saveFailed = false, saving = true)
        dialog.value = writing
        viewModelScope.launch(work) {
            val after = try {
                // Also when the category was deleted or changed in that moment: then nothing was written.
                repository.setLimit(open.category.id, open.month, money)
                null
            } catch (_: SQLException) {
                writing.copy(saveFailed = true, saving = false).following(counting.value)
            }
            dialog.compareAndSet(writing, after)
        }
    }

    /** The category [id] is deleted. A dialog open on it closes. One that is saving ends by its write. */
    private fun closeIfOpenOn(id: String) {
        val open = dialog.value ?: return
        if (open.category.id == id && !open.saving) dialog.compareAndSet(open, null)
    }

    private fun problemOf(text: String, currency: String): AmountProblem? =
        (AmountText.read(text, currency, marks(), BudgetLimits.MOST_AMOUNT_MINOR) as? TypedAmount.Refused)?.problem

    /**
     * This dialog with **No limit** as [now] says, if [now] was read for
     * its category and month. While a write runs, it stays as it is, so
     * the write's end finds it.
     */
    private fun LimitDialog.following(now: Counting?): LimitDialog =
        if (now != null && !saving && category.id == now.categoryId && month == now.month) copy(hasLimit = now.hasLimit) else this

    /** Whether a limit counts in [month] for the category [categoryId]. */
    private data class Counting(val categoryId: String, val month: Int, val hasLimit: Boolean)

    /** Changes the open dialog by [edit]. While a write runs, it takes no change. */
    private fun change(edit: (LimitDialog) -> LimitDialog) {
        dialog.value = dialog.value?.let { open -> if (open.saving) open else edit(open) }
    }
}
