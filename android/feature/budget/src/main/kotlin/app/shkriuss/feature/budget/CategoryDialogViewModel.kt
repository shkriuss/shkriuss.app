package app.shkriuss.feature.budget

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.ignoreReadFailure
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Why the category dialog does not save: the words under its field. */
enum class NameProblem {
    /** "Enter a name." */
    EMPTY,

    /** "A name has at most 40 characters." */
    TOO_LONG,

    /** "Budget keeps 100 categories. Delete one to add another." */
    TOO_MANY_CATEGORIES,

    /** "Could not save the category. Try again." */
    COULD_NOT_SAVE,
}

/** The dialog of **New category** or **Rename** (docs/apps/budget/spec.md, "The category dialog"). */
data class CategoryDialog(
    /** The category being renamed, or null for **New category**. */
    val categoryId: String?,
    /** The field, as typed. */
    val name: String,
    /** The kind: chosen with the chips for a new category from Month, else fixed. */
    val kind: Kind,
    /** True for a new category from Month: **Spending** and **Income** show. */
    val showsKinds: Boolean,
    /** The name as stored, for **Rename**. A Save with no change writes nothing. */
    val storedName: String? = null,
    /** After a Save that did not save: the words under the field. */
    val problem: NameProblem? = null,
    /** True while Save writes. Another Save does nothing then. */
    val saving: Boolean = false,
) {
    /** True for "Rename category", false for "New category". */
    val isRename: Boolean
        get() = categoryId != null
}

/**
 * The category dialog of **New category**, from Month or from the
 * category dialog of the form, and of **Rename**, in a category's menu
 * (docs/apps/budget/spec.md, "The category dialog"). A name has 1 to 40
 * code points. **New category** adds none while 100 are kept. Save takes
 * one press at a time and closes after it; a write the database refuses
 * keeps the dialog open with the name, and says so under the field. A
 * rename closes if its category is deleted elsewhere while it is open.
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class CategoryDialogViewModel(
    private val repository: BudgetRepository,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val dialog = MutableStateFlow<CategoryDialog?>(null)

    /** What a new category from the form does once it is saved: the form chooses it. */
    private var added: ((Category) -> Unit)? = null

    /** The dialog, while it is open. */
    val state: StateFlow<CategoryDialog?> = dialog.asStateFlow()

    init {
        // A rename closes when its category is deleted elsewhere: there is nothing to rename.
        viewModelScope.launch(work) {
            dialog.map { it?.categoryId }.distinctUntilChanged().collectLatest { id ->
                if (id != null) {
                    repository.category(id).ignoreReadFailure().filter { it == null }.collect { closeIfRenaming(id) }
                }
            }
        }
    }

    /** **New category** on Month: an empty name, and Spending chosen. */
    fun openNew() {
        added = null
        dialog.value = CategoryDialog(categoryId = null, name = "", kind = Kind.SPENDING, showsKinds = true)
    }

    /** **New category** in the form's category dialog: a category of the entry's [kind], which [then] chooses once it is saved. */
    fun openNewFor(kind: Kind, then: (Category) -> Unit) {
        added = then
        dialog.value = CategoryDialog(categoryId = null, name = "", kind = kind, showsKinds = false)
    }

    /** **Rename** in the menu of [category]: its name. */
    fun openRename(category: Category) {
        added = null
        dialog.value = CategoryDialog(category.id, category.name, category.kind, showsKinds = false, storedName = category.name)
    }

    /** The user typed in the field. It has one line. A shown problem of the name follows what is typed. */
    fun onNameChange(text: String) = change { open ->
        val name = TextRules.NAME.oneLine(text)
        val problem = when (open.problem) {
            NameProblem.EMPTY, NameProblem.TOO_LONG -> nameProblemOf(name)
            else -> open.problem
        }
        open.copy(name = name, problem = problem)
    }

    /** The user chose [kind] with the chips of a new category from Month. A category's kind never changes. */
    fun onKindChange(kind: Kind) = change { open -> if (open.showsKinds) open.copy(kind = kind) else open }

    /**
     * **Save**. A wrong name shows its words and nothing is written. A
     * rename with no change closes and writes nothing. Otherwise it writes
     * and closes; a new category from the form is then chosen there.
     */
    fun save() {
        val open = dialog.value ?: return
        if (open.saving) return
        nameProblemOf(open.name)?.let { problem ->
            dialog.value = open.copy(problem = problem)
            return
        }
        val name = TextRules.NAME.clean(open.name)
        if (open.categoryId != null && name == open.storedName) {
            dialog.value = null
            return
        }
        val writing = open.copy(problem = null, saving = true)
        dialog.value = writing
        val then = added
        viewModelScope.launch(work) {
            try {
                if (open.categoryId == null) {
                    val category = repository.addCategory(name, open.kind)
                    if (category == null) {
                        dialog.compareAndSet(writing, writing.copy(problem = NameProblem.TOO_MANY_CATEGORIES, saving = false))
                        return@launch
                    }
                    if (dialog.compareAndSet(writing, null)) then?.invoke(category)
                } else {
                    // Also when the category was deleted in that moment: there is nothing to rename.
                    repository.renameCategory(open.categoryId, name)
                    dialog.compareAndSet(writing, null)
                }
            } catch (_: SQLException) {
                dialog.compareAndSet(writing, writing.copy(problem = NameProblem.COULD_NOT_SAVE, saving = false))
            }
        }
    }

    /** **Cancel**: the dialog closes and nothing is written. While Save writes it does nothing: the dialog closes when the write ends. */
    fun cancel() {
        if (dialog.value?.saving == true) return
        dialog.value = null
    }

    /**
     * The form closed, as when its entry is deleted elsewhere. A new
     * category opened from it closes and nothing is written. While Save
     * writes it does nothing, as [cancel].
     */
    fun closeIfOpenedByTheForm() {
        if (dialog.value != null && added != null) cancel()
    }

    /** The category [id] is deleted. A rename open on it closes. One that is saving ends by its write. */
    private fun closeIfRenaming(id: String) {
        val open = dialog.value ?: return
        if (open.categoryId == id && !open.saving) dialog.compareAndSet(open, null)
    }

    private fun nameProblemOf(name: String): NameProblem? = when (TextRules.NAME.problemOf(name)) {
        TextProblem.EMPTY -> NameProblem.EMPTY
        TextProblem.TOO_LONG -> NameProblem.TOO_LONG
        null -> null
    }

    /** Changes the open dialog by [edit]. While Save writes, it takes no change. */
    private fun change(edit: (CategoryDialog) -> CategoryDialog) {
        dialog.value = dialog.value?.let { open -> if (open.saving) open else edit(open) }
    }
}
