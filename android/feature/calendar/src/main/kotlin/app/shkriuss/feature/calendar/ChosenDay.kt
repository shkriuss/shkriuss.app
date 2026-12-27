package app.shkriuss.feature.calendar

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/** The chosen day of Month, and today. The shown month is that of the chosen day (docs/apps/calendar/spec.md, "Month"). */
data class MonthDays(
    /** The day whose events show under or beside the grid. */
    val chosen: LocalDate,
    /** Today. */
    val today: LocalDate,
) {
    /** The shown month. */
    val month: YearMonth
        get() = YearMonth.from(chosen)

    /** False in January 1970: **Previous month** is off. */
    val hasPrevious: Boolean
        get() = month > FIRST_MONTH

    /** False in December 2100: **Next month** is off. */
    val hasNext: Boolean
        get() = month < LAST_MONTH

    private companion object {
        val FIRST_MONTH: YearMonth = YearMonth.from(ShownDays.FIRST)
        val LAST_MONTH: YearMonth = YearMonth.from(ShownDays.LAST)
    }
}

/**
 * The day chosen in Month (docs/apps/calendar/spec.md, "Month", points 1
 * and 4). It lives as long as the app, so Calendar starts on today, and a
 * look at Upcoming or Settings does not move it.
 *
 * While the chosen day is today, it follows the clock: at midnight it
 * moves on ("The clock or the time zone changes"). Another day that was
 * chosen stays. A move that lands on today, and a change of the clock that
 * makes the chosen day today, make it follow again.
 */
class ChosenDay(private val now: CalendarNow) {
    /** The day chosen, or null while it follows today. */
    private val chosen = MutableStateFlow<LocalDate?>(null)

    /** The chosen day and today, as the clock and the taps change them. */
    val days: Flow<MonthDays> = combine(chosen, now.reading) { day, reading ->
        // A chosen day that became today follows from now on.
        if (day == reading.today) chosen.compareAndSet(day, null)
        MonthDays(day ?: reading.today, reading.today)
    }.distinctUntilChanged()

    /** The chosen day and today now, without waiting for [days]: what a screen starts with. */
    val current: MonthDays
        get() = now.reading.value.today.let { today -> MonthDays(chosen.value ?: today, today) }

    /** A tap on [day] in the grid. On a day of another month it also moves there. A day that Calendar does not show cannot be chosen. */
    fun choose(day: LocalDate) {
        if (day != ShownDays.held(day)) return
        val today = now.reading.value.today
        chosen.value = day.takeIf { it != today }
    }

    /** **Previous month**: the month before, but not before January 1970. */
    fun previousMonth() = move(-1)

    /** **Next month**: the month after, but not past December 2100. */
    fun nextMonth() = move(1)

    /** **Today**: today is chosen again, and its month shows. */
    fun today() {
        chosen.value = null
    }

    /** Moves by [months], one press at a time, so each press moves one month. It chooses the 1st, or today in this month. */
    private fun move(months: Long) {
        val today = now.reading.value.today
        chosen.update { day ->
            val shown = MonthDays(day ?: today, today)
            val target = shown.month.plusMonths(months)
            when {
                if (months < 0) !shown.hasPrevious else !shown.hasNext -> day
                target == YearMonth.from(today) -> null
                else -> target.atDay(1)
            }
        }
    }
}
