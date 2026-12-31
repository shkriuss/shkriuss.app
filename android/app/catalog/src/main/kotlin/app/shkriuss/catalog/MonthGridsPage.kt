package app.shkriuss.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkMark
import app.shkriuss.core.design.ShkMonthDay
import app.shkriuss.core.design.ShkMonthGrid
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.shkDateTimeFormatter
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/**
 * The month grid on two fixed months: March 2026, with today, another day
 * chosen, dots, a "+" and lines, and December 2100, whose last week has
 * days that cannot be chosen. Then one to try.
 */
@Composable
fun MonthGridsPage(modifier: Modifier = Modifier) {
    ShkScreen(modifier = modifier, scrollable = true) {
        PageTitle(stringResource(R.string.page_month_grids_title))
        PageIntro(stringResource(R.string.month_grid_intro))

        ComponentHeading(stringResource(R.string.month_grid_title), stringResource(R.string.month_grid_use))
        ComponentStates(
            listOf(
                ComponentState(R.string.state_month_marks) {
                    ShkMonthGrid(weeks = sampleWeeks(SampleMonth, today = SampleToday, chosen = SampleChosen), onChoose = {})
                },
                ComponentState(R.string.state_month_end) {
                    ShkMonthGrid(weeks = sampleWeeks(LastMonth, today = LastDay, chosen = LastDay), onChoose = {})
                },
                ComponentState(R.string.state_try_month) { MonthToTry() },
            ),
            // A grid needs more room than half of a medium window has.
            wideColumns = 1,
        )
    }
}

/** March 2026, where a tap on a day chooses it. */
@Composable
private fun MonthToTry() {
    var chosen by rememberSaveable { mutableStateOf(SampleChosen) }
    ShkMonthGrid(weeks = sampleWeeks(SampleMonth, today = SampleToday, chosen = chosen), onChoose = { chosen = it })
}

/** The weeks of [month], each from Monday, with what the samples put on their days. */
@Composable
private fun sampleWeeks(month: YearMonth, today: LocalDate, chosen: LocalDate): List<List<ShkMonthDay>> {
    val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val last = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    val days = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.toList()
    return days.map { sampleDay(it, month, today, chosen) }.chunked(DayOfWeek.entries.size)
}

@Composable
private fun sampleDay(day: LocalDate, month: YearMonth, today: LocalDate, chosen: LocalDate): ShkMonthDay {
    val marks = SampleMarks[day].orEmpty()
    val holiday = day in SampleHolidays
    val name = shkDateTimeFormatter(LocalConfiguration.current.locales[0], "EEEEdMMMM").format(day)
    val holds = listOfNotNull(
        if (marks.isEmpty()) null else pluralStringResource(R.plurals.sample_events, marks.size, marks.size),
        if (holiday) stringResource(R.string.sample_day_holiday) else null,
        if (day == today) stringResource(R.string.sample_day_today) else null,
    )
    var spoken = name
    holds.forEach { spoken = stringResource(R.string.sample_day_and, spoken, it) }
    return ShkMonthDay(
        day = day,
        spoken = spoken,
        inMonth = YearMonth.from(day) == month,
        isToday = day == today,
        isChosen = day == chosen,
        marks = marks,
        hasMore = marks.size > DOTS,
        hasLine = holiday,
        enabled = day <= LastDay,
    )
}

/** The month of the samples. It is in the past, so the samples look the same every day. */
private val SampleMonth = YearMonth.of(2026, 3)

/** Today, in the samples. */
private val SampleToday = LocalDate.of(2026, 3, 17)

/** The chosen day of the samples. */
private val SampleChosen = LocalDate.of(2026, 3, 12)

/** The last day that the samples let a user choose, as in Calendar. */
private val LastDay = LocalDate.of(2100, 12, 31)

private val LastMonth = YearMonth.from(LastDay)

/** The most dots that the grid draws under a day. */
private const val DOTS = 3

/** Made-up events: the colours of their calendars, day by day. All eight are there. */
private val SampleMarks = mapOf(
    LocalDate.of(2026, 3, 2) to listOf(ShkMark.Teal),
    LocalDate.of(2026, 3, 5) to listOf(ShkMark.Blue, ShkMark.Purple),
    LocalDate.of(2026, 3, 12) to listOf(ShkMark.Teal, ShkMark.Pink, ShkMark.Orange),
    LocalDate.of(2026, 3, 17) to listOf(ShkMark.Red, ShkMark.Green),
    LocalDate.of(2026, 3, 20) to listOf(ShkMark.Grey),
    LocalDate.of(2026, 3, 25) to listOf(ShkMark.Blue, ShkMark.Red, ShkMark.Green, ShkMark.Orange, ShkMark.Teal),
    LocalDate.of(2026, 4, 2) to listOf(ShkMark.Purple),
)

/** Made-up holidays: a line runs across them. */
private val SampleHolidays = setOf(LocalDate.of(2026, 3, 3), LocalDate.of(2026, 3, 8), LocalDate.of(2026, 3, 9))
