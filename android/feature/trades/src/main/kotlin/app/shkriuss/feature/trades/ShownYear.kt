package app.shkriuss.feature.trades

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/** The top bar of Results (docs/apps/trades/spec.md, "Results", point 1). */
data class YearBar(
    /** The shown year, the title. */
    val year: Int,
    /** True while the shown year is this year. Otherwise the text button **This year** shows. */
    val isThisYear: Boolean,
) {
    /** False in 1970: **Previous year** is off. */
    val hasPrevious: Boolean
        get() = year > TradeDays.YEARS.first

    /** False in 2100: **Next year** is off. */
    val hasNext: Boolean
        get() = year < TradeDays.YEARS.last
}

/**
 * The year that Results shows. It lives as long as the app, so Trades
 * starts on this year, and a look at another destination does not move it.
 *
 * While nothing else is chosen, it is this year and follows the clock on 1
 * January. A year that was chosen stays. If the chosen year is or becomes
 * this year, it follows again (docs/apps/trades/spec.md, "The clock or the
 * time zone changes").
 */
class ShownYear(private val now: TradesNow) {
    /** The chosen year, or null for this year. */
    private val chosen = MutableStateFlow<Int?>(null)

    private val thisYear: Int
        get() = now.reading.value.today.year

    /** The bar, as the presses and the clock change it. */
    val bar: Flow<YearBar> = combine(chosen, now.reading) { year, reading ->
        if (year == reading.today.year) chosen.compareAndSet(year, null)
        barOf(year, reading.today.year)
    }.distinctUntilChanged()

    /** The bar now, for the first frame of the screen. */
    val current: YearBar
        get() = barOf(chosen.value, thisYear)

    /** **Previous year**. Each press moves one year, and none before 1970. */
    fun previous() = move { if (it.hasPrevious) it.year - 1 else it.year }

    /** **Next year**. Each press moves one year, and none past 2100. */
    fun next() = move { if (it.hasNext) it.year + 1 else it.year }

    /** **This year**. */
    fun thisYear() {
        chosen.value = null
    }

    private fun move(to: (YearBar) -> Int) {
        val today = thisYear
        chosen.update { year -> to(barOf(year, today)).takeIf { it != today } }
    }

    private fun barOf(year: Int?, today: Int) = YearBar(year ?: today, isThisYear = year == null || year == today)
}
