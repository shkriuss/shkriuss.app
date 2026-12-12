package app.shkriuss.feature.budget

import app.shkriuss.core.data.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The days Budget keeps: from 1 January 1970, day 0, to 31 December 2100,
 * the dates the form can choose (table `entry`, `day`).
 */
object Days {
    /** The first day: 1 January 1970. */
    val FIRST: LocalDate = LocalDate.of(1970, 1, 1)

    /** The last day: 31 December 2100. */
    val LAST: LocalDate = LocalDate.of(2100, 12, 31)

    /** The days as stored, in days since 1970-01-01: 0 to 47,846. */
    val RANGE: IntRange = 0..Math.toIntExact(LAST.toEpochDay())

    /** [day] as stored. Throws [IllegalArgumentException] for a day that Budget does not keep. */
    fun of(day: LocalDate): Int {
        require(day in FIRST..LAST) { "Budget keeps the days from 1970 to 2100" }
        return Math.toIntExact(day.toEpochDay())
    }

    /** The stored day [epochDay] as a date. */
    fun dateOf(epochDay: Int): LocalDate = LocalDate.ofEpochDay(epochDay.toLong())
}

/**
 * The months the month bar shows: from January 1970, month 0, to December
 * 2100, month 1,571 (table `month_limit`, `fromMonth`). December 2026 is
 * month 683.
 */
object Months {
    /** The months as stored, in months since January 1970. */
    val RANGE: IntRange = 0..1_571

    private const val FIRST_YEAR = 1970
    private const val MONTHS_IN_A_YEAR = 12

    /** The month of [yearMonth], which must be from January 1970 to December 2100. */
    fun of(yearMonth: YearMonth): Int {
        val month = (yearMonth.year - FIRST_YEAR) * MONTHS_IN_A_YEAR + yearMonth.monthValue - 1
        require(month in RANGE) { "The months are from January 1970 to December 2100" }
        return month
    }

    /** The month of the day [day]. */
    fun of(day: LocalDate): Int = of(YearMonth.from(day))

    /** The month [month] as a year and month. */
    fun yearMonthOf(month: Int): YearMonth = YearMonth.of(FIRST_YEAR + month / MONTHS_IN_A_YEAR, month % MONTHS_IN_A_YEAR + 1)

    /** The first and the last day of [month], as stored. */
    fun daysOf(month: Int): IntRange {
        val yearMonth = yearMonthOf(month)
        return Days.of(yearMonth.atDay(1))..Days.of(yearMonth.atEndOfMonth())
    }
}

/**
 * What the phone's clock showed at one moment: the moment, and the time
 * zone of that moment. Every rule of Budget that needs today reads one,
 * so that it never mixes two readings of the clock.
 */
data class BudgetClock(
    /** The moment, in milliseconds since 1970 UTC. */
    val millis: Long,
    /** The phone's time zone at that moment. */
    val zone: ZoneId,
) {
    /** The phone's date now. It can be outside the days Budget keeps, when the clock is set before 1970 or after 2100. */
    val date: LocalDate
        get() = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    /**
     * Today as Budget dates a new entry: the phone's date, or the nearer
     * end of the days Budget keeps, 1 January 1970 or 31 December 2100,
     * when the clock is set outside them (docs/apps/budget/spec.md, "The
     * clock or the time zone changes").
     */
    val today: LocalDate
        get() = date.coerceIn(Days.FIRST, Days.LAST)

    /** This month: the month of [today]. */
    val thisMonth: Int
        get() = Months.of(today)

    /**
     * The date of a new entry from Month, Entries or a category: today
     * while [month] is this month, else the 1st of [month]
     * (docs/apps/budget/spec.md, "Month", point 6).
     */
    fun newEntryDay(month: Int): LocalDate = if (month == thisMonth) today else Months.yearMonthOf(month).atDay(1)
}

/**
 * The phone's clock for the screens of Budget: one source that every
 * ViewModel observes, so that no two screens disagree about today and
 * this month, and so that a shown month that is this month follows the
 * clock across midnight on the 1st (docs/apps/budget/spec.md, "The clock
 * or the time zone changes").
 *
 * While a ViewModel observes [reading], it reads the clock at each whole
 * minute, and when Budget comes to the front ([check]). Android tells no
 * screen that the clock or the time zone was changed, so a change shows
 * within one minute. With no observer it waits for nothing. [scope] lives
 * as long as the app. [zone] and [wait] are the time zone and the pause,
 * which tests pass.
 */
class BudgetNow(
    private val clock: Clock,
    scope: CoroutineScope,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
) {
    private val current = MutableStateFlow(read())

    /** What the clock showed when it was read last. */
    val reading: StateFlow<BudgetClock> = current.asStateFlow()

    init {
        scope.launch {
            current.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { observed ->
                while (observed) {
                    check()
                    wait(millisToNextMinute())
                }
            }
        }
    }

    /** Reads the clock now. The screens call it each time Budget comes to the front, and the rules call it before an action. */
    fun check(): BudgetClock = read().also { current.value = it }

    private fun read(): BudgetClock = BudgetClock(clock.nowMillis(), zone())

    /** How long until the next whole minute, at least one second. */
    private fun millisToNextMinute(): Long =
        (MILLIS_PER_MINUTE - Math.floorMod(clock.nowMillis(), MILLIS_PER_MINUTE)).coerceAtLeast(MIN_WAIT_MILLIS)

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000L
        const val MIN_WAIT_MILLIS = 1_000L
    }
}
