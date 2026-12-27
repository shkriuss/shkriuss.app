package app.shkriuss.feature.calendar

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What the row of an item says about its time on one day (docs/apps/calendar/spec.md, "A day", point 4). */
sealed interface RowTime {
    /** "All day", or with [of] above 1 "All day · Day 2 of 5". */
    data class AllDay(
        /** Which of its days this is, from 1. */
        val day: Int,
        /** How many days it has. */
        val of: Int,
    ) : RowTime

    /** "14:00": it has no length. */
    data class At(val time: LocalTime) : RowTime

    /** "14:00 – 15:00": it starts and ends on this day. One that ends at 00:00 ends on it too. */
    data class FromTo(val start: LocalTime, val end: LocalTime) : RowTime

    /** "From 14:00": it starts on this day and ends later. */
    data class From(val start: LocalTime) : RowTime

    /** "Until 15:00": it started earlier and ends on this day. */
    data class Until(val end: LocalTime) : RowTime

    /** "All day": it is not an all-day event, but it takes the whole of this day. */
    data object Through : RowTime
}

/** The last day of an occurrence of several days, in a row of Upcoming: "until Fri 20 Nov", or "until Sat 21 Nov, 02:00". */
data class LastDay(
    /** The day it ends, in the phone's time zone. */
    val day: LocalDate,
    /** When it ends on it, or null for all day. */
    val time: LocalTime?,
)

/** One item on one day (docs/apps/calendar/spec.md, "A day", point 4). A tap opens the event sheet of [occurrence]. */
data class EventRow(
    /** What the row shows: its title, its place and its calendar. */
    val occurrence: Occurrence,
    /** Its time on this day. */
    val time: RowTime,
    /** In Upcoming, its last day if that is later than this day. Else null. */
    val until: LastDay? = null,
)

/** One day with everything on it. The holidays come first, then the events ("A day", point 2). */
data class DayRows(
    /** The day. */
    val day: LocalDate,
    /** The public holidays, then the feasts, that are shown. */
    val holidays: List<Holiday>,
    /** The items of the day. */
    val events: List<EventRow>,
)

/** Puts the occurrences and the holidays on their days (docs/apps/calendar/spec.md, "A day" and "Upcoming"). */
object Days {
    /**
     * Each day from [first] to [last], in order, also one with nothing on
     * it. A day outside the days Calendar shows has nothing
     * ([ShownDays]).
     */
    fun between(records: CalendarRecords, first: LocalDate, last: LocalDate, phone: ZoneId): List<DayRows> {
        val shownFirst = maxOf(first, ShownDays.FIRST)
        val shownLast = minOf(last, ShownDays.LAST)
        val events = HashMap<LocalDate, MutableList<EventRow>>()
        // In order, so the rows of each day are in order too.
        for (occurrence in Occurrences.between(records, shownFirst, shownLast, phone)) {
            for (day in daysFrom(maxOf(occurrence.firstDay, shownFirst), minOf(occurrence.lastDay, shownLast))) {
                events.getOrPut(day, ::ArrayList) += EventRow(occurrence, timeOn(occurrence, day, phone))
            }
        }
        val holidays = holidaysOf(records.list.groups, shownFirst, shownLast)
        return daysFrom(first, last).map { DayRows(it, holidays[it].orEmpty(), events[it].orEmpty()) }
    }

    /**
     * What comes, from the moment and the day of [clock]: each occurrence
     * that ends after now and starts within the next [UPCOMING_DAYS] days,
     * once, under the day it starts on, or under today if it started
     * already, with the holidays of those days. Only days with a row are
     * there ("Upcoming", points 2 and 3).
     */
    fun upcoming(records: CalendarRecords, clock: CalendarClock): List<DayRows> {
        val today = clock.today
        val last = upcomingLast(today)
        // With a clock before 1970 or after 2100, Upcoming starts with the whole of the nearest day ("The clock or the time zone changes").
        val now = if (today == clock.local.toLocalDate()) clock.now else today.atStartOfDay(clock.zone).toInstant()
        val events = Occurrences.between(records, today, last, clock.zone)
            .filter { it.moments.end > now }
            .map { occurrence -> maxOf(occurrence.firstDay, today) to occurrence }
            .groupBy({ it.first }, { (day, occurrence) -> EventRow(occurrence, timeOn(occurrence, day, clock.zone), lastDayAfter(occurrence, day, clock.zone)) })
        val holidays = holidaysOf(records.list.groups, today, last)
        return (events.keys + holidays.keys).sorted().map { DayRows(it, holidays[it].orEmpty(), events[it].orEmpty()) }
    }

    /** The last day of Upcoming on [today]. */
    fun upcomingLast(today: LocalDate): LocalDate = ShownDays.held(today.plusDays(UPCOMING_DAYS))

    /** What the row of [occurrence] says about its time on [day], one of its days, in the time zone [phone]. */
    fun timeOn(occurrence: Occurrence, day: LocalDate, phone: ZoneId): RowTime {
        if (occurrence.span.allDay) {
            return RowTime.AllDay(
                day = Math.toIntExact(day.toEpochDay() - occurrence.firstDay.toEpochDay()) + 1,
                of = Math.toIntExact(occurrence.lastDay.toEpochDay() - occurrence.firstDay.toEpochDay()) + 1,
            )
        }
        val start = occurrence.moments.start.atZone(phone)
        val end = occurrence.moments.end.atZone(phone)
        return when {
            occurrence.firstDay == occurrence.lastDay ->
                if (occurrence.moments.start == occurrence.moments.end) {
                    RowTime.At(start.toLocalTime())
                } else {
                    RowTime.FromTo(start.toLocalTime(), end.toLocalTime())
                }
            day == occurrence.firstDay -> RowTime.From(start.toLocalTime())
            // One that ends at 00:00 takes the whole of the day before.
            day == occurrence.lastDay && end.toLocalDate() == day -> RowTime.Until(end.toLocalTime())
            else -> RowTime.Through
        }
    }

    private fun lastDayAfter(occurrence: Occurrence, day: LocalDate, phone: ZoneId): LastDay? {
        if (occurrence.lastDay <= day) return null
        if (occurrence.span.allDay) return LastDay(occurrence.lastDay, time = null)
        val end = occurrence.moments.end.atZone(phone)
        return LastDay(end.toLocalDate(), end.toLocalTime())
    }

    private fun holidaysOf(groups: ShownGroups, first: LocalDate, last: LocalDate): Map<LocalDate, List<Holiday>> =
        Holidays.between(first, last, publicHolidays = groups.holidays, feasts = groups.feasts)

    private fun daysFrom(first: LocalDate, last: LocalDate): List<LocalDate> =
        (first.toEpochDay()..last.toEpochDay()).map(LocalDate::ofEpochDay)

    /** Upcoming shows what starts within so many days after today. */
    private const val UPCOMING_DAYS = 365L
}
