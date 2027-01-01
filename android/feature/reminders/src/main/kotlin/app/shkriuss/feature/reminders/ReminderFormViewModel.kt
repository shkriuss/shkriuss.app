package app.shkriuss.feature.reminders

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.ignoreReadFailure
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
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
 * The reminder form, "New reminder" ([reminderId] null) or "Edit
 * reminder" (docs/apps/reminders/spec.md, "The reminder form"). It keeps
 * what the user typed while the phone is turned. [date] is shown for Once,
 * Every month and Every year, [weekdays] for Every week; both stay as they
 * are while another repeat is chosen.
 */
data class ReminderForm(
    /** The reminder being edited, or null for a new one. */
    val reminderId: String?,
    /** The title field, as typed. */
    val title: String,
    /** The repeat chosen. */
    val repeat: Repeat,
    /** The date row. */
    val date: LocalDate,
    /** The days chosen for Every week ([Weekdays]). */
    val weekdays: Int,
    /** The time row, in minutes after midnight. */
    val minuteOfDay: Int,
    /** After a Save with a wrong title: the words under the field. */
    val titleError: TitleProblem? = null,
    /** After a Save of a one-time reminder whose time has passed: "That time has passed." */
    val timeError: Boolean = false,
    /** After a Save of Every week with no day: "Choose at least one day." */
    val daysError: Boolean = false,
    /** After a Save of a new reminder while 500 are kept: "Reminders keeps 500 reminders. Delete one to add another." */
    val limitError: Boolean = false,
    /**
     * After a Save that the database refused, as on a full disk: "Could not
     * save the reminder. Try again.", in the form, above its buttons. A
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
    /** While [asksDiscard]: the form that was asked for beside this one, which **Discard** opens in its place. Null to close alone. */
    internal val opensInstead: ReminderForm? = null,
    /** The reminder as stored when the form opened, for Edit. A Save with no change writes nothing. */
    val stored: Reminder? = null,
    /** The date, the time and the repeat that the form opened with. */
    val first: Schedule,
) {
    /** True for "Edit reminder", which also offers Delete. */
    val isEdit: Boolean
        get() = reminderId != null

    /** True after a Save that wrote nothing and says why above the buttons, until the next Save. */
    val saveRefused: Boolean
        get() = saveFailed || limitError

    /** True if Back, a swipe down or a tap outside asks before it closes the form: it has a change, or its last Save was refused. */
    val asksBeforeClosing: Boolean
        get() = saveRefused || FormRules.isChanged(this)

    /** True while the buttons and the fields of the form count. */
    internal val takesPresses: Boolean
        get() = !saving && !asksDiscard

    /** The time row as a [LocalTime]. */
    val time: LocalTime
        get() = LocalTime.of(minuteOfDay / MINUTES_PER_HOUR, minuteOfDay % MINUTES_PER_HOUR)

    private companion object {
        const val MINUTES_PER_HOUR = 60
    }
}

/** What the form shows. */
data class FormScreen(
    /** The form, while it is open. */
    val form: ReminderForm? = null,
    /** The line "Next: Wed 18 Nov, 18:30": the first time the form gives, as if saved now. Null if it gives none. */
    val next: LocalDateTime? = null,
    /** The snackbar after a Save or a Delete, while it shows. */
    val snackbar: FormSnackbar? = null,
    /**
     * Counts the forms opened. The screen starts each form afresh by it:
     * at its top, with the keyboard on the title of a new reminder, also
     * when **Add a reminder** is tapped beside a new form.
     */
    val opening: Int = 0,
)

/** The snackbars of the form. */
sealed interface FormSnackbar {
    /** "Reminder set for Wed 18 Nov, 18:30." [at] is when it shows next. */
    data class Saved(val at: LocalDateTime) : FormSnackbar

    /** "Reminder deleted", with Undo, which brings the reminder [reminderId] back. */
    data class Deleted(val reminderId: String) : FormSnackbar

    /**
     * "Could not change your reminders. Try again.": a Delete or an Undo
     * that the database refused, as on a full disk. Nothing changed. Each
     * refusal is a snackbar of its own, equal only to itself, so a second
     * one shows again.
     */
    class CouldNotChange : FormSnackbar
}

/**
 * The rules of the form as plain code (spec, "The reminder form").
 */
object FormRules {
    /**
     * A new reminder: Once, today, at the next full hour. At 23:10 that
     * is tomorrow at 00:00. The date is one a reminder can have
     * ([heldToReminderDays]).
     */
    fun newForm(now: ClockReading): ReminderForm {
        val start = now.local.truncatedTo(ChronoUnit.HOURS).plusHours(1)
        val first = Schedule(Repeat.ONCE, start.toLocalDate().heldToReminderDays(), start.hour * MINUTES_PER_HOUR)
        return ReminderForm(
            reminderId = null,
            title = "",
            repeat = first.repeat,
            date = first.date,
            weekdays = first.weekdays,
            minuteOfDay = first.minuteOfDay,
            first = first,
        )
    }

    /**
     * The form of [reminder]. For Every day and Every week, whose date is
     * not shown, the date row starts at [today], should another repeat be
     * chosen.
     */
    fun editForm(reminder: Reminder, today: LocalDate): ReminderForm {
        val schedule = reminder.schedule
        val showsDate = schedule.repeat in DATED
        return ReminderForm(
            reminderId = reminder.id,
            title = reminder.title,
            repeat = schedule.repeat,
            date = if (showsDate) schedule.date else today,
            weekdays = schedule.weekdays,
            minuteOfDay = schedule.minuteOfDay,
            stored = reminder,
            first = schedule,
        )
    }

    /**
     * The schedule the form gives, saved on [today]. For Every day and
     * Every week the date is the day it is saved (spec, table
     * `reminder`).
     */
    fun scheduleOf(form: ReminderForm, today: LocalDate): Schedule = when (form.repeat) {
        Repeat.ONCE, Repeat.MONTHLY, Repeat.YEARLY -> Schedule(form.repeat, form.date, form.minuteOfDay)
        Repeat.DAILY -> Schedule(Repeat.DAILY, today, form.minuteOfDay)
        Repeat.WEEKLY -> Schedule(Repeat.WEEKLY, today, form.minuteOfDay, form.weekdays)
    }

    /**
     * True if the form holds another date, time or repeat than [stored],
     * as the user sees them: the date only where it shows, the days only
     * for Every week.
     */
    fun newTime(stored: Schedule, form: ReminderForm): Boolean =
        stored.repeat != form.repeat ||
            stored.minuteOfDay != form.minuteOfDay ||
            (form.repeat in DATED && stored.date != form.date) ||
            (form.repeat == Repeat.WEEKLY && stored.weekdays != form.weekdays)

    /** True if the form holds another title, date, time or repeat than it opened with, as the user sees them and Save would write them. */
    fun isChanged(form: ReminderForm): Boolean = TitleRules.clean(form.title) != form.stored?.title.orEmpty() || newTime(form.first, form)

    /**
     * True if a one-time reminder at [date] and [minuteOfDay] is not later
     * than the current minute: "That time has passed." The moment decides,
     * as for an occurrence (spec, "Occurrences"): in the second pass of the
     * hour that happens twice, 02:45 is the first 02:45, which has passed;
     * on the day the clock jumps from 02:00 to 03:00, 02:30 is the moment
     * 03:30, so at 03:10 it is still to come.
     */
    fun hasPassed(date: LocalDate, minuteOfDay: Int, now: ClockReading): Boolean =
        now.millisOf(date.atStartOfDay().plusMinutes(minuteOfDay.toLong())) <= now.millis

    /**
     * The line "Next: ...": when the reminder would show, as the phone's
     * clock shows that moment, so a time in the hour that does not exist
     * says 03:30, as the row of Upcoming does. While the date, time and
     * repeat are those stored, it is the alarm the rule gives now, with
     * [entry], this phone's entry: a snooze shows. Otherwise it is the
     * first occurrence of what the form gives whose moment is later than
     * the current minute, as for a reminder saved now. Null with no day of
     * the week, or when nothing would show.
     */
    fun nextOf(form: ReminderForm, now: ClockReading, entry: ReminderEntry? = null): LocalDateTime? {
        if (form.repeat == Repeat.WEEKLY && form.weekdays == Weekdays.NONE) return null
        val stored = form.stored
        val atMillis = if (stored != null && !newTime(stored.schedule, form)) {
            ReminderLists.alarmOf(stored, entry, now)?.atMillis
        } else {
            ReminderRule.firstAfter(scheduleOf(form, now.today), now.currentMinute, now)?.let(now::millisOf)
        }
        return atMillis?.let { now.local(it).truncatedTo(ChronoUnit.MINUTES) }
    }

    /** The repeats that show the date row. */
    private val DATED = setOf(Repeat.ONCE, Repeat.MONTHLY, Repeat.YEARLY)

    private const val MINUTES_PER_HOUR = 60
}

/**
 * The ViewModel of the reminder form, which both lists open: a new
 * reminder from **Add a reminder** on Upcoming, an existing one from a tap
 * on its row. It checks the form as the spec says, writes through
 * [repository], and shows the snackbar of a Save or a Delete.
 *
 * [onSaved] runs after each Save that wrote, and one with no change, so
 * that the question for notifications can follow it. A save that is
 * refused, at 500 reminders or by the database, keeps the form open with
 * what was typed, and opens it again if its sheet was swiped away while it
 * wrote ([dismissSheet]). Every change runs in [work] on top of the
 * ViewModel's scope. Tests pass `Dispatchers.Unconfined`.
 *
 * A form open on a reminder that is deleted closes, wherever the delete
 * came from: the other list's form, **Delete all** or a restore.
 */
class ReminderFormViewModel(
    private val repository: RemindersRepository,
    private val time: RemindersTime,
    now: RemindersNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val onSaved: () -> Unit = {},
) : ViewModel() {
    private val form = MutableStateFlow<ReminderForm?>(null)
    private val snackbar = MutableStateFlow<FormSnackbar?>(null)
    private val opened = MutableStateFlow(0)

    /**
     * Tells this ViewModel from the one of an earlier run of Reminders, for
     * what the screen keeps ([app.shkriuss.feature.reminders.ui.ListAndForm]).
     * Its hash code cannot: Android may count those up from the same start
     * in each run.
     */
    val id: UUID = UUID.randomUUID()

    /** What the form shows. The line "Next" follows the clock and this phone's entries. */
    val state: StateFlow<FormScreen> =
        combine(form, snackbar, now.reading, opened, repository.entries) { open, shown, reading, opening, entries ->
            val next = open?.let { FormRules.nextOf(it, reading, it.stored?.let { stored -> entries[stored.id] }) }
            FormScreen(form = open, next = next, snackbar = shown, opening = opening)
        }.stateIn(viewModelScope + work, SharingStarted.Eagerly, FormScreen())

    init {
        // A reminder deleted anywhere, by the other list's form, by Delete all or by a restore, closes a form open on it:
        // a Save there could write nothing. The list can be a moment behind the database, so a reminder missing from it
        // is looked up once more before its form closes. A read that fails closes nothing, and the next one that works looks
        // again.
        viewModelScope.launch(work) {
            combine(form, repository.reminders().ignoreReadFailure()) { open, live -> open?.reminderId?.takeIf { id -> live.none { it.id == id } } }
                .collect { missing -> if (missing != null && isGone(missing)) closeIfDeleted(missing) }
        }
    }

    /** True if the reminder [id] is deleted, or there is none. False also when the database cannot be read: then no form closes. */
    private suspend fun isGone(id: String): Boolean = try {
        repository.find(id) == null
    } catch (_: SQLException) {
        false
    }

    /** **Add a reminder**: an empty form, Once, today, at the next full hour. An open form beside the list that would lose a change asks first. */
    fun openNew() = askThenOpen(FormRules.newForm(time.reading()))

    /** A tap on a row: the form of [reminder]. An open form beside the list that would lose a change asks first. */
    fun openEdit(reminder: Reminder) = askThenOpen(FormRules.editForm(reminder, time.reading().today))

    /** Also while the question is set but not on the screen yet, as with two rows tapped at once: the later tap takes the place of the first. */
    private fun askThenOpen(next: ReminderForm) {
        val open = form.value
        if (open != null && !open.saving && open.asksBeforeClosing) form.value = open.copy(asksDiscard = true, opensInstead = next) else open(next)
    }

    private fun open(next: ReminderForm) {
        form.value = next
        opened.update { it + 1 }
    }

    /** The user typed in the title field. It has one line. A shown error follows what is typed. */
    fun onTitleChange(text: String) = change { open ->
        val title = TitleRules.oneLine(text)
        open.copy(title = title, titleError = open.titleError?.let { TitleRules.problemOf(title) })
    }

    /** The user chose [repeat]. Choosing Every week with no day chosen selects the day of the date. */
    fun onRepeatChange(repeat: Repeat) = change { open ->
        val weekdays = if (repeat == Repeat.WEEKLY && open.weekdays == Weekdays.NONE) Weekdays.bitOf(open.date.dayOfWeek) else open.weekdays
        open.copy(repeat = repeat, weekdays = weekdays, timeError = false, daysError = open.daysError && weekdays == Weekdays.NONE)
    }

    /** The user picked a date in `ShkDatePicker`, from today to 31 Dec 2100. */
    fun onDateChange(date: LocalDate) = change { open ->
        val today = time.reading().today
        open.copy(date = date.coerceIn(today, ReminderLimits.lastPickerDate(today)), timeError = false)
    }

    /** The user chose [day] of the week, or not. */
    fun onDayChange(day: DayOfWeek, chosen: Boolean) = change { open ->
        val weekdays = Weekdays.with(open.weekdays, day, chosen)
        open.copy(weekdays = weekdays, daysError = open.daysError && weekdays == Weekdays.NONE)
    }

    /** The user picked a time in `ShkTimePicker`. The picker itself refuses a time that [timeHasPassed]. */
    fun onTimeChange(picked: LocalTime) = change { open ->
        open.copy(minuteOfDay = picked.hour * MINUTES_PER_HOUR + picked.minute, timeError = false)
    }

    /**
     * True if the time picker refuses [picked] with "That time has passed.":
     * for Once, the date and [picked] are not later than the current minute.
     */
    fun timeHasPassed(picked: LocalTime): Boolean {
        val open = form.value ?: return false
        return open.repeat == Repeat.ONCE && FormRules.hasPassed(open.date, picked.hour * MINUTES_PER_HOUR + picked.minute, time.reading())
    }

    /**
     * Save. A wrong field shows its words and nothing is written. With no
     * change it closes, writes nothing, and [onSaved] runs. Otherwise it
     * writes, closes, the snackbar says when the reminder shows next, and
     * [onSaved] runs.
     * A new reminder while 500 are kept is refused: the form stays, with
     * its words. A write the database refuses changes nothing: the form
     * stays open with what was typed ([ReminderForm.saveFailed]). A refused
     * save opens the form again if its sheet was swiped away while it wrote
     * ([dismissSheet]).
     */
    fun save() {
        val open = form.value?.takeIf { it.takesPresses } ?: return
        val now = time.reading()
        val title = TitleRules.clean(open.title)
        val stored = open.stored
        val newTime = stored == null || FormRules.newTime(stored.schedule, open)
        if (stored != null && !newTime && title == stored.title) {
            // Nothing to write. It is still a save: the question for notifications follows (the owner's decision 9).
            form.value = null
            onSaved()
            return
        }
        val titleError = TitleRules.problemOf(open.title)
        val checked = open.copy(
            titleError = titleError,
            titleRefusals = if (titleError != null) open.titleRefusals + 1 else open.titleRefusals,
            daysError = open.repeat == Repeat.WEEKLY && open.weekdays == Weekdays.NONE,
            // A change of the title alone keeps a past time.
            timeError = newTime && open.repeat == Repeat.ONCE && FormRules.hasPassed(open.date, open.minuteOfDay, now),
            limitError = false,
            saveFailed = false,
        )
        if (checked.titleError != null || checked.daysError || checked.timeError) {
            form.value = checked
            return
        }
        val schedule = FormRules.scheduleOf(open, now.today)
        val writing = checked.copy(saving = true)
        form.value = writing
        val opening = opened.value
        viewModelScope.launch(work) {
            // The mark is the minute the time was checked in, so a time that was later than it stays later.
            // A new title alone keeps the schedule as it is stored now, and a new time alone the title, also one another
            // form changed meanwhile.
            val saved = try {
                when {
                    stored == null -> repository.add(title, schedule, now)
                    newTime && title == stored.title -> repository.changeSchedule(stored.id, schedule, now)
                    newTime -> repository.change(stored.id, title, schedule, now)
                    else -> repository.changeTitle(stored.id, title)
                }
            } catch (_: SQLException) {
                // Nothing changed. Only the form that was saved stays open, with what was typed, and says so.
                stayOpen(writing, opening, checked.copy(saveFailed = true))
                return@launch
            }
            // Only the form that was saved closes, or says it was refused. A form opened while it wrote stays as it is.
            if (saved == null && stored == null) {
                stayOpen(writing, opening, checked.copy(limitError = true))
                return@launch
            }
            form.compareAndSet(writing, null)
            if (saved == null) return@launch
            onSaved()
            savedSnackbarOf(saved)?.let { snackbar.value = it }
        }
    }

    /**
     * The save of [writing] was refused and wrote nothing: its form stays
     * open as [refused], with what was typed and its words. If
     * [dismissSheet] closed it while it wrote, it opens again, unless
     * another form opened since [opening].
     */
    private fun stayOpen(writing: ReminderForm, opening: Int, refused: ReminderForm) {
        if (form.compareAndSet(writing, refused)) return
        if (opened.value == opening && form.compareAndSet(null, refused)) opened.update { it + 1 }
    }

    /**
     * Cancel: the form closes and nothing is written. While Save writes it
     * does nothing: the write has begun, and the form closes when it ends.
     */
    fun cancel() = form.update { open -> open?.takeUnless { it.takesPresses } }

    /**
     * The reminder [id] is deleted. A form open on it closes and writes
     * nothing, as with Cancel. Any other form stays as it is, and so does
     * one that is saving: its write ends it.
     */
    private fun closeIfDeleted(id: String) {
        val open = form.value ?: return
        if (open.reminderId == id && !open.saving) form.compareAndSet(open, null)
    }

    /**
     * The sheet of the form was swiped away, or closed with Back or by a
     * tap above it. A form that [ReminderForm.asksBeforeClosing] stays,
     * without its sheet, and "Discard your changes?" asks. Any other form
     * closes. Back from such a form beside the list asks the same way.
     *
     * While Save writes, the form closes at once: that save goes on, and
     * its snackbar says when the reminder shows. So a form opened next
     * opens a sheet of its own. If the save is refused, by the database or
     * because 500 reminders are kept, the form opens again with what was
     * typed and says so, unless another form opened meanwhile. A save that
     * is refused while the sheet still slides down finds the form here
     * with its words, so it asks.
     */
    fun dismissSheet() = form.update { open -> open?.takeIf { !it.saving && it.asksBeforeClosing }?.copy(asksDiscard = true) }

    /** **Discard** in "Discard your changes?": the form closes and nothing is written. The one tapped in the list opens. */
    fun discard() {
        val asked = form.value?.takeIf { it.asksDiscard } ?: return
        if (asked.opensInstead != null) open(asked.opensInstead) else form.value = null
    }

    /** **Keep editing** in "Discard your changes?", or Back from it: the form stays with all that was typed. */
    fun keepEditing() = form.update { it?.copy(asksDiscard = false, opensInstead = null) }

    /**
     * Delete in "Edit reminder": the form closes, the reminder is marked as
     * deleted, and the snackbar offers Undo. While Save writes it does
     * nothing: the save has begun, and a delete then would race it, so its
     * Undo could be lost. A delete that the database refuses changes
     * nothing, and the snackbar says so ([FormSnackbar.CouldNotChange]).
     */
    fun delete() {
        val open = form.value?.takeIf { it.takesPresses } ?: return
        val id = open.reminderId ?: return
        form.value = null
        viewModelScope.launch(work) {
            changing { repository.delete(listOf(id)) }?.firstOrNull()?.let { snackbar.value = FormSnackbar.Deleted(it.id) }
        }
    }

    /**
     * Undo in [pressed], the snackbar "Reminder deleted" that showed it:
     * its own reminder comes back, counting from now. It goes, unless a
     * newer snackbar has taken its place meanwhile: that one stays, with
     * its Undo. An Undo that the database refuses changes nothing, and the
     * snackbar says so.
     */
    fun undo(pressed: FormSnackbar) {
        if (pressed !is FormSnackbar.Deleted) return
        snackbar.compareAndSet(pressed, null)
        viewModelScope.launch(work) { changing { repository.bringBack(listOf(pressed.reminderId)) } }
    }

    /** Runs [write]. If the database refuses it, nothing changed, and the snackbar says so. */
    private suspend fun <T> changing(write: suspend () -> T): T? = try {
        write()
    } catch (_: SQLException) {
        snackbar.value = FormSnackbar.CouldNotChange()
        null
    }

    /** [gone], the snackbar that showed, went away without Undo. A newer snackbar that took its place meanwhile stays. */
    fun snackbarDismissed(gone: FormSnackbar) {
        snackbar.compareAndSet(gone, null)
    }

    /** "Reminder set for ...": when the rule shows [reminder] next, as the phone's clock shows it. None if it does not show again. */
    private fun savedSnackbarOf(reminder: Reminder): FormSnackbar? {
        val now = time.reading()
        val alarm = ReminderLists.alarmOf(reminder, repository.entries.value[reminder.id], now) ?: return null
        return FormSnackbar.Saved(now.local(alarm.atMillis).truncatedTo(ChronoUnit.MINUTES))
    }

    /**
     * Changes the open form by [edit]. While Save writes, the form takes no
     * change: the write is of what the form showed when Save was tapped,
     * and the form closes when it ends, so a change then would be shown and
     * lost.
     */
    private fun change(edit: (ReminderForm) -> ReminderForm) {
        form.value = form.value?.let { open -> if (open.takesPresses) edit(open) else open }
    }

    private companion object {
        const val MINUTES_PER_HOUR = 60
    }
}
