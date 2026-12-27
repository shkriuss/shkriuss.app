package app.shkriuss.feature.calendar

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** What a form saves to. */
sealed interface FormTarget {
    /** "New event", on [day], the chosen day or today. */
    data class New(val day: LocalDate) : FormTarget

    /** "Edit event": the event [id], with all its dates. */
    data class Event(val id: String) : FormTarget

    /** "Edit Mon 16 Nov": the occurrence of [eventId] whose original day is [originalDay], alone. */
    data class Date(val eventId: String, val originalDay: LocalDate) : FormTarget
}

/** Why the end is refused at Save: the words under **Ends** (docs/apps/calendar/spec.md, "The event form", rules 2 and 3). */
enum class EndProblem {
    /** "The end is before the start." */
    BEFORE_START,

    /** "An event can end at most 366 days after it starts." */
    TOO_LONG,

    /** "A repeating event can end at most 31 days after it starts." */
    TOO_LONG_FOR_A_REPEAT,
}

/** What is wrong with the fields of a form: after a Save, the words under each (docs/apps/calendar/spec.md, "The event form", "Rules"). */
data class FormProblems(
    /** "Enter a title." or "Use at most 200 characters." */
    val title: TextProblem? = null,
    /** "Use at most 200 characters." */
    val place: TextProblem? = null,
    /** "A note has at most 2,000 characters." */
    val note: TextProblem? = null,
    /** What is wrong with the end. */
    val end: EndProblem? = null,
    /** "Enter a number from 1 to 99." */
    val every: Boolean = false,
    /** "Choose at least one day." */
    val weekdays: Boolean = false,
    /** "The last date is before the start." */
    val lastDay: Boolean = false,
) {
    /** True if Save would write nothing. */
    val any: Boolean
        get() = this != FormProblems()

    /** Only what is wrong now, [now], in the fields whose words show already: the words follow what is typed, and no others come before the next Save. */
    fun following(now: FormProblems): FormProblems = FormProblems(
        title = title?.let { now.title },
        place = place?.let { now.place },
        note = note?.let { now.note },
        end = end?.let { now.end },
        every = every && now.every,
        weekdays = weekdays && now.weekdays,
        lastDay = lastDay && now.lastDay,
    )
}

/**
 * The fields of the event form (docs/apps/calendar/spec.md, "The event
 * form"), as the user left them, and the rules between them. It knows no
 * database and no screen. A field that is wrong is kept as typed.
 */
data class EventFields(
    /** **Title**, as typed. */
    val title: String,
    /** **Place**, as typed. */
    val place: String,
    /** **Note**, as typed. */
    val note: String,
    /** **Calendar**: the `id` of the calendar chosen, or [MY_CALENDAR]. It may be deleted: Save still names it (rule 13). */
    val calendarId: String,
    /** **All day**. */
    val allDay: Boolean,
    /** The date of **Starts**. */
    val startDay: LocalDate,
    /** The time of **Starts**. It is kept while **All day** is on. */
    val startTime: LocalTime,
    /** The date of **Ends**. */
    val endDay: LocalDate,
    /** The time of **Ends**. It is kept while **All day** is on. */
    val endTime: LocalTime,
    /** **Time zone**, by its name. It is kept while **All day** is on. */
    val zone: String,
    /** **Repeat**, or null for "Does not repeat". */
    val repeat: RepeatKind? = null,
    /** **Every**, as typed. */
    val every: String = "1",
    /** The day chips of Every week. Else none. */
    val weekdays: Set<DayOfWeek> = emptySet(),
    /** **Last date**, or null for "No last date". */
    val lastDay: LocalDate? = null,
    /** The reminders with **All day** off, the smallest first. */
    val timedReminders: List<Int>,
    /** The reminders with **All day** on, the smallest first. */
    val allDayReminders: List<Int>,
    /** True if turning **All day** on moved the end from 00:00 to the day before, so that turning it off moves it back. */
    val endMovedBack: Boolean = false,
) {
    /** The reminders that show, those of the kind of event it is now. */
    val reminders: List<Int>
        get() = if (allDay) allDayReminders else timedReminders

    /** The choices of **Add a reminder** that are not taken. None once there are three. */
    val reminderChoices: List<Int>
        get() = if (reminders.size >= CalendarLimits.MOST_REMINDERS) emptyList() else ReminderChoices.of(allDay) - reminders.toSet()

    /** From when to when, as the fields say. The end can be before the start. */
    val span: Span
        get() = Span(startDay, endDay, if (allDay) null else Times(startTime.minuteOfDay, endTime.minuteOfDay, zone))

    /** The number in **Every**, or null if it is not one from 1 to 99. */
    private val everyNumber: Int?
        get() = every.trim().toIntOrNull()?.takeIf { it in CalendarLimits.EVERY }

    /**
     * When it takes place, as Save writes it: with the start on the first
     * chosen day of the week (rule 5). Null while **Every** is no number or
     * no day of the week is chosen.
     */
    val timing: Timing?
        get() {
            val kind = repeat ?: return Timing(span, repeat = null)
            val number = everyNumber ?: return null
            if (kind == RepeatKind.WEEKLY && weekdays.isEmpty()) return null
            return Repeats.startingOnAChosenDay(Timing(span, EventRepeat(kind, number, weekdays, lastDay)))
        }

    /** What is wrong with the fields now. */
    val problems: FormProblems
        get() = FormProblems(
            title = TextRules.TITLE.problemOf(title),
            place = TextRules.PLACE.problemOf(place),
            note = TextRules.NOTE.problemOf(note),
            end = endProblem,
            every = repeat != null && everyNumber == null,
            weekdays = repeat == RepeatKind.WEEKLY && weekdays.isEmpty(),
            // The start that Save writes, on a chosen day of the week.
            lastDay = repeat != null && lastDay != null && lastDay < (timing?.span?.startDay ?: startDay),
        )

    private val endProblem: EndProblem?
        get() = when {
            if (allDay) endDay < startDay else endDay.atTime(endTime) < startDay.atTime(startTime) -> EndProblem.BEFORE_START
            repeat != null && span.days > CalendarLimits.MOST_DAYS_OF_A_REPEAT -> EndProblem.TOO_LONG_FOR_A_REPEAT
            span.days > CalendarLimits.MOST_DAYS -> EndProblem.TOO_LONG
            else -> null
        }

    /** The first days of the repeat, for the line "Dates: Mon 16 Nov, Thu 19 Nov, Mon 30 Nov, …". None without a repeat, or while something in it is wrong. */
    val firstDates: FirstDates
        get() {
            val valid = timing?.takeIf { it.repeat != null && endProblem == null } ?: return FirstDates()
            val days = Repeats.daysToShow(valid).take(DATES_SHOWN + 1).toList()
            return FirstDates(days.take(DATES_SHOWN), hasMore = days.size > DATES_SHOWN)
        }

    /**
     * Turns **All day** on or off. The reminders of the other kind take the
     * place of those that showed, and come back when it is turned back. An
     * end at 00:00 is not on the day that begins then, so an all-day event
     * ends the day before.
     */
    fun withAllDay(on: Boolean): EventFields = when {
        on == allDay -> this
        on -> (endTime == LocalTime.MIDNIGHT && endDay > startDay).let { atMidnight ->
            copy(allDay = true, endDay = if (atMidnight) endDay.minusDays(1) else endDay, endMovedBack = atMidnight)
        }
        else -> copy(allDay = false, endDay = if (endMovedBack) ShownDays.held(endDay.plusDays(1)) else endDay, endMovedBack = false)
    }

    /** A new date in **Starts**. The end moves with it, so the length stays. */
    fun withStartDay(day: LocalDate): EventFields {
        val start = ShownDays.held(day)
        return copy(startDay = start, endDay = ShownDays.held(endDay.plusDays(start.toEpochDay() - startDay.toEpochDay())))
    }

    /** A new time in **Starts**. The end moves with it, so the length stays. */
    fun withStartTime(time: LocalTime): EventFields {
        val end = held(endDay.atTime(endTime).plus(Duration.between(startTime, time)))
        return copy(startTime = time, endDay = end.toLocalDate(), endTime = end.toLocalTime())
    }

    /** A new date in **Ends**. */
    fun withEndDay(day: LocalDate): EventFields = copy(endDay = ShownDays.held(day))

    /** A new choice in **Repeat**. Choosing Every week selects the day of the start. */
    fun withRepeat(kind: RepeatKind?): EventFields =
        if (kind == repeat) this else copy(repeat = kind, weekdays = if (kind == RepeatKind.WEEKLY) setOf(startDay.dayOfWeek) else emptySet())

    /** A tap on the chip of [day]. Only Every week has the chips: a tap that comes after another choice in **Repeat** does nothing. */
    fun withWeekday(day: DayOfWeek, chosen: Boolean): EventFields =
        if (repeat == RepeatKind.WEEKLY) copy(weekdays = if (chosen) weekdays + day else weekdays - day) else this

    /** **Add a last date**: one year after the start. */
    fun withALastDay(): EventFields = copy(lastDay = ShownDays.held(startDay.plusYears(1)))

    /** [minutes] chosen in **Add a reminder**. Nothing if it is no choice, or taken. */
    fun withReminder(minutes: Int): EventFields = if (minutes in reminderChoices) withReminders((reminders + minutes).sorted()) else this

    /** **Remove** beside the reminder [minutes]. */
    fun withoutReminder(minutes: Int): EventFields = withReminders(reminders - minutes)

    private fun withReminders(reminders: List<Int>): EventFields = if (allDay) copy(allDayReminders = reminders) else copy(timedReminders = reminders)

    /** These fields with the timing and the reminders of [other]: they changed elsewhere while the form was open (rule 8). */
    fun withTimingOf(other: EventFields): EventFields = other.copy(title = title, place = place, note = note, calendarId = calendarId)

    /** True if the form shows the same as [other], so that it closes with no question. What is hidden does not count. */
    fun showsTheSameAs(other: EventFields): Boolean = shown() == other.shown()

    private fun shown(): List<Any?> = listOf(title, place, note, calendarId, span, reminders) +
        if (repeat == null) emptyList() else listOf(repeat, every, weekdays, lastDay)

    /** How the fields start. */
    companion object {
        private const val DATES_SHOWN = 3
        private val HOUR = Duration.ofHours(1)
        private val NINE: LocalTime = LocalTime.of(9, 0)

        /** [time], or the nearer end of the days that the form can choose. */
        private fun held(time: LocalDateTime): LocalDateTime = when {
            time.toLocalDate() < ShownDays.FIRST -> ShownDays.FIRST.atStartOfDay()
            time.toLocalDate() > ShownDays.LAST -> ShownDays.LAST.atTime(timeOf(MINUTES_OF_A_DAY.last))
            else -> time
        }

        /**
         * A new event on [day] (docs/apps/calendar/spec.md, "Limits,
         * defaults and units"): on today from the next full hour, on another
         * day at 09:00, one hour long, in the phone's time zone, in My
         * calendar, not repeating.
         */
        fun ofANewEvent(day: LocalDate, clock: CalendarClock): EventFields {
            val isToday = day == clock.local.toLocalDate()
            val start = held(if (isToday) day.atTime(clock.local.hour, 0).plus(HOUR) else day.atTime(NINE))
            val end = held(start.plus(HOUR))
            return EventFields(
                title = "",
                place = "",
                note = "",
                calendarId = MY_CALENDAR,
                allDay = false,
                startDay = start.toLocalDate(),
                startTime = start.toLocalTime(),
                endDay = end.toLocalDate(),
                endTime = end.toLocalTime(),
                zone = clock.zone.id,
                timedReminders = ReminderChoices.ofANewEvent(allDay = false),
                allDayReminders = ReminderChoices.ofANewEvent(allDay = true),
            )
        }

        /**
         * The fields of a stored event or occurrence. An all-day one has no
         * times: if All day is turned off, it starts at 09:00 and ends at
         * 10:00, in the phone's time zone, [phoneZone].
         */
        fun of(item: Item, timing: Timing, reminders: List<Int>, phoneZone: String): EventFields {
            val span = timing.span
            return EventFields(
                title = item.title,
                place = item.place,
                note = item.note,
                calendarId = item.calendarId,
                allDay = span.allDay,
                startDay = span.startDay,
                startTime = span.times?.let { timeOf(it.startMinute) } ?: NINE,
                endDay = span.endDay,
                endTime = span.times?.let { timeOf(it.endMinute) } ?: NINE.plus(HOUR),
                zone = span.times?.zone ?: phoneZone,
                repeat = timing.repeat?.kind,
                every = (timing.repeat?.every ?: 1).toString(),
                weekdays = timing.repeat?.weekdays.orEmpty(),
                lastDay = timing.repeat?.lastDay,
                timedReminders = if (span.allDay) ReminderChoices.ofANewEvent(allDay = false) else reminders,
                allDayReminders = if (span.allDay) reminders else ReminderChoices.ofANewEvent(allDay = true),
            )
        }
    }
}

/** The first original days of a repeat, for the line "Dates" of the form. */
data class FirstDates(
    /** At most three days. */
    val days: List<LocalDate> = emptyList(),
    /** True if there are more: "…". */
    val hasMore: Boolean = false,
)
