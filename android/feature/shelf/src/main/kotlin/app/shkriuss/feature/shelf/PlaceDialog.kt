package app.shkriuss.feature.shelf

import android.database.SQLException
import app.shkriuss.core.data.ignoreReadFailure
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the place dialog did not save: the words under its field. */
enum class PlaceProblem {
    /** "Enter a name." */
    EMPTY,

    /** "A name has at most 60 characters." */
    TOO_LONG,

    /** "Shelf keeps 500 places. Delete one to add another." */
    TOO_MANY,

    /** "Could not save the place. Try again." */
    NOT_SAVED,
}

/** What the place dialog shows: "New place" or "Rename place" (docs/apps/shelf/spec.md, "The place dialog"). */
data class PlaceDialogScreen(
    /** The place as it was when the dialog opened, or null for a new one. */
    val place: Place?,
    /** **Name**, as typed. */
    val name: String,
    /** The words under the field, once a Save was refused. */
    val problem: PlaceProblem? = null,
    /** True while Save writes. The dialog then takes no other press and no change. */
    val isSaving: Boolean = false,
)

/**
 * The place dialog, which Places, an open place and the item form open.
 * Each ViewModel that has one makes its own, in its scope [model]. The
 * writes run in [writes], which lives as long as the app, so that a press
 * counts also when the screen goes at once.
 *
 * If the place is deleted elsewhere while its new name is typed, the dialog
 * closes. While Save writes, the answer of the write decides.
 */
class PlaceDialog internal constructor(
    private val repository: ShelfRepository,
    private val model: CoroutineScope,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
) {
    private val dialog = MutableStateFlow<PlaceDialogScreen?>(null)

    /** What follows once the new place of the open dialog is stored. Only the main thread uses it. */
    private var onAdded: (id: String) -> Unit = {}

    /** The dialog, or null while it is not open. */
    val state: StateFlow<PlaceDialogScreen?> = dialog.asStateFlow()

    init {
        @OptIn(ExperimentalCoroutinesApi::class)
        val stored = dialog.map { it?.place?.id }.distinctUntilChanged().flatMapLatest { id ->
            if (id == null) emptyFlow() else repository.placesAndCounts().ignoreReadFailure().map { read -> id to read.places.any { it.id == id } }
        }
        model.launch(work) {
            combine(dialog, stored) { open, read -> open to read }.collect { (open, read) ->
                val (id, isStored) = read
                if (open?.place?.id == id && !isStored && !open.isSaving) dialog.compareAndSet(open, null)
            }
        }
    }

    /** **New place**. [onAdded] gets the `id` of the new place on the main thread, once it is stored. */
    fun openNew(onAdded: (id: String) -> Unit = {}) {
        if (open(PlaceDialogScreen(place = null, name = ""))) this.onAdded = onAdded
    }

    /** **Rename** of [place], as the screen shows it. */
    fun openRename(place: Place) {
        open(PlaceDialogScreen(place, place.name))
    }

    /** False if a dialog is open: a second press opens no other. */
    private fun open(next: PlaceDialogScreen): Boolean = dialog.compareAndSet(null, next)

    /** The user typed in **Name**. Words about the name follow what is typed. */
    fun onNameChange(typed: String) = dialog.update { open ->
        if (open == null || open.isSaving) return@update open
        val name = ShelfText.PLACE_NAME.inField(typed)
        val isAboutTheName = open.problem == PlaceProblem.EMPTY || open.problem == PlaceProblem.TOO_LONG
        open.copy(name = name, problem = if (isAboutTheName) problemOf(name) else open.problem)
    }

    /** **Save**. With a wrong name, or if the write is refused, the dialog stays and says why. A name that did not change writes nothing. */
    fun save() {
        val open = dialog.value?.takeUnless { it.isSaving } ?: return
        val problem = problemOf(open.name)
        val name = ShelfText.PLACE_NAME.toStore(open.name)
        val next = when {
            problem != null -> open.copy(problem = problem)
            name == open.place?.name -> null
            else -> open.copy(problem = null, isSaving = true)
        }
        if (!dialog.compareAndSet(open, next) || next?.isSaving != true) return
        val whenAdded = onAdded
        writes.launch(work) { dialog.value = write(open.place, name, whenAdded)?.let { open.copy(problem = it) } }
    }

    /** Null if the dialog may close: the name is stored, or the place was deleted in that moment. */
    private suspend fun write(place: Place?, name: String, whenAdded: (id: String) -> Unit): PlaceProblem? = try {
        if (place == null) {
            val id = repository.addPlace(name)
            if (id != null) model.launch { whenAdded(id) }
            PlaceProblem.TOO_MANY.takeIf { id == null }
        } else {
            repository.renamePlace(place.id, name)
            null
        }
    } catch (_: SQLException) {
        PlaceProblem.NOT_SAVED
    }

    /** **Cancel**, Back or a tap outside, or the end of the form under it: the dialog closes, and nothing is written. While Save writes, the answer of the write decides. */
    fun cancel() = dialog.update { open -> open?.takeIf { it.isSaving } }

    private fun problemOf(name: String): PlaceProblem? = when (ShelfText.PLACE_NAME.problemOf(name)) {
        TextProblem.EMPTY -> PlaceProblem.EMPTY
        TextProblem.TOO_LONG -> PlaceProblem.TOO_LONG
        null -> null
    }
}
