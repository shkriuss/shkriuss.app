package app.shkriuss.feature.tasks

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.ignoreReadFailure
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID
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

/**
 * The task form, "New task" ([taskId] null) or "Edit task"
 * (docs/apps/tasks/spec.md, "The task form"). It keeps what the user
 * typed while the phone is turned. [repeat], [weekdays] and the reminder
 * show only with a due date; [weekdays] stay as they are while another
 * repeat is chosen, and **Remove** clears them with the due date.
 */
data class TaskForm(
    /** The task being edited, or null for a new one. */
    val taskId: String?,
    /** The title field, as typed. */
    val title: String,
    /** The list chosen, or [INBOX]. */
    val listId: String,
    /** The due date, or null: "No due date". */
    val date: LocalDate?,
    /** The repeat chosen. [Repeat.ONCE] without a due date. */
    val repeat: Repeat = Repeat.ONCE,
    /** The days chosen for Every week ([Weekdays]). */
    val weekdays: Int = Weekdays.NONE,
    /** The reminder time, in minutes after midnight, while **Remind me** is on, else null. */
    val remindMinute: Int? = null,
    /** After a Save with a wrong title: the words under the field. */
    val titleError: TextProblem? = null,
    /** After a Save of a reminder moment that is not later than the current minute: "That time has passed." */
    val timeError: Boolean = false,
    /** After a Save of Every week with no day: "Choose at least one day." */
    val daysError: Boolean = false,
    /** After a Save of a new task while 5,000 are kept: "Tasks keeps 5,000 tasks. Delete some to add more." */
    val limitError: Boolean = false,
    /**
     * After a Save of a repeat or a reminder time on a task whose due date
     * sync removed while the form was open: "This task has no due date
     * now. Add one to repeat it." or "... Add one to set a reminder.",
     * under the due date. Nothing was written. The form then shows the due
     * date as it is stored now: none. The words go with a new due date, or
     * at the next Save.
     */
    val dueDateGone: DueDateNeededFor? = null,
    /**
     * After a Save that the database refused: "Could not save the task. Try
     * again.", in the form, above its buttons (the owner's decision). A
     * snackbar would go away by itself. Nothing was written. It stays until
     * the next Save.
     */
    val saveFailed: Boolean = false,
    /** Counts the Saves refused for a wrong title. At each one the screen scrolls to the title, which may be out of sight. */
    val titleRefusals: Int = 0,
    /** True while Save writes. Another Save does nothing then, and the form takes no change. */
    val saving: Boolean = false,
    /** True while the question "Discard your changes?" shows. */
    val asksDiscard: Boolean = false,
    /** The task as stored when the form opened, for Edit. A Save with no change writes nothing. */
    val stored: Task? = null,
    /** What the form opened with. */
    val first: FirstFields,
) {
    /** True for "Edit task", which also offers Delete. */
    val isEdit: Boolean
        get() = taskId != null

    /** True after a Save that wrote nothing and says why above the buttons, until the next Save. */
    val saveRefused: Boolean
        get() = saveFailed || limitError

    /** True if Back, a swipe down or a tap outside asks before it closes the form: it has a change, or its last Save was refused. */
    val asksBeforeClosing: Boolean
        get() = saveRefused || FormRules.isChanged(this)

    /** True while the buttons and the fields of the form count. */
    internal val takesPresses: Boolean
        get() = !saving && !asksDiscard

    /** True while **Remind me** is on. */
    val remind: Boolean
        get() = remindMinute != null

    /** The Time row as a [LocalTime], while **Remind me** is on. */
    val remindTime: LocalTime?
        get() = remindMinute?.let { LocalTime.of(it / MINUTES_PER_HOUR, it % MINUTES_PER_HOUR) }

    private companion object {
        const val MINUTES_PER_HOUR = 60
    }
}

/**
 * What a task form opened with. A Save that was refused because sync
 * changed the due date changes [TaskForm.stored], but never this: what the
 * user chose still counts as a change.
 */
data class FirstFields(
    /** The title, empty for a new task. */
    val title: String,
    /** The list, or [INBOX]. */
    val listId: String,
    /** The due date with its repeat and its reminder, or null for none. */
    val due: Due?,
)

/** What a due date was asked for, after a Save found that the task has no due date now ([TaskForm.dueDateGone]). */
enum class DueDateNeededFor {
    /** A repeat was chosen in the form: "This task has no due date now. Add one to repeat it." */
    REPEAT,

    /** The reminder time or **Remind me** changed in the form: "This task has no due date now. Add one to set a reminder." */
    REMINDER,
}

/** What the form shows. */
data class FormScreen(
    /** The form, while it is open. */
    val form: TaskForm? = null,
    /** True if the database could not be read: "Could not open your tasks." The form keeps what was typed. */
    val failed: Boolean = false,
    /** The list the form shows: null for Inbox, also for a list that is deleted or not stored. */
    val list: TaskList? = null,
    /** Inbox and every list, for the list dialog, in the order of Lists. */
    val lists: List<TaskList> = emptyList(),
    /** For a repeat, the line "Dates: Wed 18 Nov, Fri 20 Nov, Mon 23 Nov, …": the first three dates the form gives. */
    val dates: List<LocalDate> = emptyList(),
    /** For a done task, the line "Done on Mon 16 Nov.", as the phone's clock shows that day. */
    val doneOn: LocalDate? = null,
    /** The snackbar after a Save or a Delete, while it shows. */
    val snackbar: TasksSnackbar? = null,
    /**
     * Counts the forms opened. The screen starts each form afresh by it:
     * at its top, with the keyboard on the title of a new task.
     */
    val opening: Int = 0,
)

/** The rules of the form as plain code (docs/apps/tasks/spec.md, "The task form" and "Repeats"). */
object FormRules {
    /** The reminder time a reminder starts at, unless 09:00 has passed on a due day of today. */
    const val START_MINUTE: Int = 9 * 60

    /**
     * Where the Time row starts when **Remind me** is turned on, for the
     * due day [day]: 09:00. When [day] is today and 09:00 has passed, the
     * next full hour of today, or 23:59 when no full hour is left. In the
     * minute 23:59 that time has passed too, and Save says so.
     */
    fun startMinute(day: LocalDate, now: ClockReading): Int {
        if (day != now.today || !hasPassed(day, START_MINUTE, now)) return START_MINUTE
        val nextHour = now.local.truncatedTo(ChronoUnit.HOURS).plusHours(1)
        return if (nextHour.toLocalDate() == now.today) nextHour.hour * MINUTES_PER_HOUR else TaskLimits.LAST_MINUTE
    }

    /**
     * True if the reminder moment on [day] at [minuteOfDay] is not later
     * than the current minute: "That time has passed." The moment decides,
     * as in Reminders: in the second pass of the hour that happens twice,
     * 02:45 is the first 02:45, which has passed; on the day the clock
     * jumps from 02:00 to 03:00, 02:30 is the moment 03:30, so at 03:10 it
     * is still to come.
     */
    fun hasPassed(day: LocalDate, minuteOfDay: Int, now: ClockReading): Boolean =
        now.millisOf(day.atStartOfDay().plusMinutes(minuteOfDay.toLong())) <= now.millis

    /**
     * What the form gives, as Save would store it ("Repeats", point 2). A
     * repeat counts from the date in the form, and the due day is its
     * first date on or after it. Without a repeat, the due day is the date
     * in the form. While the date, the repeat and the days are as stored,
     * the stored due day and repeat stay, with the form's reminder time.
     * Null with no due date, and also for a repeat with no date up to
     * 9999-12-31, or Every week with no day.
     */
    fun dueOf(form: TaskForm): Due? {
        val date = form.date ?: return null
        val stored = form.stored?.due
        if (stored != null && !datesChanged(form)) return stored.copy(remindMinute = form.remindMinute)
        if (form.repeat == Repeat.ONCE) return Due(date, null, form.remindMinute)
        if (form.repeat == Repeat.WEEKLY && form.weekdays == Weekdays.NONE) return null
        val repeat = TaskRepeat(form.repeat, date, if (form.repeat == Repeat.WEEKLY) form.weekdays else Weekdays.NONE)
        val day = RepeatDates.firstOnOrAfter(repeat, date) ?: return null
        return Due(day, repeat, form.remindMinute)
    }

    /**
     * True if the due date, the repeat or the days in the form are not
     * those stored. Always true for a new task. Each counts on its own at
     * Save (rule 8): [dateChanged], [repeatChanged], [daysChanged].
     */
    fun datesChanged(form: TaskForm): Boolean = dateChanged(form) || repeatChanged(form) || daysChanged(form)

    /** True if the due date in the form is not the one stored, also when it was removed. Always true for a new task. */
    fun dateChanged(form: TaskForm): Boolean {
        val stored = form.stored ?: return true
        return stored.due?.day != form.date
    }

    /** True if the repeat in the form is not the one stored. Always true for a new task. */
    fun repeatChanged(form: TaskForm): Boolean {
        val stored = form.stored ?: return true
        return (stored.due?.repeatKind ?: Repeat.ONCE) != form.repeat
    }

    /** True if the form has Every week with other days than those stored. Always true for a new task. */
    fun daysChanged(form: TaskForm): Boolean {
        val stored = form.stored ?: return true
        return form.repeat == Repeat.WEEKLY && stored.due?.repeat?.weekdays != form.weekdays
    }

    /** True if **Remind me** or the time in the form are not those stored. For a new task: true if it has a reminder. */
    fun reminderChanged(form: TaskForm): Boolean {
        val stored = form.stored ?: return form.remindMinute != null
        return stored.due?.remindMinute != form.remindMinute
    }

    /** True if the form holds something else than it opened with, as the user sees it and Save would write it. */
    fun isChanged(form: TaskForm): Boolean {
        val first = form.first
        return TextRules.TITLE.clean(form.title) != first.title ||
            form.listId != first.listId ||
            form.date != first.due?.day ||
            form.repeat != (first.due?.repeatKind ?: Repeat.ONCE) ||
            (form.repeat == Repeat.WEEKLY && form.weekdays != first.due?.repeat?.weekdays) ||
            form.remindMinute != first.due?.remindMinute
    }

    /** The first three dates of a repeat the form gives, for the line "Dates: ...". None without a repeat. */
    fun datesOf(form: TaskForm): List<LocalDate> {
        val due = dueOf(form) ?: return emptyList()
        val repeat = due.repeat ?: return emptyList()
        return RepeatDates.datesFrom(repeat, due.day, DATES_SHOWN)
    }

    private const val DATES_SHOWN = 3
    private const val MINUTES_PER_HOUR = 60
}

/**
 * The ViewModel of the task form, a bottom sheet at every width, which
 * Today, a list and a notification open: a new task from **Add a task**,
 * an existing one from a tap on its row. It checks the form as the spec
 * says, writes through [repository], and shows the snackbar of a Save or
 * a Delete.
 *
 * Save and Delete take one press at a time and close the form after it.
 * A save the database refuses changes nothing: the form stays open with
 * what was typed, and says "Could not save the task. Try again."
 * ([TaskForm.saveFailed]), and opens again if its sheet was swiped away
 * while it wrote ([dismissSheet]). [onSaved] runs after each new or changed task is written, so
 * that the question for notifications can follow it.
 *
 * A form open on a task that is deleted elsewhere closes. Every change
 * runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class TaskFormViewModel(
    private val repository: TasksRepository,
    private val time: TasksTime,
    now: TasksNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val onSaved: (Task) -> Unit = {},
) : ViewModel() {
    /**
     * Drawn at random. What Android keeps of the dialogs of the form belongs to
     * this ID, and after Android stopped the app a new ViewModel has another
     * one. The ViewModel itself can't take its place: on some phones its hash
     * can be the same number again.
     */
    val id: UUID = UUID.randomUUID()

    private val form = MutableStateFlow<TaskForm?>(null)
    private val snackbar = MutableStateFlow<TasksSnackbar?>(null)
    private val opened = MutableStateFlow(0)
    private val rows = RowActions(repository, time, viewModelScope, work, snackbar)

    /**
     * What the form shows. A read of the lists that fails shows as
     * [FormScreen.failed], and the form goes on taking what is typed, so
     * Cancel still closes it. The list dialog's order is the phone's
     * language order at each reading of [now], as on Lists.
     */
    val state: StateFlow<FormScreen> =
        combine(form, repository.lists(), now.reading, snackbar, opened) { open, read, reading, shown, opening ->
            val lists = read.getOrDefault(emptyList())
            FormScreen(
                form = open,
                failed = read.isFailure,
                list = open?.let { lists.firstOrNull { list -> list.id == it.listId } },
                lists = TaskOrder.byName(lists),
                dates = open?.let(FormRules::datesOf).orEmpty(),
                doneOn = open?.stored?.doneAt?.let { reading.local(it).toLocalDate() },
                snackbar = shown,
                opening = opening,
            )
        }.stateIn(viewModelScope + work, SharingStarted.Eagerly, FormScreen())

    init {
        // A task deleted anywhere closes a form open on it: a Save there could write nothing. The list can be a moment
        // behind the database, so a task missing from it is looked up once more before its form closes. A read that
        // fails closes nothing, and the next one that works looks again.
        viewModelScope.launch(work) {
            combine(form, repository.tasks().ignoreReadFailure()) { open, live -> open?.taskId?.takeIf { id -> live.none { it.id == id } } }
                .collect { missing -> if (missing != null && isGone { repository.findTask(missing) }) closeIfDeleted(missing) }
        }
    }

    /** **Add a task** on Today: a new task due today, in Inbox. */
    fun openNewDueToday() = openNew(INBOX, time.reading().today)

    /** **Add a task** in a list: a new task in the list [listId], or Inbox for [INBOX], with no due day. */
    fun openNewIn(listId: String) = openNew(listId, null)

    private fun openNew(listId: String, date: LocalDate?) {
        val first = FirstFields(title = "", listId = listId, due = date?.let { Due(it, null, null) })
        form.value = TaskForm(taskId = null, title = first.title, listId = listId, date = date, first = first)
        opened.update { it + 1 }
    }

    /** A tap on a row: the form of [task]. */
    fun openEdit(task: Task) {
        val due = task.due
        form.value = TaskForm(
            taskId = task.id,
            title = task.title,
            listId = task.listId,
            date = due?.day,
            repeat = due?.repeatKind ?: Repeat.ONCE,
            weekdays = due?.repeat?.weekdays ?: Weekdays.NONE,
            remindMinute = due?.remindMinute,
            stored = task,
            first = FirstFields(task.title, task.listId, due),
        )
        opened.update { it + 1 }
    }

    /** The user typed in the title field. It has one line. A shown error follows what is typed. */
    fun onTitleChange(text: String) = change { open ->
        val title = TextRules.TITLE.oneLine(text)
        open.copy(title = title, titleError = open.titleError?.let { TextRules.TITLE.problemOf(title) })
    }

    /** The user chose a list in the list dialog: [listId], or [INBOX]. */
    fun onListChange(listId: String) = change { it.copy(listId = listId) }

    /**
     * The user picked a due date in `ShkDatePicker`, from today to 31 Dec
     * 2100, by **Add a due date** or a tap on the date. An earlier due date
     * stays until it is changed.
     */
    fun onDateChange(date: LocalDate) = change { open ->
        val today = time.reading().today
        open.copy(date = date.coerceIn(today, TaskLimits.lastPickerDate(today)), timeError = false, dueDateGone = null)
    }

    /**
     * **Remove** beside the due date: no due date, and so no repeat, no
     * days and no reminder. Every week chosen after a new date then
     * selects the day of that date.
     */
    fun removeDate() = change { open ->
        open.copy(date = null, repeat = Repeat.ONCE, weekdays = Weekdays.NONE, remindMinute = null, timeError = false, daysError = false)
    }

    /** The user chose [repeat]. Only with a due date. Choosing Every week with no day chosen selects the day of the date. */
    fun onRepeatChange(repeat: Repeat) = change { open ->
        val date = open.date ?: return@change open
        val weekdays = if (repeat == Repeat.WEEKLY && open.weekdays == Weekdays.NONE) Weekdays.bitOf(date.dayOfWeek) else open.weekdays
        open.copy(repeat = repeat, weekdays = weekdays, timeError = false, daysError = open.daysError && weekdays == Weekdays.NONE)
    }

    /** The user chose [day] of the week, or not. */
    fun onDayChange(day: DayOfWeek, chosen: Boolean) = change { open ->
        val weekdays = Weekdays.with(open.weekdays, day, chosen)
        open.copy(weekdays = weekdays, timeError = false, daysError = open.daysError && weekdays == Weekdays.NONE)
    }

    /**
     * **Remind me** turned on or off. Only with a due date. Turned on, the
     * time starts at 09:00, or at the next full hour when the due day is
     * today and 09:00 has passed.
     */
    fun onRemindChange(on: Boolean) = change { open ->
        val date = open.date ?: return@change open
        val minute = if (!on) null else open.remindMinute ?: FormRules.startMinute(FormRules.dueOf(open)?.day ?: date, time.reading())
        open.copy(remindMinute = minute, timeError = false)
    }

    /** The user picked a time in `ShkTimePicker`. The picker itself refuses a time that [timeHasPassed]. */
    fun onTimeChange(picked: LocalTime) = change { open ->
        if (open.remindMinute == null) open else open.copy(remindMinute = minuteOf(picked), timeError = false)
    }

    /** True if the time picker refuses [picked] with "That time has passed.": its reminder moment is not later than the current minute. */
    fun timeHasPassed(picked: LocalTime): Boolean {
        val open = form.value ?: return false
        val due = FormRules.dueOf(open.copy(remindMinute = minuteOf(picked))) ?: return false
        return FormRules.hasPassed(due.day, minuteOf(picked), time.reading())
    }

    /**
     * Save. A wrong field shows its words and nothing is written. With no
     * change it closes and writes nothing. Otherwise it writes and closes;
     * a new task shows "Task added". A new task while 5,000 are kept is
     * refused: the form stays, with its words. A write the database
     * refuses keeps the form open with what was typed. A refused save
     * opens the form again if its sheet was swiped away while it wrote
     * ([dismissSheet]).
     */
    fun save() {
        val open = form.value?.takeIf { it.takesPresses } ?: return
        val now = time.reading()
        val title = TextRules.TITLE.clean(open.title)
        val stored = open.stored
        val datesChanged = FormRules.datesChanged(open)
        val reminderChanged = FormRules.reminderChanged(open)
        val listChanged = stored == null || stored.listId != open.listId
        val titleChanged = stored == null || stored.title != title
        if (stored != null && !datesChanged && !reminderChanged && !listChanged && !titleChanged) {
            form.value = null
            return
        }
        val due = FormRules.dueOf(open)
        val weeklyWithNoDay = open.date != null && open.repeat == Repeat.WEEKLY && open.weekdays == Weekdays.NONE
        val titleError = TextRules.TITLE.problemOf(open.title)
        val checked = open.copy(
            titleError = titleError,
            titleRefusals = if (titleError != null) open.titleRefusals + 1 else open.titleRefusals,
            // Also a repeat with no date up to 9999-12-31: only a due date near it, from a restore, can have none.
            daysError = weeklyWithNoDay || (open.date != null && due == null),
            // Checked only when the due date, the repeat, the days, the time or Remind me changed (rule 3).
            timeError = (datesChanged || reminderChanged) && due?.remindMinute?.let { FormRules.hasPassed(due.day, it, now) } == true,
            limitError = false,
            dueDateGone = null,
            saveFailed = false,
        )
        if (checked.titleError != null || checked.daysError || checked.timeError) {
            form.value = checked
            return
        }
        val writing = checked.copy(saving = true)
        form.value = writing
        val opening = opened.value
        viewModelScope.launch(work) {
            val saved = try {
                if (stored == null) {
                    repository.addTask(NewTask(title, open.listId, due), now)
                } else {
                    val dueEdit = DueEdit(
                        due = due,
                        dateChanged = FormRules.dateChanged(open),
                        repeatChanged = FormRules.repeatChanged(open),
                        daysChanged = FormRules.daysChanged(open),
                        reminderChanged = reminderChanged,
                    )
                    val edit = TaskEdit(
                        title = title.takeIf { titleChanged },
                        listId = open.listId.takeIf { listChanged },
                        due = dueEdit.takeIf { datesChanged || reminderChanged },
                    )
                    repository.changeTask(stored.id, edit, now)
                }
            } catch (_: SQLException) {
                // Nothing changed. Only the form that was saved stays open, with what was typed, and says so.
                stayOpen(writing, opening, checked.copy(saveFailed = true))
                return@launch
            } catch (gone: NoDueDateException) {
                // Nothing changed. The task has no due date now: the form shows none, keeps the title and the list, and asks for one.
                stayOpen(writing, opening, withoutDueDate(checked, if (gone.forRepeat) DueDateNeededFor.REPEAT else DueDateNeededFor.REMINDER))
                return@launch
            } catch (passed: ReminderPassedException) {
                // Nothing changed. Sync changed the due date, and there the time has passed: the form shows what Save would write.
                stayOpen(writing, opening, withStoredDue(checked, passed.due, passed.stored))
                return@launch
            }
            // Only the form that was saved closes, or says it was refused. A form opened while it wrote stays as it is.
            if (saved == null && stored == null) {
                stayOpen(writing, opening, checked.copy(limitError = true))
                return@launch
            }
            form.compareAndSet(writing, null)
            if (saved == null) return@launch
            if (stored == null) snackbar.value = TasksSnackbar.TaskAdded()
            onSaved(saved)
        }
    }

    /**
     * [open] after a Save found that its task has no due date now: the due
     * date as stored now, none, so with no repeat, days or reminder, and
     * the words that ask for a date [neededFor] a repeat or a reminder.
     * The title and the list stay as typed. A new due date then counts as
     * a change, and the next Save writes it.
     */
    private fun withoutDueDate(open: TaskForm, neededFor: DueDateNeededFor): TaskForm = open.copy(
        date = null,
        repeat = Repeat.ONCE,
        weekdays = Weekdays.NONE,
        remindMinute = null,
        stored = open.stored?.copy(due = null),
        dueDateGone = neededFor,
    )

    /**
     * [open] after a Save found that its reminder time has passed on the
     * due date the Save gives, which sync changed: what the Save would
     * have written, [due], and the words "That time has passed." under
     * the time. That is the form's own date, repeat, days and time, with
     * the parts it did not change as they are stored now. The title and
     * the list stay as typed, so a later time, or a new date, can be
     * saved. The task as the form knows it becomes the one stored now,
     * [stored], so the next Save counts its changes from there.
     */
    private fun withStoredDue(open: TaskForm, due: Due, stored: Due?): TaskForm = open.copy(
        date = due.day,
        repeat = due.repeatKind,
        weekdays = due.repeat?.weekdays ?: Weekdays.NONE,
        remindMinute = due.remindMinute,
        stored = open.stored?.copy(due = stored),
        timeError = true,
    )

    /**
     * The save of [writing] was refused and wrote nothing: its form stays
     * open as [refused], with what was typed and its words. If
     * [dismissSheet] closed it while it wrote, it opens again, unless
     * another form opened since [opening].
     */
    private fun stayOpen(writing: TaskForm, opening: Int, refused: TaskForm) {
        if (form.compareAndSet(writing, refused)) return
        if (opened.value == opening && form.compareAndSet(null, refused)) opened.update { it + 1 }
    }

    /** Cancel: the form closes and nothing is written. While Save writes it does nothing: the form closes when the write ends. */
    fun cancel() = form.update { open -> open?.takeUnless { it.takesPresses } }

    /**
     * The sheet of the form was swiped away, or closed with Back or by a
     * tap above it. A form that [TaskForm.asksBeforeClosing] stays, without
     * its sheet, and "Discard your changes?" asks. Any other form closes.
     *
     * While Save writes, the form closes at once: that save goes on, and a
     * new task it adds still shows "Task added". If the save is refused,
     * the form opens again with what was typed and its words, unless
     * another form opened meanwhile. A save that is refused while the sheet
     * still slides down finds the form here with its words, so it asks.
     */
    fun dismissSheet() = form.update { open -> open?.takeIf { !it.saving && it.asksBeforeClosing }?.copy(asksDiscard = true) }

    /** **Discard** in "Discard your changes?": the form closes and nothing is written. */
    fun discard() = form.update { open -> open?.takeUnless { it.asksDiscard } }

    /** **Keep editing** in "Discard your changes?", or Back from it: the sheet comes back with all that was typed. */
    fun keepEditing() = form.update { it?.copy(asksDiscard = false) }

    /**
     * Delete in "Edit task": the form closes at once, so a second press
     * does nothing, the task is marked as deleted, and the snackbar "Task
     * deleted" offers Undo. While Save writes it does nothing.
     */
    fun delete() {
        val open = form.value?.takeIf { it.takesPresses } ?: return
        val id = open.taskId ?: return
        form.value = null
        viewModelScope.launch(work) {
            rows.changing { repository.deleteTask(id) }?.let { snackbar.value = TasksSnackbar.TaskDeleted(it) }
        }
    }

    /** **Undo** in [pressed], the snackbar "Task deleted" that showed it: the task comes back. */
    fun undo(pressed: TasksSnackbar) = rows.undo(pressed)

    /** [gone], the snackbar that showed, went away without Undo. */
    fun snackbarDismissed(gone: TasksSnackbar) = rows.dismissed(gone)

    /** The task [id] is deleted. A form open on it closes and writes nothing. One that is saving ends by its write. */
    private fun closeIfDeleted(id: String) {
        val open = form.value ?: return
        if (open.taskId == id && !open.saving) form.compareAndSet(open, null)
    }

    /** Changes the open form by [edit]. While Save writes, the form takes no change. */
    private fun change(edit: (TaskForm) -> TaskForm) {
        form.value = form.value?.let { open -> if (open.takesPresses) edit(open) else open }
    }

    private fun minuteOf(time: LocalTime): Int = time.hour * MINUTES_PER_HOUR + time.minute

    private companion object {
        const val MINUTES_PER_HOUR = 60
    }
}
