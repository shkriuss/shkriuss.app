package app.shkriuss.feature.budget

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/**
 * Which category is open: a category's `id`, or [NO_CATEGORY] with the
 * [kind] of the section its row is in. No category has a row in each
 * section, and each opens its own entries.
 */
data class CategoryKey(
    /** The category's `id`, or [NO_CATEGORY]. */
    val id: String,
    /** The section the row is in: the category's kind, or that of No category's section. */
    val kind: Kind,
)

/**
 * The question of **Delete category**: "Delete the category Food?", with
 * "Its 23 entries stay, under No category." or "It has no entries."
 * (docs/apps/budget/spec.md, "A category", point 7).
 */
data class DeleteCategoryQuestion(
    /** The category it deletes. */
    val category: Category,
    /** How many entries are not deleted and name it, in every month. */
    val entryCount: Int,
)

/** What one open category shows (docs/apps/budget/spec.md, "A category"). */
data class CategoryScreen(
    /** False until the first read of the database is in. */
    val loaded: Boolean,
    /** True while the database cannot be read: "Could not open your budget." */
    val failed: Boolean = false,
    /** The open category, or null with none open: "Choose a category." */
    val key: CategoryKey? = null,
    /** The category, or null for No category. Its name is the top bar's, "No category" for null. */
    val category: Category? = null,
    /** The shown month. */
    val month: Int = 0,
    /** The same line as its row on Month. */
    val line: CategoryLine? = null,
    /** The row **Limit** of a spending category; null for income and for No category. */
    val limit: LimitRow? = null,
    /** Its entries of the shown month, the latest day first. With none: "No entries in December 2026." */
    val days: List<EntryDay> = emptyList(),
    /** What **Add an entry** opens: the category's kind, in the category. */
    val newEntry: NewEntryStart? = null,
    /** The settings currency, which a new limit starts in. */
    val currency: String = "",
    /** The question of **Delete category**, while it shows. */
    val question: DeleteCategoryQuestion? = null,
) {
    /** True while the menu offers **Rename** and **Delete category**: not on No category. */
    val canRenameAndDelete: Boolean
        get() = category != null
}

/**
 * The ViewModel of the open category, beside Month or in its place. It
 * follows the database, the shown month and [now]. **Delete category**
 * asks first, and its snackbar offers Undo; **Rename** opens the
 * [CategoryDialogViewModel]; the row **Limit** the [LimitDialogViewModel];
 * **Add an entry** the [EntryFormViewModel] with
 * [CategoryScreen.newEntry]. The category closes when it is deleted,
 * here, elsewhere or by a restore, and a tap on a category deleted in
 * that moment opens nothing.
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CategoryViewModel(
    private val repository: BudgetRepository,
    private val snackbars: BudgetSnackbars,
    shownMonth: ShownMonth,
    now: BudgetNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val tapped = MutableStateFlow<Tap?>(null)
    private val question = MutableStateFlow<DeleteCategoryQuestion?>(null)

    /**
     * What the screen shows. A read that fails shows as
     * [CategoryScreen.failed], with the open category, until one that is
     * tried again works. Meanwhile the screen goes on following which
     * category is open, so Back still returns to Month.
     */
    val state: StateFlow<CategoryScreen> = shownMonth.bar.flatMapLatest { bar ->
        // Before each read reaches the state, a deleted open category closes ([closeIfGone]). A read that fails closes nothing.
        val reads = repository.month(bar.month).onEach { it.onSuccess(::closeIfGone) }
        combine(reads, now.reading, tapped, question) { read, reading, tap, asked ->
            // A tap shows only once the database has answered for it ([open]).
            val key = tap?.takeIf { it.answered }?.key
            val records = read.getOrElse { return@combine CategoryScreen(loaded = true, failed = true, key = key, month = bar.month) }
            val category = key?.id?.let { id -> records.categories.firstOrNull { it.id == id && it.kind == key.kind } }
            val shownKey = key?.takeIf { it.id == NO_CATEGORY || category != null }
            if (shownKey == null) {
                CategoryScreen(loaded = true, month = bar.month, currency = records.currency)
            } else {
                val entries = BudgetSummaries.entriesOf(category, shownKey.kind, records)
                CategoryScreen(
                    loaded = true,
                    key = shownKey,
                    category = category,
                    month = bar.month,
                    line = BudgetSummaries.lineOf(category, shownKey.kind, entries, records),
                    limit = category?.let { BudgetSummaries.limitRowOf(it, records, reading.thisMonth) },
                    days = BudgetSummaries.days(entries, records.categories),
                    newEntry = NewEntryStart(shownKey.kind, shownKey.id, newEntryMonth(bar), records.currency),
                    currency = records.currency,
                    question = asked?.takeIf { it.category.id == category?.id },
                )
            }
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, CategoryScreen(loaded = false))

    /**
     * A tap on a row of Month: the category of [key]. It opens only once
     * the database has answered that the category is there, so one
     * deleted in that moment opens nothing, even while this screen's read
     * still holds it. Month can also show a row a moment before this
     * screen's read has it, so the database decides. A read that fails
     * opens it, and the screen shows the failure. No category needs no
     * answer. A tap on the category already open leaves it as it is.
     */
    fun open(key: CategoryKey) {
        question.value = null
        if (tapped.value?.let { it.answered && it.key == key } == true) return
        val tap = Tap(key, answered = key.id == NO_CATEGORY)
        tapped.value = tap
        if (tap.answered) return
        viewModelScope.launch(work) {
            val isThere = try {
                repository.findCategory(key.id)?.kind == key.kind
            } catch (_: SQLException) {
                true
            }
            if (isThere) tapped.compareAndSet(tap, Tap(key, answered = true)) else close(tap)
        }
    }

    /** Back from the open category: Month again. */
    fun close() {
        question.value = null
        tapped.value = null
    }

    /**
     * A category deleted anywhere, here, elsewhere or by a restore,
     * closes with its question, and stays closed should it come back. It
     * runs on each read, before the state takes it, so no read can show
     * the category again first. One that the read holds with another kind
     * than its row's is not the one that was tapped: it closes too.
     */
    private fun closeIfGone(records: MonthRecords) {
        val tap = tapped.value ?: return
        if (tap.key.id == NO_CATEGORY) return
        if (records.categories.none { it.id == tap.key.id && it.kind == tap.key.kind }) close(tap)
    }

    /** The category of [tap] is gone. If that tap is still the last one, it closes with its question. */
    private fun close(tap: Tap) {
        if (tapped.compareAndSet(tap, null)) question.value = null
    }

    /** The category of [key] is gone. If it is open, it closes with its question. */
    private fun closeIfOpen(key: CategoryKey) {
        val tap = tapped.value ?: return
        if (tap.key == key) close(tap)
    }

    /**
     * **Delete category** in the menu: the question opens with the count
     * of the entries that name the category, in every month. A read the
     * database refuses opens nothing, and the snackbar says so.
     */
    fun askDelete() {
        val category = state.value.category ?: return
        viewModelScope.launch(work) {
            val count = try {
                repository.entryCountOf(category.id)
            } catch (_: SQLException) {
                snackbars.show(BudgetMessage.CouldNotChange)
                return@launch
            }
            if (tapped.value?.key?.id == category.id) question.value = DeleteCategoryQuestion(category, count)
        }
    }

    /** **Cancel** in the question: it closes and nothing is deleted. */
    fun cancelDelete() {
        question.value = null
    }

    /**
     * **Delete** in the question. The question closes at the first press,
     * so a second does nothing. The category and all its limits are marked
     * deleted, the category closes, and the snackbar "Category deleted"
     * offers Undo. Its entries are not changed. A write the database
     * refuses changes nothing, and the snackbar says so. A pressed delete is
     * written also when the screen goes while it waits for its turn.
     */
    fun confirmDelete() {
        val asked = question.value ?: return
        question.value = null
        // Read where the press arrives: a leave while the delete waits for other work ends its Undo.
        val pressed = snackbars.leaveCount()
        viewModelScope.launch(work) {
            withContext(NonCancellable) {
                try {
                    snackbars.offer(pressed, deleting = asked.category.id) { repository.deleteCategory(asked.category.id)?.let(BudgetMessage::CategoryDeleted) }
                    closeIfOpen(CategoryKey(asked.category.id, asked.category.kind))
                } catch (_: SQLException) {
                    snackbars.show(BudgetMessage.CouldNotChange)
                }
            }
        }
    }
}

/**
 * The category of a tap, and whether the database has answered that it
 * is there. Each tap is its own object, compared by identity, so the
 * answer for an earlier tap never opens a later one, even of the same
 * category.
 */
private class Tap(val key: CategoryKey, val answered: Boolean)
