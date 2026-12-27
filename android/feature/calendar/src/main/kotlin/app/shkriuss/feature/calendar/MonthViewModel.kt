package app.shkriuss.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

/** One day of the grid of Month (docs/apps/calendar/spec.md, "Month", points 3 and 4). */
data class GridDay(
    /** The day. */
    val day: LocalDate,
    /** False for a day of the month before or after: it shows in the secondary colour. */
    val inMonth: Boolean,
    /** True for today: it has a ring. */
    val isToday: Boolean,
    /** True for the chosen day: it is filled. */
    val isChosen: Boolean,
    /** The colours of the first three items of the day, a dot each. */
    val dots: List<CalendarColour>,
    /** How many items the day has: above three, "+" follows the dots. TalkBack reads "2 events". */
    val events: Int,
    /** The public holidays and the feasts of the day, a line across it. */
    val holidays: List<Holiday>,
) {
    /** False outside the days Calendar shows, such as 31 December 1969: a tap does nothing. */
    val canBeChosen: Boolean
        get() = day == ShownDays.held(day)
}

/** What Month shows (docs/apps/calendar/spec.md, "Month"). */
data class MonthScreen(
    /** The chosen day, whose month shows, and today. */
    val days: MonthDays,
    /** False until the first read of the database is in. */
    val loaded: Boolean = false,
    /** True while the database cannot be read: "Could not open your events." The holidays do not show alone. */
    val failed: Boolean = false,
    /** The weeks of the month, seven days each, from the phone's first day of the week. */
    val weeks: List<List<GridDay>> = emptyList(),
    /** The chosen day with everything on it. With no row: "Nothing on this day." */
    val chosen: DayRows? = null,
) {
    /** True while another day than today is chosen, so also while another month shows: the text button **Today** shows. */
    val showsToday: Boolean
        get() = days.chosen != days.today
}

/**
 * The ViewModel of Month. It follows the database, the chosen day and
 * [now], and moves [chosenDay], which lives as long as the app. A tap on a
 * row opens the [EventSheetViewModel], and **Add an event** the
 * [EventFormViewModel] on the chosen day. The phone's first day of the
 * week is that of [locale], read at each reading of the clock, as the
 * phone's language is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MonthViewModel(
    repository: CalendarRepository,
    private val chosenDay: ChosenDay,
    now: CalendarNow,
    work: CoroutineContext = EmptyCoroutineContext,
    private val locale: () -> Locale = Locale::getDefault,
) : ViewModel() {
    /** What the screen shows. */
    val state: StateFlow<MonthScreen> = chosenDay.days.map { it.month }.distinctUntilChanged().flatMapLatest { month ->
        // The weeks can begin on any day, so up to six days of the months beside it can show.
        val records = repository.records(month.atDay(1).minusDays(OTHER_DAYS), month.atEndOfMonth().plusDays(OTHER_DAYS))
        combine(records, chosenDay.days.filter { it.month == month }, now.reading) { read, days, reading ->
            read.fold({ screenOf(it, days, reading) }, { MonthScreen(days, loaded = true, failed = true) })
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, MonthScreen(chosenDay.current))

    /** A tap on [day]. */
    fun choose(day: LocalDate) = chosenDay.choose(day)

    /** **Previous month**. */
    fun previousMonth() = chosenDay.previousMonth()

    /** **Next month**. */
    fun nextMonth() = chosenDay.nextMonth()

    /** **Today**. */
    fun today() = chosenDay.today()

    private fun screenOf(records: CalendarRecords, days: MonthDays, reading: CalendarClock): MonthScreen {
        val grid = gridOf(days.month, WeekFields.of(locale()).firstDayOfWeek)
        val rows = Days.between(records, grid.first(), grid.last(), reading.zone)
        return MonthScreen(
            days = days,
            loaded = true,
            weeks = rows.map { gridDayOf(it, days) }.chunked(DAYS_OF_A_WEEK),
            chosen = rows.single { it.day == days.chosen },
        )
    }

    private companion object {
        const val DAYS_OF_A_WEEK = 7
        const val OTHER_DAYS = 6L
        const val MOST_DOTS = 3

        /** The days of the weeks that hold a day of [month]. */
        fun gridOf(month: YearMonth, firstOfAWeek: DayOfWeek): List<LocalDate> {
            val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(firstOfAWeek))
            val last = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(firstOfAWeek.minus(1)))
            return (first.toEpochDay()..last.toEpochDay()).map(LocalDate::ofEpochDay)
        }

        fun gridDayOf(rows: DayRows, days: MonthDays): GridDay = GridDay(
            day = rows.day,
            inMonth = YearMonth.from(rows.day) == days.month,
            isToday = rows.day == days.today,
            isChosen = rows.day == days.chosen,
            dots = rows.events.take(MOST_DOTS).map { it.occurrence.calendar?.colour ?: CalendarColour.TEAL },
            events = rows.events.size,
            holidays = rows.holidays,
        )
    }
}

/** What Upcoming shows (docs/apps/calendar/spec.md, "Upcoming"). */
data class UpcomingScreen(
    /** Today: the headings say "Today" and "Tomorrow", and leave out this year. */
    val today: LocalDate,
    /** False until the first read of the database is in. */
    val loaded: Boolean = false,
    /** True while the database cannot be read: "Could not open your events." The holidays do not show alone. */
    val failed: Boolean = false,
    /** The days that have a row, today first. */
    val days: List<DayRows> = emptyList(),
) {
    /** True with no event in the next 12 months: "Nothing to come. Tap Add an event to make one.", before the holidays. */
    val nothingToCome: Boolean
        get() = loaded && !failed && days.all { it.events.isEmpty() }
}

/**
 * The ViewModel of Upcoming. It follows the database and [now], so it drops
 * what ended at the next whole minute. A tap on a row opens the
 * [EventSheetViewModel], and **Add an event** the [EventFormViewModel] on
 * today.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UpcomingViewModel(
    repository: CalendarRepository,
    now: CalendarNow,
    work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    /** What the screen shows. */
    val state: StateFlow<UpcomingScreen> = now.reading.map { it.today }.distinctUntilChanged().flatMapLatest { today ->
        combine(repository.records(today, Days.upcomingLast(today)), now.reading.filter { it.today == today }) { read, reading ->
            read.fold(
                { UpcomingScreen(today, loaded = true, days = Days.upcoming(it, reading)) },
                { UpcomingScreen(today, loaded = true, failed = true) },
            )
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, UpcomingScreen(now.reading.value.today))
}
