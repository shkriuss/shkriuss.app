package app.shkriuss.feature.calendar

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoField

/**
 * The original days of an event: the days on which its repeat starts an
 * occurrence (docs/apps/calendar/spec.md, "Repeats"). They are worked out
 * with date arithmetic for the days that are asked for, never day by day
 * from the start, so a repeat that starts in 1970 costs the same as one
 * from today.
 */
object Repeats {
    /**
     * The original days of [timing] on [from] or later, the first one
     * first. The start is always one of them. None is after the last date,
     * and no occurrence ends after 31 December 9999. An event that does not
     * repeat has its start alone.
     */
    fun originalDays(timing: Timing, from: LocalDate): Sequence<LocalDate> {
        val start = timing.span.startDay
        val repeat = timing.repeat ?: return sequenceOf(start).filter { it >= from }
        val first = maxOf(start, from)
        val lastThatEnds = StoredDays.LAST.minusDays(timing.span.days)
        val last = repeat.lastDay?.let { minOf(it, lastThatEnds) } ?: lastThatEnds
        val days = when (repeat.kind) {
            RepeatKind.DAILY -> steps(start.toEpochDay(), first.toEpochDay(), repeat.every).map(LocalDate::ofEpochDay)
            RepeatKind.WEEKLY -> weekly(repeat, start, first)
            RepeatKind.MONTHLY -> steps(monthOf(start), monthOf(first), repeat.every).map { month ->
                dayIn(YearMonth.of(Math.toIntExact(month / MONTHS), Math.toIntExact(month % MONTHS) + 1), start.dayOfMonth)
            }
            RepeatKind.YEARLY -> steps(start.year.toLong(), first.year.toLong(), repeat.every).map { year ->
                dayIn(YearMonth.of(Math.toIntExact(year), start.month), start.dayOfMonth)
            }
        }
        // The first week, month or year can hold days before the first one asked for.
        return days.dropWhile { it < first }.takeWhile { it <= last }
    }

    /** The original days of [timing] that Calendar can show: all but those after 31 December 2100. */
    fun daysToShow(timing: Timing): Sequence<LocalDate> = originalDays(timing, timing.span.startDay).takeWhile { it <= ShownDays.LAST }

    /** True if the repeat of [timing] starts an occurrence on [day]. For an event that does not repeat, only on its start. */
    fun isOriginalDay(timing: Timing, day: LocalDate): Boolean = originalDays(timing, day).firstOrNull() == day

    /**
     * [timing] with its start on the first chosen weekday from its start
     * on, and its end moved with it, as a Save stores it
     * (docs/apps/calendar/spec.md, "The event form", rule 5). Any other
     * repeat, and one with no chosen weekday, stays as it is.
     */
    fun startingOnAChosenDay(timing: Timing): Timing {
        val weekdays = timing.repeat?.weekdays.orEmpty()
        if (weekdays.isEmpty()) return timing
        val start = generateSequence(timing.span.startDay) { it.plusDays(1) }.first { it.dayOfWeek in weekdays }
        return timing.copy(span = timing.span.startingOn(start))
    }

    /** Each chosen weekday of each n-th week. Weeks begin on Monday, whatever the phone says, so that every phone gives the same days. */
    private fun weekly(repeat: EventRepeat, start: LocalDate, first: LocalDate): Sequence<LocalDate> {
        val weekdays = repeat.weekdays.sorted()
        if (weekdays.isEmpty()) return emptySequence()
        return steps(weekOf(start), weekOf(first), repeat.every).flatMap { week ->
            weekdays.map { LocalDate.ofEpochDay(week * WEEK + FIRST_MONDAY + it.ordinal) }
        }
    }

    /** [start], then each [every]-th number after it, from the first that is [from] or later. */
    private fun steps(start: Long, from: Long, every: Int): Sequence<Long> {
        // Rounded up: the first step that is not before [from].
        val passed = -Math.floorDiv(-maxOf(from - start, 0), every.toLong())
        return generateSequence(start + passed * every) { it + every }
    }

    /** The number of the week from Monday to Sunday that holds [day]. */
    private fun weekOf(day: LocalDate): Long = Math.floorDiv(day.toEpochDay() - FIRST_MONDAY, WEEK)

    /** The number of the month that holds [day], counted from year 0. */
    private fun monthOf(day: LocalDate): Long = day.getLong(ChronoField.PROLEPTIC_MONTH)

    /** The day [dayOfMonth] of [month], or its last day if it is shorter. */
    private fun dayIn(month: YearMonth, dayOfMonth: Int): LocalDate = month.atDay(minOf(dayOfMonth, month.lengthOfMonth()))

    private const val WEEK = 7L
    private const val MONTHS = 12L

    /** Monday 29 December 1969, in days since 1970-01-01. */
    private const val FIRST_MONDAY = -3L
}
