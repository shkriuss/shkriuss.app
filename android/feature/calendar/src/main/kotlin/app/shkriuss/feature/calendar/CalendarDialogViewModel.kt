package app.shkriuss.feature.calendar

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.ignoreReadFailure
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Why the calendar dialog does not save: the words under its field. */
enum class CalendarProblem {
    /** "Enter a name." */
    EMPTY,

    /** "A name has at most 60 characters." */
    TOO_LONG,

    /** "Calendar keeps 20 calendars. Delete one to add another." */
    TOO_MANY,

    /** "Could not save the calendar. Try again." */
    COULD_NOT_SAVE,
}

/** The dialog "New calendar" or "Edit calendar" (docs/apps/calendar/spec.md, "The calendar dialog"). */
data class CalendarDialog(
    /** The calendar as it was when the dialog opened, or null for a new one. */
    val stored: OwnCalendar?,
    /** **Name**, as typed. */
    val name: String,
    /** **Colour**. */
    val colour: CalendarColour,
    /** After a Save that did not save: the words under the field. */
    val problem: CalendarProblem? = null,
    /** The events that the question "Delete the calendar Work?" counts: "This deletes its 23 events." Null while it does not show. */
    val deletes: Set<String>? = null,
    /** True while Save writes, or while the events are counted. Another press does nothing then. */
    val busy: Boolean = false,
) {
    /** True for "Edit calendar", which also has **Delete**. */
    val isEdit: Boolean
        get() = stored != null
}

/**
 * The ViewModel of the calendar dialog, which **New calendar** and a tap on
 * a calendar in Settings open. It writes through [repository] and shows its
 * snackbars in [snackbars]. If the calendar is deleted elsewhere, the
 * dialog closes (rule 3). **Delete** is written in [deletes], a scope that
 * lives as long as the app: the dialog is gone by then, so a delete that
 * waits for other work must not go with the screen.
 *
 * Every other change runs in [work] on top of the ViewModel's scope. Tests
 * pass `Dispatchers.Unconfined`.
 */
class CalendarDialogViewModel(
    private val repository: CalendarRepository,
    private val snackbars: CalendarSnackbars,
    private val deletes: CoroutineScope,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val dialog = MutableStateFlow<CalendarDialog?>(null)

    /** The dialog, while it is open. */
    val state: StateFlow<CalendarDialog?> = dialog.asStateFlow()

    init {
        // A read that fails closes nothing, and the next one that works counts.
        viewModelScope.launch(work) {
            dialog.map { it?.stored?.id }.distinctUntilChanged().collectLatest { id ->
                if (id != null) repository.calendarList().ignoreReadFailure().filter { list -> list.calendars.none { it.id == id } }.collect { closeIfOpenOn(id) }
            }
        }
    }

    /** **New calendar**, beside [calendars], those that Settings shows. It starts in the first colour after teal that none of them has. */
    fun openNew(calendars: List<OwnCalendar>) = open(CalendarDialog(stored = null, name = "", CalendarColour.forANew(calendars.map { it.colour })))

    /** A tap on [calendar]. */
    fun openEdit(calendar: OwnCalendar) = open(CalendarDialog(calendar, calendar.name, calendar.colour))

    private fun open(next: CalendarDialog) {
        dialog.compareAndSet(null, next)
    }

    /** The user typed in **Name**. It has one line. A shown problem of the name follows what is typed. */
    fun onNameChange(text: String) = change { open ->
        val name = TextRules.NAME.typed(text)
        val problem = when (open.problem) {
            CalendarProblem.EMPTY, CalendarProblem.TOO_LONG -> problemOf(name)
            else -> open.problem
        }
        open.copy(name = name, problem = problem)
    }

    /** The user chose [colour]. */
    fun onColourChange(colour: CalendarColour) = change { it.copy(colour = colour) }

    /** **Save**. A wrong name shows its words and nothing is written. With no change it closes and writes nothing. Else it writes the name and the colour, each only if it changed, and closes. */
    fun save() {
        val open = dialog.value ?: return
        if (open.busy || open.deletes != null) return
        problemOf(open.name)?.let { problem ->
            dialog.value = open.copy(problem = problem)
            return
        }
        val name = TextRules.NAME.saved(open.name)
        val writing = open.copy(problem = null, busy = true)
        dialog.value = writing
        viewModelScope.launch(work) {
            val problem = try {
                if (open.stored == null) {
                    if (repository.addCalendar(name, open.colour) == null) CalendarProblem.TOO_MANY else null
                } else {
                    // Also when the calendar was deleted in that moment: then nothing is written.
                    repository.changeCalendar(open.stored.id, name.takeIf { it != open.stored.name }, open.colour.takeIf { it != open.stored.colour })
                    null
                }
            } catch (_: SQLException) {
                CalendarProblem.COULD_NOT_SAVE
            }
            dialog.compareAndSet(writing, if (problem == null) null else open.copy(problem = problem))
        }
    }

    /** **Delete**: counts the events of the calendar and asks. If they cannot be read, the snackbar says so. */
    fun delete() {
        val open = dialog.value ?: return
        val calendar = open.stored ?: return
        if (open.busy || open.deletes != null) return
        val counting = open.copy(busy = true)
        dialog.value = counting
        viewModelScope.launch(work) {
            val counted = try {
                repository.eventIdsOf(calendar.id)
            } catch (_: SQLException) {
                snackbars.show(CalendarMessage.CouldNotChange)
                null
            }
            dialog.compareAndSet(counting, open.copy(deletes = counted))
        }
    }

    /**
     * **Delete** in the question: the dialog closes at once, so a second
     * press does nothing, and the calendar goes with the events that the
     * question counted. The snackbar "Calendar deleted" offers **Undo**.
     */
    fun confirmDelete() {
        val open = dialog.value ?: return
        val calendar = open.stored ?: return
        val counted = open.deletes ?: return
        dialog.value = null
        // Read where the press arrives: a leave while the delete waits for other work ends its Undo.
        val pressed = snackbars.leaveCount()
        deletes.launch {
            try {
                snackbars.offer(pressed, deleting = calendar.id) { repository.deleteCalendar(calendar.id, counted)?.let(CalendarMessage::Deleted) }
            } catch (_: SQLException) {
                snackbars.show(CalendarMessage.CouldNotChange)
            }
        }
    }

    /** **Cancel** in the question: the dialog shows again. */
    fun cancelDelete() {
        dialog.value = dialog.value?.copy(deletes = null)
    }

    /** **Cancel**: the dialog closes and nothing is written. While Save writes it does nothing: the dialog closes when the write ends. */
    fun cancel() {
        if (dialog.value?.busy != true) dialog.value = null
    }

    /** The calendar [id] is deleted. A dialog open on it closes. One that is saving ends by its write. */
    private fun closeIfOpenOn(id: String) {
        val open = dialog.value ?: return
        if (open.stored?.id == id && !open.busy) dialog.compareAndSet(open, null)
    }

    private fun problemOf(name: String): CalendarProblem? = when (TextRules.NAME.problemOf(name)) {
        TextProblem.EMPTY -> CalendarProblem.EMPTY
        TextProblem.TOO_LONG -> CalendarProblem.TOO_LONG
        null -> null
    }

    /** Changes the open dialog. While it writes, or while the question shows, it takes no change. */
    private fun change(edit: (CalendarDialog) -> CalendarDialog) {
        val open = dialog.value ?: return
        if (!open.busy && open.deletes == null) dialog.value = edit(open)
    }
}
