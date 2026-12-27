package app.shkriuss.feature.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Which of the three groups that are no calendars of the user are shown (table `settings`). With no settings record, all are. */
data class ShownGroups(
    /** True if My calendar is shown. */
    val mine: Boolean = true,
    /** True if the Georgian public holidays are shown. */
    val holidays: Boolean = true,
    /** True if the Orthodox feasts are shown. */
    val feasts: Boolean = true,
)

/** The calendars of the user that are not deleted, in no order, and the groups that are shown. */
data class CalendarList(
    /** The calendars, shown and hidden. */
    val calendars: List<OwnCalendar>,
    /** My calendar, the public holidays and the feasts. */
    val groups: ShownGroups,
) {
    /**
     * The calendar that [item] shows in, or null for My calendar: also for
     * one whose calendar is deleted or not stored (docs/apps/calendar/spec.md,
     * "Table `event`", point 2).
     */
    fun calendarOf(item: Item): OwnCalendar? = calendars.firstOrNull { it.id == item.calendarId }

    /** True if the events of [calendar], or of My calendar for null, show in Month and Upcoming. */
    fun isShown(calendar: OwnCalendar?): Boolean = calendar?.shown ?: groups.mine
}

/** What the database holds for a run of days, read at one moment: what [Occurrences] works from. */
data class CalendarRecords(
    /** The calendars and the groups. */
    val list: CalendarList,
    /** The events that can touch those days, once and repeating. */
    val events: List<Item>,
    /** The changed occurrences that count and can touch those days. */
    val changed: List<Item>,
    /** By the ID of its event, the original days that have a record of their own: the event itself does not show on them. */
    val daysOfTheirOwn: Map<String, Set<LocalDate>>,
)

/** One time an item takes place, as this phone shows it. */
data class Occurrence(
    /** The event, or the changed occurrence. */
    val item: Item,
    /** The day on which the event's repeat starts it. For an event that does not repeat, its start day. */
    val originalDay: LocalDate,
    /** From when to when, in the item's own time zone. */
    val span: Span,
    /** From when to when, as points in time. */
    val moments: Moments,
    /** The first day it touches, in the phone's time zone. */
    val firstDay: LocalDate,
    /** The last day it touches, in the phone's time zone. One that ends at 00:00 does not touch the day that begins then. */
    val lastDay: LocalDate,
    /** The calendar it shows in, or null for My calendar. */
    val calendar: OwnCalendar?,
)

/**
 * Which occurrences there are, and on which days this phone shows them
 * (docs/apps/calendar/spec.md, "A day", "One occurrence alone" and
 * "Time"). Every part of Calendar that asks what takes place asks here.
 */
object Occurrences {
    /**
     * How many days further on each side a search has to look: the date of
     * an event in its own time zone and the phone's date can differ by one,
     * and time zones reach from 12 hours behind to 14 hours ahead, so by
     * two at most (ADR 0055, "Consequences").
     */
    const val DAYS_BETWEEN_ZONES: Long = 2

    /**
     * All-day ones first, then the others, by the moment they start, then
     * by the moment they end, `createdAt` and `id` ("A day", point 2).
     */
    val ORDER: Comparator<Occurrence> = compareBy(
        { !it.span.allDay },
        { it.moments.start },
        { it.moments.end },
        { it.item.createdAt },
        { it.item.id },
    )

    /**
     * The occurrences in [records] that touch a day from [first] to [last]
     * in the time zone [phone] and whose calendar is shown, in [ORDER]:
     *
     * - an event that does not repeat;
     * - each original day of a repeating event that has no record of its
     *   own;
     * - each changed occurrence, also of an event that is not there.
     */
    fun between(records: CalendarRecords, first: LocalDate, last: LocalDate, phone: ZoneId): List<Occurrence> {
        val found = ArrayList<Occurrence>()
        fun add(item: Item, originalDay: LocalDate, calendar: OwnCalendar?) {
            val occurrence = of(item, originalDay, calendar, phone)
            if (occurrence.firstDay <= last && occurrence.lastDay >= first) found += occurrence
        }
        for (item in records.events + records.changed) {
            val calendar = records.list.calendarOf(item)
            if (!records.list.isShown(calendar)) continue
            if (item.timing.repeat == null) {
                add(item, item.changedDay ?: item.timing.span.startDay, calendar)
            } else {
                val ownDays = records.daysOfTheirOwn[item.id].orEmpty()
                Repeats.originalDays(item.timing, from = first.minusDays(item.timing.span.days + DAYS_BETWEEN_ZONES))
                    .takeWhile { it <= last.plusDays(DAYS_BETWEEN_ZONES) }
                    .filter { it !in ownDays }
                    .forEach { add(item, it, calendar) }
            }
        }
        return found.sortedWith(ORDER)
    }

    /**
     * The occurrence of [item] with the original day [originalDay], as a
     * phone in the time zone [phone] shows it. A repeating event takes
     * place on [originalDay], anything else when it says.
     */
    fun of(item: Item, originalDay: LocalDate, calendar: OwnCalendar?, phone: ZoneId): Occurrence {
        val span = if (item.timing.repeat == null) item.timing.span else item.timing.span.startingOn(originalDay)
        val moments = span.momentsOn(phone)
        // An all-day one is on its dates everywhere, whatever the clock does at midnight.
        val firstDay = if (span.allDay) span.startDay else moments.start.dayIn(phone)
        val lastDay = when {
            span.allDay -> span.endDay
            moments.end > moments.start -> moments.end.minusNanos(1).dayIn(phone)
            else -> firstDay
        }
        return Occurrence(item, originalDay, span, moments, firstDay, lastDay, calendar)
    }

    private fun Instant.dayIn(zone: ZoneId): LocalDate = atZone(zone).toLocalDate()
}
