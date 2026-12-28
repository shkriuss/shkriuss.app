package app.shkriuss.feature.repairs

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.ignoreReadFailure
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Why the thing dialog did not save: the words under **Name** (docs/apps/repairs/spec.md, "The thing dialog"). */
enum class NameProblem {
    /** "Enter a name." */
    MISSING,

    /** "A name has at most 60 characters." */
    TOO_LONG,

    /** "Repairs keeps 200 things. Delete one to add another." */
    TOO_MANY_THINGS,

    /** "Could not save the thing. Try again." */
    REFUSED,
}

/** The open thing dialog: "New thing" or "Rename thing". */
data class ThingDialog(
    /** The thing that gets a new name, or null for a new thing. */
    val thing: Thing?,
    /** **Name**, as typed. */
    val name: String,
    /** The words under the field, or null. */
    val problem: NameProblem? = null,
    /** True while Save writes. No other press and no change counts then. */
    val isSaving: Boolean = false,
)

/**
 * The ViewModel of the thing dialog. **Things** opens it for a new thing,
 * and an open thing for its new name. It closes if that thing is deleted
 * elsewhere; while Save writes, the answer of the write decides. The write
 * runs in [writes], which lives as long as the app.
 */
class ThingDialogViewModel(
    private val repository: RepairsRepository,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) : ViewModel() {
    private val open = MutableStateFlow<ThingDialog?>(null)

    /** What follows once the new thing is stored. Only the main thread uses it. */
    private var whenAdded: (id: String) -> Unit = {}

    /** The dialog, or null while it is closed. */
    val dialog: StateFlow<ThingDialog?> = open.asStateFlow()

    init {
        @OptIn(ExperimentalCoroutinesApi::class)
        val deleted = open.map { it?.thing?.id }.distinctUntilChanged().flatMapLatest { id ->
            if (id == null) flowOf(null) else repository.thingNames().ignoreReadFailure().map { things -> id.takeIf { things.none { it.id == id } } }
        }
        viewModelScope.launch(work) {
            combine(open, deleted, ::Pair).collect { (dialog, id) ->
                if (id != null && dialog?.thing?.id == id && !dialog.isSaving && isDeleted(id)) open.compareAndSet(dialog, null)
            }
        }
    }

    /** Asked again before a dialog closes: an **Undo** may have brought the thing back since that read, and this be a later dialog. */
    private suspend fun isDeleted(id: String): Boolean = try {
        !repository.isThing(id)
    } catch (_: SQLException) {
        false
    }

    /** **New thing**. Once it is saved, [whenAdded] gets its `id` on the main thread: the new thing opens. */
    fun openNew(whenAdded: (id: String) -> Unit) {
        if (open.compareAndSet(null, ThingDialog(thing = null, name = ""))) this.whenAdded = whenAdded
    }

    /** **Rename** of [thing]. */
    fun openRename(thing: Thing) {
        open.compareAndSet(null, ThingDialog(thing, thing.name))
    }

    /** The user typed in **Name**. The words that show under it follow. */
    fun onNameChange(typed: String) = change { dialog ->
        val name = TextLimits.THING_NAME.inField(typed)
        dialog.copy(name = name, problem = if (dialog.problem == null) null else problemOf(name))
    }

    /** **Save**. A name that did not change closes the dialog and writes nothing: the thing may have a new name from elsewhere by now. */
    fun save() {
        val dialog = open.value?.takeUnless { it.isSaving } ?: return
        val problem = problemOf(dialog.name)
        val name = TextLimits.THING_NAME.toStore(dialog.name)
        val next = when {
            problem != null -> dialog.copy(problem = problem)
            name == dialog.thing?.name -> null
            else -> dialog.copy(problem = null, isSaving = true)
        }
        if (!open.compareAndSet(dialog, next) || next?.isSaving != true) return
        val added = whenAdded
        writes.launch(work) {
            val refused = try {
                write(next, name, added)
            } catch (_: SQLException) {
                NameProblem.REFUSED
            }
            open.value = if (refused == null) null else next.copy(problem = refused, isSaving = false)
        }
    }

    /** Writes [name]. Why nothing was written, or null. A name that is the same, or a thing that is deleted, needs no words. */
    private suspend fun write(dialog: ThingDialog, name: String, added: (String) -> Unit): NameProblem? {
        if (dialog.thing != null) {
            repository.renameThing(dialog.thing.id, name)
            return null
        }
        val id = repository.addThing(name) ?: return NameProblem.TOO_MANY_THINGS
        viewModelScope.launch { added(id) }
        return null
    }

    /** **Cancel**, Back or a tap outside. */
    fun cancel() {
        val dialog = open.value?.takeUnless { it.isSaving } ?: return
        open.compareAndSet(dialog, null)
    }

    private fun change(edit: (ThingDialog) -> ThingDialog) {
        val dialog = open.value?.takeUnless { it.isSaving } ?: return
        open.compareAndSet(dialog, edit(dialog))
    }

    private fun problemOf(name: String): NameProblem? = when (TextLimits.THING_NAME.problemOf(name)) {
        TextProblem.MISSING -> NameProblem.MISSING
        TextProblem.TOO_LONG -> NameProblem.TOO_LONG
        null -> null
    }
}
