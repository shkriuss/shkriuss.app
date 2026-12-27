package app.shkriuss.feature.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** When something of an item shows: one of its reminders, or its snooze once that ends, and which of its dates it is about. */
internal data class ReminderMoment(
    /** The moment, in milliseconds since 1970 UTC. */
    val atMillis: Long,
    /** The original day of the occurrence it is about. */
    val day: LocalDate,
)

/**
 * The timing key of this item: its timing and its reminders as one text of
 * numbers and the name of its time zone, with `-` for what it has not
 * (docs/apps/calendar/spec.md, "When it reminds", point 4). What this phone
 * remembers of the item counts only while it was written for the key that
 * the item has now ([ReminderMemory]). It holds none of the user's words.
 */
internal val Item.timingKey: String
    get() {
        val (span, repeat) = timing
        return listOf(
            StoredDays.of(span.startDay),
            StoredDays.of(span.endDay),
            span.times?.startMinute,
            span.times?.endMinute,
            span.times?.zone,
            repeat?.kind?.code,
            repeat?.every,
            repeat?.weekdays?.sumOf(CalendarRules::bitOf),
            repeat?.lastDay?.let(StoredDays::of),
            reminders.joinToString(","),
        ).joinToString(" ") { it?.toString() ?: "-" }
    }

/**
 * An item with at least one reminder, and when it reminds
 * (docs/apps/calendar/spec.md, "When it reminds"). [daysOfTheirOwn] are the
 * original days of a repeating event that have a record of their own,
 * changed or cancelled: the event does not remind of them.
 *
 * It is plain code on the two of them. Every moment is worked out each
 * time, in the time zone the phone is in then (ADR 0055).
 */
internal class RemindingItem(val item: Item, daysOfTheirOwn: Set<LocalDate> = emptySet()) {
    /** An event that does not repeat reminds whatever records there are of its dates. */
    private val daysOfTheirOwn = if (item.timing.repeat == null) emptySet() else daysOfTheirOwn

    /** The item's `id`, which is also that of its alarm and of its notification. */
    val id: String
        get() = item.id

    val timingKey: String by lazy(LazyThreadSafetyMode.NONE) { item.timingKey }

    /** True while the occurrence with the original day [day] is one of this item's: not changed or cancelled alone, and not left out by the repeat. */
    fun takesPlaceOn(day: LocalDate): Boolean = when {
        item.timing.repeat != null -> day !in daysOfTheirOwn && Repeats.isOriginalDay(item.timing, day)
        else -> day == originalDayOf(item.timing.span.startDay)
    }

    /**
     * What shows next, by Reminders' rule (docs/apps/reminders/spec.md, "The
     * rule"), or null for nothing. [mark] is the latest moment that is dealt
     * with, never later than [now]. [snooze] is the end of a snooze and the
     * date it is about.
     *
     * 1. Reminders that are due and not dealt with: the latest of them. The
     *    older ones are skipped.
     * 2. Otherwise the end of the snooze, also one that has passed, or the
     *    first reminder to come, whichever is earlier.
     */
    fun next(mark: Long, snooze: ReminderMoment?, now: CalendarClock): ReminderMoment? =
        latest(after = mark, upTo = now.millis, now.zone)
            ?: listOfNotNull(snooze, first(after = mark, now.zone))
                // Two of one moment: the occurrence that starts first (spec, "When it reminds", point 5).
                .minWithOrNull(compareBy({ it.atMillis }, { startOf(it.day, now.zone) }))

    /** The latest reminder later than [after] and not later than [upTo], or null. */
    fun latest(after: Long, upTo: Long, phone: ZoneId): ReminderMoment? =
        // The fewest minutes before come first, so of two of one moment the occurrence that starts first is kept.
        item.reminders.mapNotNull { latestOf(it, after, upTo, phone) }.maxByOrNull { it.atMillis }

    /** The first reminder later than [after], or null. */
    fun first(after: Long, phone: ZoneId): ReminderMoment? = first(after, phone) { it !in daysOfTheirOwn }

    /** As [first], but also of a date that has a record of its own now: an **Undo** can bring that date back. */
    fun firstOfAnyDate(after: Long, phone: ZoneId): ReminderMoment? = first(after, phone) { true }

    private inline fun first(after: Long, phone: ZoneId, crossinline counts: (LocalDate) -> Boolean): ReminderMoment? =
        item.reminders.mapNotNull { minutes ->
            Repeats.originalDays(item.timing, from = dayAround(after, minutes).minusDays(DAYS_AROUND))
                .filter { counts(it) }
                .map { momentOf(it, minutes, phone) }
                .firstOrNull { it.atMillis > after }
        }.minByOrNull { it.atMillis }

    /**
     * The latest of the reminders [minutes] before. It looks back from
     * [upTo] in steps that grow, so a phone that was off for a week looks at
     * a few dates, and one that was off for years still finds the right one.
     */
    private fun latestOf(minutes: Int, after: Long, upTo: Long, phone: ZoneId): ReminderMoment? {
        val soonest = maxOf(dayAround(after, minutes).minusDays(DAYS_AROUND), item.timing.span.startDay)
        val last = minOf(dayAround(upTo, minutes).plusDays(DAYS_AROUND), StoredDays.LAST)
        var back = FIRST_LOOK_BACK
        while (soonest <= last) {
            val from = maxOf(soonest, last.minusDays(back))
            Repeats.originalDays(item.timing, from)
                .takeWhile { it <= last }
                .filter { it !in daysOfTheirOwn }
                .map { momentOf(it, minutes, phone) }
                .filter { it.atMillis in (after + 1)..upTo }
                // Of two dates with one moment, as where a time zone left out a day, the first.
                .maxByOrNull { it.atMillis }
                ?.let { return it }
            if (from == soonest) break
            back *= LOOK_BACK_GROWS
        }
        return null
    }

    /**
     * The reminder [minutes] before the occurrence that starts on
     * [startDay]. For an all-day item the minutes count back from 00:00 on
     * the phone's clock, and else from the moment it starts.
     */
    private fun momentOf(startDay: LocalDate, minutes: Int, phone: ZoneId): ReminderMoment {
        val span = item.timing.span.startingOn(startDay)
        val moment = if (span.allDay) {
            momentOf(startDay.atStartOfDay().minusMinutes(minutes.toLong()), phone)
        } else {
            span.momentsOn(phone).start.minusSeconds(minutes * SECONDS_OF_A_MINUTE)
        }
        return ReminderMoment(moment.toEpochMilli(), originalDayOf(startDay))
    }

    /** When the occurrence with the original day [day] starts. */
    private fun startOf(day: LocalDate, phone: ZoneId): Instant = Occurrences.of(item, day, calendar = null, phone).moments.start

    /** The original day of the occurrence that starts on [startDay]: another one only for a changed occurrence. */
    private fun originalDayOf(startDay: LocalDate): LocalDate = item.changedDay ?: startDay

    companion object {
        /** Earlier than every reminder: the earliest event is on 1 January 1970, and reminds four weeks before at most. */
        const val BEFORE_EVERY_REMINDER: Long = -60L * 86_400_000

        private const val SECONDS_OF_A_MINUTE = 60L
        private const val MILLIS_OF_A_MINUTE = 60_000L
        private const val MILLIS_OF_A_DAY = 86_400_000L

        /** How far the date of an item can be from the date in UTC at the same moment, in days, and one more for a day that a time zone leaves out. */
        private const val DAYS_AROUND = Occurrences.DAYS_BETWEEN_ZONES + 1

        private const val FIRST_LOOK_BACK = 64L
        private const val LOOK_BACK_GROWS = 8

        /** The date in UTC of what starts [minutes] after [millis]. */
        private fun dayAround(millis: Long, minutes: Int): LocalDate =
            LocalDate.ofEpochDay(Math.floorDiv(millis + minutes * MILLIS_OF_A_MINUTE, MILLIS_OF_A_DAY))
    }
}
