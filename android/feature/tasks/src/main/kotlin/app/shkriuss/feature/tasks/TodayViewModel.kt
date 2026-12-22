package app.shkriuss.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

/** What Today shows (docs/apps/tasks/spec.md, "Today"). */
data class TodayScreen(
    /** False until the first read of the database is in. */
    val loaded: Boolean,
    /** True if the database could not be read: "Could not open your tasks." */
    val failed: Boolean = false,
    /** Today, so that a row of Overdue can say its date. */
    val today: LocalDate,
    /** Section Overdue: open tasks with a due day before today, oldest first. */
    val overdue: List<TaskRow> = emptyList(),
    /** Section Today: open tasks due today. */
    val dueToday: List<TaskRow> = emptyList(),
    /** The snackbar of a tick or an Undo, while it shows. */
    val snackbar: TasksSnackbar? = null,
    /**
     * True while an open task has a reminder to come: its alarm waits, or
     * is due and not shown yet. Only then does the line about
     * notifications show (spec, "Today", point 2).
     */
    val reminderToCome: Boolean = false,
) {
    /** True with nothing overdue and nothing due today: "Nothing due today." */
    val isEmpty: Boolean
        get() = loaded && !failed && overdue.isEmpty() && dueToday.isEmpty()
}

/**
 * The ViewModel of Today, the start destination. The sections follow the
 * database and [now], the one source of the clock: from midnight on, a
 * task due yesterday is overdue. Whether a reminder is to come follows
 * the phone-only entries too. A tick marks a task done, or moves a
 * repeating task to its next date, with a snackbar that offers Undo.
 * **Add a task** opens the [TaskFormViewModel], due today, in Inbox.
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class TodayViewModel(
    repository: TasksRepository,
    time: TasksTime,
    now: TasksNow,
    work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val snackbar = MutableStateFlow<TasksSnackbar?>(null)
    private val rows = RowActions(repository, time, viewModelScope, work, snackbar)

    /** What the screen shows. A snackbar stays while the database cannot be read: its Undo still counts. */
    val state: StateFlow<TodayScreen> =
        combine(repository.tasksAndLists(), now.reading, snackbar, repository.entries) { read, reading, shown, entries ->
            val (tasks, lists) = read.getOrElse {
                return@combine TodayScreen(loaded = true, failed = true, today = reading.today, snackbar = shown)
            }
            val sections = TaskOrder.today(tasks, lists, reading.today)
            TodayScreen(
                loaded = true,
                today = reading.today,
                overdue = sections.overdue,
                dueToday = sections.dueToday,
                snackbar = shown,
                reminderToCome = tasks.any { TaskReminders.alarmOf(it, entries[it.id], reading) != null },
            )
        }.stateIn(viewModelScope + work, SharingStarted.Eagerly, TodayScreen(loaded = false, today = now.reading.value.today))

    /** A tick on [row]. */
    fun tick(row: TaskRow) = rows.tick(row)

    /** **Undo** in [pressed], the snackbar that showed it. */
    fun undo(pressed: TasksSnackbar) = rows.undo(pressed)

    /** [gone], the snackbar that showed, went away without Undo. */
    fun snackbarDismissed(gone: TasksSnackbar) = rows.dismissed(gone)
}
