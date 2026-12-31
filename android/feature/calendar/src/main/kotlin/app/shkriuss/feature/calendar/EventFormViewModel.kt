package app.shkriuss.feature.calendar

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.ignoreReadFailure
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** Why the last Save did not write: the words above the buttons of the form. */
enum class FormNotice {
    /** "Could not save the event. Try again." */
    COULD_NOT_SAVE,

    /** "This event was changed elsewhere. Check the times and the reminders." */
    CHANGED_ELSEWHERE,

    /** "This repeat has no date to show. Change the dates or the repeat." */
    NO_DATE_LEFT,

    /** "Calendar keeps 20,000 events. Delete some to add more." */
    TOO_MANY_EVENTS,

    /** "Calendar keeps 20,000 single dates. Delete some events to change more." */
    TOO_MANY_DATES,
}

/** What a form of a stored event opened with: the values a Save compares with (docs/apps/calendar/spec.md, "The event form", rule 8). */
data class StoredValues(
    /** The event, or the changed occurrence. Its timing and its reminders are not read: see [timing] and [reminders]. */
    val item: Item,
    /** The timing that the form showed first. For one occurrence, its own, with no repeat. */
    val timing: Timing,
    /** The reminders that the form showed first. */
    val reminders: List<Int>,
)

/** The event form, "New event" or "Edit event" (docs/apps/calendar/spec.md, "The event form"). It keeps what the user typed while the phone is turned. */
data class EventForm(
    /** What it saves to. */
    val target: FormTarget,
    /** The fields, as the user left them. */
    val fields: EventFields,
    /** The fields as the form showed them first. The form closes with a question if they differ. */
    val first: EventFields,
    /** The stored event or occurrence, or null for a new event. */
    val stored: StoredValues? = null,
    /** After a Save with wrong fields: the words under each. */
    val problems: FormProblems = FormProblems(),
    /** Counts the Saves that a wrong field refused. At each one the screen scrolls to the first wrong field. */
    val refusals: Int = 0,
    /** The words above the buttons, or null. They stay until the next Save. */
    val notice: FormNotice? = null,
    /**
     * The question "Delete the dates you changed?" shows with these, the
     * dates that the new repeat leaves out. Null while it does not.
     */
    val leavesOut: List<LeftOutDate>? = null,
    /** True while the question "Discard your changes?" shows. */
    val asksDiscard: Boolean = false,
    /** True while Save writes. Another Save does nothing then, and the form takes no change. */
    val saving: Boolean = false,
    /**
     * Another one each time a form opens, and the same until it closes. What
     * the screen keeps for a turn of the phone, such as an open picker,
     * belongs to this one: a stop by Android ends the form, and the next form
     * must not take it over. So it is random, not a count, which would start
     * again after the stop.
     */
    val opening: UUID = UUID.randomUUID(),
) {
    /** True for the whole of a repeating event: "The first date" shows under **Starts**. */
    val startsWithTheFirstDate: Boolean
        get() = target is FormTarget.Event && stored?.timing?.repeat != null

    /** True for one occurrence: **Calendar** and **Repeat** do not show. */
    val isOneDate: Boolean
        get() = target is FormTarget.Date
}

/** What the form shows. */
data class EventFormScreen(
    /** The form, while it is open. */
    val form: EventForm? = null,
    /** True while the calendars cannot be read: "Could not open your events." The form keeps what was typed. */
    val failed: Boolean = false,
    /** The calendar chosen, or null for My calendar: also for one that is deleted or not stored. */
    val calendar: OwnCalendar? = null,
    /** The calendars for the dialog "Calendar", after My calendar, by name. */
    val calendars: List<OwnCalendar> = emptyList(),
    /** The line "Dates". */
    val dates: FirstDates = FirstDates(),
    /** The line under **Time zone**, "11:00 – 12:00 on this phone", or null if the times are the same on this phone. */
    val onThisPhone: TimesElsewhere? = null,
)

/**
 * The ViewModel of the event form, a bottom sheet at every width: a new
 * event from **Add an event**, and one event or one of its dates from
 * **Edit** on the event sheet. It checks the fields as the spec says,
 * writes through [repository], and shows its snackbars in [snackbars].
 *
 * Save takes one press at a time and closes the form after it. A Save that
 * wrote nothing keeps the form open with what was typed, and says why
 * ([EventForm.notice]). A form whose event is deleted elsewhere, or whose
 * occurrence is cancelled, closes (rule 13).
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class EventFormViewModel(
    private val repository: CalendarRepository,
    private val snackbars: CalendarSnackbars,
    private val now: CalendarNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val locale: () -> Locale = Locale::getDefault,
    /** Called after a Save that wrote and left the event with a reminder: [RemindersViewModel.ask]. */
    private val savedWithAReminder: () -> Unit = {},
) : ViewModel() {
    private val form = MutableStateFlow<EventForm?>(null)

    /** The form that is being read to open. Another press does nothing meanwhile. */
    private var opening: Job? = null

    /** What the form shows. */
    val state: StateFlow<EventFormScreen> = combine(form, repository.calendarList(), now.reading) { open, read, reading ->
        val calendars = read.getOrNull()?.calendars.orEmpty()
        EventFormScreen(
            form = open,
            failed = read.isFailure,
            calendar = calendars.firstOrNull { it.id == open?.fields?.calendarId },
            calendars = calendars.inOrder(locale()),
            dates = open?.fields?.firstDates ?: FirstDates(),
            onThisPhone = open?.fields?.let { onThisPhone(it, reading.zone) },
        )
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, EventFormScreen())

    init {
        // A read that fails closes nothing, and the next one that works counts.
        viewModelScope.launch(work) {
            form.map { it?.target }.distinctUntilChanged().collectLatest { target ->
                val ref = target?.ref ?: return@collectLatest
                repository.canBeSaved(ref).ignoreReadFailure().filter { !it }.collect { closeIfOpenOn(target) }
            }
        }
    }

    /**
     * Opens the form of [target]. While 20,000 events are kept, a new event
     * opens nothing and the snackbar says so. If the event is gone in that
     * moment, nothing opens. If the database cannot be read, nothing opens
     * either and the snackbar says so: the form would start with what is
     * not stored. The clock is read at the press, so a change of the date
     * or the time zone since the last reading counts.
     */
    fun open(target: FormTarget) {
        if (form.value != null || opening?.isActive == true) return
        opening = viewModelScope.launch(work) {
            try {
                form.value = formOf(target, now.check())
            } catch (_: SQLException) {
                snackbars.show(CalendarMessage.CouldNotChange)
            }
        }
    }

    private suspend fun formOf(target: FormTarget, clock: CalendarClock): EventForm? = when (target) {
        is FormTarget.New -> if (repository.canAddAnEvent()) {
            EventFields.ofANewEvent(target.day, clock).let { EventForm(target, fields = it, first = it) }
        } else {
            snackbars.show(CalendarMessage.TooManyEvents)
            null
        }
        is FormTarget.Event -> repository.findEvent(target.id)?.let { formOf(target, it, it.timing, clock) }
        is FormTarget.Date -> repository.findOpened(EventRef(target.eventId, target.originalDay))?.let { opened ->
            val timing = opened.item.timing
            formOf(target, opened.item, if (timing.repeat == null) timing else Timing(timing.span.startingOn(opened.originalDay), repeat = null), clock)
        }
    }

    private fun formOf(target: FormTarget, item: Item, timing: Timing, clock: CalendarClock): EventForm {
        val fields = EventFields.of(item, timing, item.reminders, phoneZone = clock.zone.id)
        return EventForm(target, fields, first = fields, stored = StoredValues(item, timing, item.reminders))
    }

    /** The user typed in **Title**. It has one line. */
    fun onTitleChange(text: String) = change { it.copy(title = TextRules.TITLE.typed(text)) }

    /** The user typed in **Place**. It has one line. */
    fun onPlaceChange(text: String) = change { it.copy(place = TextRules.PLACE.typed(text)) }

    /** The user typed in **Note**. */
    fun onNoteChange(text: String) = change { it.copy(note = TextRules.NOTE.typed(text)) }

    /** The user chose [calendarId] in the dialog "Calendar": [MY_CALENDAR] or a calendar of their own. */
    fun onCalendarChange(calendarId: String) = change { it.copy(calendarId = calendarId) }

    /** The tick **All day**. */
    fun onAllDayChange(allDay: Boolean) = change { it.withAllDay(allDay) }

    /** The user picked the date of **Starts**. */
    fun onStartDayChange(day: LocalDate) = change { it.withStartDay(day) }

    /** The user picked the time of **Starts**. */
    fun onStartTimeChange(time: LocalTime) = change { it.withStartTime(time) }

    /** The user picked the date of **Ends**. */
    fun onEndDayChange(day: LocalDate) = change { it.withEndDay(day) }

    /** The user picked the time of **Ends**. */
    fun onEndTimeChange(time: LocalTime) = change { it.copy(endTime = time) }

    /** The user chose the time zone named [zone] in its dialog. The times stay as they were typed. */
    fun onZoneChange(zone: String) = change { if (CalendarRules.isZoneName(zone)) it.copy(zone = zone) else it }

    /** The user chose in **Repeat**: null for "Does not repeat". */
    fun onRepeatChange(kind: RepeatKind?) = change { it.withRepeat(kind) }

    /** The user typed in **Every**. */
    fun onEveryChange(text: String) = change { it.copy(every = text) }

    /** The chip of [day] was turned on or off. */
    fun onWeekdayChange(day: DayOfWeek, chosen: Boolean) = change { it.withWeekday(day, chosen) }

    /** **Add a last date**. */
    fun addLastDay() = change { it.withALastDay() }

    /** The user picked the last date. */
    fun onLastDayChange(day: LocalDate) = change { it.copy(lastDay = ShownDays.held(day)) }

    /** **Remove** beside the last date. */
    fun removeLastDay() = change { it.copy(lastDay = null) }

    /** [minutes] chosen in the dialog of **Add a reminder**. */
    fun addReminder(minutes: Int) = change { it.withReminder(minutes) }

    /** **Remove** beside the reminder [minutes]. */
    fun removeReminder(minutes: Int) = change { it.withoutReminder(minutes) }

    /**
     * **Save**. A wrong field shows its words and nothing is written. With
     * no change the form closes and writes nothing. Otherwise it writes
     * only what changed and closes, or it asks first about the dates that a
     * new repeat leaves out ([EventForm.leavesOut]).
     */
    fun save() {
        val open = form.value ?: return
        if (!open.takesChanges) return
        val problems = open.fields.problems
        if (problems.any) {
            form.value = open.copy(problems = problems, refusals = open.refusals + 1, notice = null)
            return
        }
        write(open.copy(problems = problems, notice = null), agreed = null)
    }

    /** **Delete and save** in the question about the dates that the new repeat leaves out. */
    fun deleteAndSave() {
        val open = form.value ?: return
        val agreed = open.leavesOut ?: return
        write(open.copy(leavesOut = null), agreed)
    }

    /** **Cancel** in that question: the form shows again, and nothing was written. */
    fun keepTheDates() {
        form.value = form.value?.copy(leavesOut = null)
    }

    private fun write(open: EventForm, agreed: List<LeftOutDate>?) {
        // Valid fields have a timing.
        val timing = open.fields.timing ?: return
        val writing = open.copy(saving = true)
        form.value = writing
        viewModelScope.launch(work) {
            val next = try {
                val saved = when (val target = open.target) {
                    is FormTarget.New -> repository.addEvent(newEventOf(open.fields, timing))
                    is FormTarget.Event -> repository.changeEvent(target.id, editOf(open, timing), agreed)
                    is FormTarget.Date -> repository.changeDate(target.eventId, target.originalDay, editOf(open, timing))
                }
                if ((saved is Saved.Added || saved == Saved.Stored) && open.fields.reminders.isNotEmpty()) savedWithAReminder()
                after(saved, open)
            } catch (_: SQLException) {
                // Nothing changed. The form stays with what was typed, and says so.
                open.copy(notice = FormNotice.COULD_NOT_SAVE)
            }
            form.compareAndSet(writing, next)
        }
    }

    /** What the form [open] shows after its Save did [saved], or null: it closes. */
    private fun after(saved: Saved, open: EventForm): EventForm? = when (saved) {
        is Saved.Added -> {
            snackbars.show(CalendarMessage.EventAdded(saved.hiddenIn))
            null
        }
        // Written, or nothing to write, or nothing left to write to.
        Saved.Stored, Saved.NoChange, Saved.Gone -> null
        Saved.TooMany -> open.copy(notice = if (open.target is FormTarget.New) FormNotice.TOO_MANY_EVENTS else FormNotice.TOO_MANY_DATES)
        Saved.NoDateLeft -> open.copy(notice = FormNotice.NO_DATE_LEFT)
        is Saved.AsksFirst -> open.copy(leavesOut = saved.dates)
        is Saved.ChangedElsewhere -> open.stored?.let { stored ->
            val now = EventFields.of(stored.item, saved.timing, saved.reminders, phoneZone = open.fields.zone)
            open.copy(
                fields = open.fields.withTimingOf(now),
                first = open.first.withTimingOf(now),
                stored = stored.copy(timing = saved.timing, reminders = saved.reminders),
                notice = FormNotice.CHANGED_ELSEWHERE,
            )
        }
    }

    /** **Cancel**, Back, a swipe down or a tap outside. With a change the form asks "Discard your changes?" first. While Save writes it does nothing: the form closes when the write ends. */
    fun cancel() {
        val open = form.value ?: return
        if (open.saving) return
        form.value = if (open.fields.showsTheSameAs(open.first)) null else open.copy(asksDiscard = true)
    }

    /** **Discard** in the question. The form closes and nothing is written. */
    fun discard() {
        if (form.value?.asksDiscard == true) form.value = null
    }

    /** **Keep editing** in the question. */
    fun keepEditing() {
        form.value = form.value?.copy(asksDiscard = false)
    }

    /** A tap on a notification opens another event: the form closes with no question, as in every app (rule 12). A Save that writes goes on. */
    fun close() {
        opening?.cancel()
        form.value = null
    }

    /** [target] is gone. A form open on it closes and writes nothing. One that is saving ends by its write. */
    private fun closeIfOpenOn(target: FormTarget) {
        val open = form.value ?: return
        if (open.target == target && !open.saving) form.compareAndSet(open, null)
    }

    /** Changes the fields of the open form. While Save writes, or a question shows, it takes no change. */
    private fun change(edit: (EventFields) -> EventFields) {
        val open = form.value ?: return
        if (!open.takesChanges) return
        val fields = edit(open.fields)
        form.value = open.copy(fields = fields, problems = open.problems.following(fields.problems))
    }

    private companion object {
        val EventForm.takesChanges: Boolean
            get() = !saving && leavesOut == null && !asksDiscard

        /** Where the record of this form is found again, or null for a new event. */
        val FormTarget.ref: EventRef?
            get() = when (this) {
                is FormTarget.New -> null
                is FormTarget.Event -> EventRef(id, originalDay = null)
                is FormTarget.Date -> EventRef(eventId, originalDay)
            }

        fun newEventOf(fields: EventFields, timing: Timing): NewEvent = NewEvent(
            calendarId = fields.calendarId,
            title = TextRules.TITLE.saved(fields.title),
            place = TextRules.PLACE.saved(fields.place),
            note = TextRules.NOTE.saved(fields.note),
            timing = timing,
            reminders = fields.reminders,
        )

        /** What a Save of [open] changes, against what it opened with (rule 8). An event that became all day, or no longer is, is written with its reminders. */
        fun editOf(open: EventForm, timing: Timing): EventEdit {
            val stored = checkNotNull(open.stored) { "A form of a stored event" }
            val now = newEventOf(open.fields, timing)
            val wasAllDay = stored.timing.span.allDay
            return EventEdit(
                wasAllDay = wasAllDay,
                title = now.title.takeIf { it != stored.item.title },
                place = now.place.takeIf { it != stored.item.place },
                note = now.note.takeIf { it != stored.item.note },
                calendarId = now.calendarId.takeIf { !open.isOneDate && it != stored.item.calendarId },
                timing = timing.takeIf { it != stored.timing },
                reminders = now.reminders.takeIf { it != stored.reminders || timing.span.allDay != wasAllDay },
            )
        }

        /** The times of [fields] on a phone in [phone], or null if they are the same there, or it is all day. */
        fun onThisPhone(fields: EventFields, phone: ZoneId): TimesElsewhere? {
            if (fields.allDay || fields.problems.end == EndProblem.BEFORE_START) return null
            return zoneOf(fields.zone)?.let { fields.span.momentsOn(phone).timesIn(phone, than = it) }
        }
    }
}
