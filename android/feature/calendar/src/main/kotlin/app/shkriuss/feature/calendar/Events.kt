package app.shkriuss.feature.calendar

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * The `calendarId` of an event in My calendar, the fixed calendar for
 * events in no other. My calendar is no record
 * (docs/apps/calendar/spec.md, "At a glance").
 */
const val MY_CALENDAR: String = ""

/** The eight colours of a calendar's marks, with the number each is stored as (table `calendar`, `colour`). */
enum class CalendarColour(
    /** The number in `calendar.colour`. */
    val code: Int,
) {
    /** Teal, the colour of My calendar. */
    TEAL(0),

    /** Blue. */
    BLUE(1),

    /** Purple. */
    PURPLE(2),

    /** Pink. */
    PINK(3),

    /** Red. */
    RED(4),

    /** Orange. */
    ORANGE(5),

    /** Green. */
    GREEN(6),

    /** Grey. */
    GREY(7),
    ;

    /** How a colour is found, and the one a new calendar starts in. */
    companion object {
        /** The colour stored as [code], or null for a number that is not one. */
        fun ofCode(code: Int): CalendarColour? = entries.firstOrNull { it.code == code }

        /** The first colour after teal that none of [taken] is, or else blue ("The calendar dialog", rule 2). */
        fun forANew(taken: Collection<CalendarColour>): CalendarColour = entries.firstOrNull { it != TEAL && it !in taken } ?: BLUE
    }
}

/** One calendar that the user made, as the screens show it. My calendar is none of them. */
data class OwnCalendar(
    /** The record's ID. */
    val id: String,
    /** The name. */
    val name: String,
    /** The colour of its marks. */
    val colour: CalendarColour,
    /** True if its events show in Month and Upcoming. */
    val shown: Boolean,
    /** When it was created, in milliseconds since 1970 UTC. Of two names that sort the same, the older comes first. */
    val createdAt: Long,
)

/** The three groups that each can be shown or hidden and that are no calendars of the user (table `settings`). */
enum class ShownGroup {
    /** **My calendar**. */
    MINE,

    /** **Georgian public holidays**. */
    HOLIDAYS,

    /** **Orthodox feasts**. */
    FEASTS,
}

/** The clock times of a span that is not all day, both in one time zone (ADR 0055). */
data class Times(
    /** When it starts, in minutes after midnight, 0 to 1439. */
    val startMinute: Int,
    /** When it ends, in minutes after midnight, 0 to 1439. */
    val endMinute: Int,
    /** The name of the time zone of both, such as `Asia/Tbilisi`. The phone may not know it ([zoneOf]). */
    val zone: String,
)

/** From when to when something is: dates alone for all day, or dates with clock times. Never a moment (ADR 0055). */
data class Span(
    /** The day it starts. */
    val startDay: LocalDate,
    /** The day it ends. All day: its last day. */
    val endDay: LocalDate,
    /** The clock times, or null for all day. */
    val times: Times?,
) {
    /** True for all day. */
    val allDay: Boolean
        get() = times == null

    /** How many days after it starts it ends. */
    val days: Long
        get() = endDay.toEpochDay() - startDay.toEpochDay()

    /** The same span, starting on [day]. */
    fun startingOn(day: LocalDate): Span = Span(day, day.plusDays(days), times)
}

/** How an event repeats, with the number each is stored as (table `event`, `repeat`). An event that does not repeat has none: 0. */
enum class RepeatKind(
    /** The number in `event.repeat`. */
    val code: Int,
) {
    /** Every n-th day. */
    DAILY(1),

    /** Each chosen weekday of each n-th week. */
    WEEKLY(2),

    /** Every n-th month, on the day of the month of the start. */
    MONTHLY(3),

    /** Every n-th year, on the month and day of the start. */
    YEARLY(4),
    ;

    /** How a kind is read back. */
    companion object {
        /** The kind stored as [code], or null for any other number, also for 0, once. */
        fun ofCode(code: Int): RepeatKind? = entries.firstOrNull { it.code == code }
    }
}

/** The repeat of an event (docs/apps/calendar/spec.md, "Repeats"). */
data class EventRepeat(
    /** Days, weeks, months or years. */
    val kind: RepeatKind,
    /** Every n-th of them, 1 to 99. */
    val every: Int = 1,
    /** Every week: the chosen days, at least one. Else none. */
    val weekdays: Set<DayOfWeek> = emptySet(),
    /** The last day on which an occurrence can start, or null for none. */
    val lastDay: LocalDate? = null,
)

/** When an event takes place: its first occurrence, and its repeat. A save writes it as one (docs/apps/calendar/spec.md, "The event form", rule 8). */
data class Timing(
    /** The event, or the first occurrence of its repeat. */
    val span: Span,
    /** The repeat, or null for once. */
    val repeat: EventRepeat?,
)

/**
 * What has a start, an end and reminders of its own: an event, or a
 * changed occurrence whose record counts (docs/apps/calendar/spec.md,
 * "Words used on this page").
 */
data class Item(
    /** The record's ID: of the event, or of the changed occurrence. */
    val id: String,
    /** The ID of the event. For an event, [id]. */
    val eventId: String,
    /** The original day of a changed occurrence, or null for an event. */
    val changedDay: LocalDate?,
    /**
     * The `calendarId` of the event as stored, or [MY_CALENDAR]. It may name
     * a calendar that is deleted or not stored. A changed occurrence whose
     * event is deleted or not stored has [MY_CALENDAR].
     */
    val calendarId: String,
    /** The title. */
    val title: String,
    /** The place, perhaps empty. */
    val place: String,
    /** The note, perhaps empty. */
    val note: String,
    /** When it takes place. A changed occurrence has no repeat. */
    val timing: Timing,
    /** The reminders, in minutes before the start, the smallest first: none to three. */
    val reminders: List<Int>,
    /** When the record was created, in milliseconds since 1970 UTC. */
    val createdAt: Long,
)

/** What a new event holds, from the form. */
data class NewEvent(
    /** The calendar chosen, or [MY_CALENDAR]. */
    val calendarId: String,
    /** The title, as stored. */
    val title: String,
    /** The place, as stored. */
    val place: String,
    /** The note, as stored. */
    val note: String,
    /** When it takes place. */
    val timing: Timing,
    /** The reminders, the smallest first. */
    val reminders: List<Int>,
)

/**
 * What a save of the form changes in a stored event or occurrence
 * (docs/apps/calendar/spec.md, "The event form", rule 8). Each part that is
 * null stays as it is stored now. The whole timing is one part, so a save
 * never joins two parts of a timing that the form did not show together.
 */
data class EventEdit(
    /** True if the event was all day when the form opened, or when it last showed the stored timing. */
    val wasAllDay: Boolean,
    /** The new title, as stored. */
    val title: String? = null,
    /** The new place, as stored. */
    val place: String? = null,
    /** The new note, as stored. */
    val note: String? = null,
    /** The new calendar. One occurrence has none of its own. */
    val calendarId: String? = null,
    /** The new timing. */
    val timing: Timing? = null,
    /** The new reminders, the smallest first. */
    val reminders: List<Int>? = null,
) {
    init {
        // An all-day event counts its reminders in another way, so a form that turned All day on or off gives both.
        require(timing == null || timing.span.allDay == wasAllDay || reminders != null) { "All day changed without the reminders" }
    }

    /** True if nothing changed. */
    val isEmpty: Boolean
        get() = title == null && place == null && note == null && calendarId == null && timing == null && reminders == null
}
