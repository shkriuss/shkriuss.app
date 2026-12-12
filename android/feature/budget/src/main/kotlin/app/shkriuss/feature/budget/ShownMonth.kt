package app.shkriuss.feature.budget

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/** What the month bar shows (docs/apps/budget/spec.md, "The month bar"). */
data class MonthBar(
    /** The shown month ([Months]): its name and year are the top bar's title. */
    val month: Int,
    /** True while the shown month is this month. Otherwise the text button **This month** shows. */
    val isThisMonth: Boolean,
) {
    /** False in January 1970: **Previous month** is off. */
    val hasPrevious: Boolean
        get() = month > Months.RANGE.first

    /** False in December 2100: **Next month** is off. */
    val hasNext: Boolean
        get() = month < Months.RANGE.last
}

/**
 * The shown month, which Month and Entries share, so a move on one moves
 * the other (docs/apps/budget/spec.md, "The month bar"). It lives as long
 * as the app, so Budget starts on this month.
 *
 * While the shown month is this month, it follows the clock: on the 1st
 * it shows the new month. A month that was chosen stays. A move that
 * lands on this month, and a change of the clock that makes the chosen
 * month this month, make it follow again ("The clock or the time zone
 * changes").
 */
class ShownMonth(private val now: BudgetNow) {
    /** The month chosen, or null while the shown month follows this month. */
    private val chosen = MutableStateFlow<Int?>(null)

    /** What the month bar shows, as the clock and the moves change it. */
    val bar: Flow<MonthBar> = combine(chosen, now.reading) { month, reading ->
        val thisMonth = reading.thisMonth
        // A chosen month that became this month follows from now on.
        if (month == thisMonth) chosen.compareAndSet(month, null)
        barOf(month, thisMonth)
    }.distinctUntilChanged()

    /**
     * What the month bar shows now, without waiting for [bar]. A screen
     * starts with it, so its title is the month from the first frame,
     * before the database answers, and TalkBack announces only a move.
     */
    val current: MonthBar
        get() = barOf(chosen.value, now.reading.value.thisMonth)

    private fun barOf(month: Int?, thisMonth: Int) = MonthBar(month ?: thisMonth, isThisMonth = month == null || month == thisMonth)

    /** **Previous month**: one month back, but not before January 1970. */
    fun previous() = move(-1)

    /** **Next month**: one month on, but not past December 2100. */
    fun next() = move(1)

    /** **This month**: the shown month follows this month again. */
    fun thisMonth() {
        chosen.value = null
    }

    /** Moves the shown month by [months], one press at a time, so each press moves one month. */
    private fun move(months: Int) {
        val thisMonth = now.reading.value.thisMonth
        chosen.update { month ->
            val target = (month ?: thisMonth) + months
            when {
                target !in Months.RANGE -> month
                target == thisMonth -> null
                else -> target
            }
        }
    }
}
