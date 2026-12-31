package app.shkriuss.feature.calendar.ui

import android.content.res.Resources
import android.icu.text.ListFormatter
import android.text.format.DateFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.core.design.shkDateTimeFormatter
import app.shkriuss.feature.calendar.EventRepeat
import app.shkriuss.feature.calendar.EventRow
import app.shkriuss.feature.calendar.FirstDates
import app.shkriuss.feature.calendar.GridDay
import app.shkriuss.feature.calendar.Holiday
import app.shkriuss.feature.calendar.Occurrence
import app.shkriuss.feature.calendar.OwnCalendar
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.RepeatKind
import app.shkriuss.feature.calendar.RowTime
import app.shkriuss.feature.calendar.TimesElsewhere
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Every date, time, repeat, reminder and count that Calendar's screens
 * show, and the words TalkBack reads for them (docs/apps/calendar/spec.md,
 * "Screens" and "TalkBack"). Times are in the phone's 12-hour or 24-hour
 * format, dates and the names of the days in its language, and the days of
 * the week start on its first day of the week. A date leaves out its year
 * when it is this year, except in the event sheet and the form.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class CalendarFormat(
    private val resources: Resources,
    private val locale: Locale,
    is24Hour: Boolean,
) {
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val lists = ListFormatter.getInstance(locale)
    private val clock = pattern(if (is24Hour) "Hm" else "hm")
    private val monthAndYear = pattern("MMMMy")
    private val dayOfMonth = pattern("EEEd")
    private val shortDate = pattern("EEEdMMM")
    private val shortDateWithYear = pattern("EEEdMMMy")
    private val longDate = pattern("EEEEdMMMM")
    private val longDateWithYear = pattern("EEEEdMMMMy")

    /** The seven days of the week from the phone's first day, as the day chips of the form list them. */
    val week: List<DayOfWeek> = WeekFields.of(locale).firstDayOfWeek.let { first -> List(DAYS_OF_A_WEEK) { first.plus(it.toLong()) } }

    /** [number] in the phone's format: "20,000". */
    fun number(number: Int): String = numbers.format(number.toLong())

    /** The shown month with its year: "November 2026". */
    fun month(month: YearMonth): String = monthAndYear.format(month.atDay(1))

    /** A time of day: "14:00". */
    fun time(time: LocalTime): String = clock.format(time)

    /** A short date, with the year when it is not this year: "Mon 16 Nov", "Fri 1 Jan 2027". */
    fun shortDay(day: LocalDate, today: LocalDate): String = (if (day.year == today.year) shortDate else shortDateWithYear).format(day)

    /** A date in the event sheet and the form, always with its year: "Mon, 16 Nov 2026". */
    fun fullDay(day: LocalDate): String = shortDateWithYear.format(day)

    /** The heading of a day, and a day as TalkBack reads it: "Monday 16 November", with the year when it is not this year. */
    fun longDay(day: LocalDate, today: LocalDate): String = (if (day.year == today.year) longDate else longDateWithYear).format(day)

    /** The heading of a day in Upcoming: "Today", "Tomorrow" or "Friday 20 November". */
    fun comingDay(day: LocalDate, today: LocalDate): String = when (day) {
        today -> string(R.string.calendar_today)
        today.plusDays(1) -> string(R.string.calendar_tomorrow)
        else -> longDay(day, today)
    }

    /** The short name of [day] on its chip: "Mon". */
    fun weekdayShort(day: DayOfWeek): String = day.getDisplayName(TextStyle.SHORT, locale)

    /** The whole name of [day], as TalkBack reads its chip: "Monday". */
    fun weekday(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, locale)

    /** The name of [calendar], or "My calendar" for null. */
    fun calendarName(calendar: OwnCalendar?): String = calendar?.name ?: string(R.string.calendar_my_calendar)

    /** One day of the list that takes the grid's place in a very narrow window: "Mon 16 · 2 events · New Year". */
    fun dayRow(day: GridDay): String = rowOf(
        buildList {
            add(dayOfMonth.format(day.day))
            if (day.events > 0) add(plural(R.plurals.calendar_events, day.events))
            day.holidays.mapTo(this, ::holidayName)
        },
    )

    /**
     * One day of the grid as TalkBack reads it: "Monday 16 November, 2
     * events, New Year, public holiday, today". The grid adds "selected".
     */
    fun daySpoken(day: GridDay, today: LocalDate): String = spoken(
        buildList {
            add(longDay(day.day, today))
            if (day.events > 0) add(plural(R.plurals.calendar_events, day.events))
            day.holidays.mapTo(this, ::holidaySpoken)
            if (day.isToday) add(string(R.string.calendar_today_spoken))
        },
    )

    /** The line under the title of [row]: "14:00 – 15:00 · Room 2 · Work". */
    fun rowLine(row: EventRow, today: LocalDate): String = rowOf(
        buildList {
            addAll(timeParts(row))
            row.until?.let { add(string(R.string.calendar_and_until, lastMoment(shortDay(it.day, today), it.time))) }
            row.occurrence.item.place.takeIf { it.isNotEmpty() }?.let(::add)
            add(calendarName(row.occurrence.calendar))
        },
    )

    /** [row] as TalkBack reads it, one item: "Standup, from 14:00 to 15:00, Room 2, Work". */
    fun rowSpoken(row: EventRow, today: LocalDate): String = spoken(
        buildList {
            add(row.occurrence.item.title)
            addAll(spokenTimeParts(row))
            row.until?.let { add(string(R.string.calendar_until_spoken, lastMoment(longDay(it.day, today), it.time))) }
            row.occurrence.item.place.takeIf { it.isNotEmpty() }?.let(::add)
            add(calendarName(row.occurrence.calendar))
        },
    )

    private fun timeParts(row: EventRow): List<String> = when (val time = row.time) {
        // In Upcoming the row says its last day, and not which of its days it is.
        is RowTime.AllDay -> listOf(string(R.string.calendar_all_day)) +
            if (time.of > 1 && row.until == null) listOf(string(R.string.calendar_day_of, number(time.day), number(time.of))) else emptyList()
        is RowTime.At -> listOf(time(time.time))
        is RowTime.FromTo -> listOf(range(time(time.start), time(time.end)))
        is RowTime.From -> listOf(string(R.string.calendar_from, time(time.start)))
        is RowTime.Until -> listOf(string(R.string.calendar_until, time(time.end)))
        RowTime.Through -> listOf(string(R.string.calendar_all_day))
    }

    private fun spokenTimeParts(row: EventRow): List<String> = when (val time = row.time) {
        is RowTime.AllDay -> listOf(string(R.string.calendar_all_day_spoken)) +
            if (time.of > 1 && row.until == null) listOf(string(R.string.calendar_day_of_spoken, number(time.day), number(time.of))) else emptyList()
        is RowTime.At -> listOf(string(R.string.calendar_at_spoken, time(time.time)))
        is RowTime.FromTo -> listOf(string(R.string.calendar_from_to_spoken, time(time.start), time(time.end)))
        is RowTime.From -> listOf(string(R.string.calendar_from_spoken, time(time.start)))
        is RowTime.Until -> listOf(string(R.string.calendar_until_spoken, time(time.end)))
        RowTime.Through -> listOf(string(R.string.calendar_all_day_spoken))
    }

    /** "Fri 20 Nov", or "Sat 21 Nov, 02:00" for one that is not all day. */
    private fun lastMoment(day: String, time: LocalTime?): String = if (time == null) day else dayAndTime(day, time(time))

    /** The name of [holiday]: "New Year". */
    fun holidayName(holiday: Holiday): String = string(holiday.nameRes)

    /** What [holiday] is: "Public holiday" or "Orthodox feast". */
    fun holidayKind(holiday: Holiday): String = string(holiday.kindRes)

    /** [holiday] as TalkBack reads it: "New Year, public holiday". */
    fun holidaySpoken(holiday: Holiday): String = spoken(listOf(holidayName(holiday), string(holiday.spokenKindRes)))

    /**
     * When [occurrence] is on a phone in the time zone [phone], for the
     * event sheet: "Mon, 16 Nov 2026, 14:00 – 15:00", with both dates when
     * it ends on another day, and "Mon, 16 Nov 2026, all day".
     */
    fun whenItIs(occurrence: Occurrence, phone: ZoneId): String {
        val span = occurrence.span
        if (!span.allDay) return moments(LocalDateTime.ofInstant(occurrence.moments.start, phone), LocalDateTime.ofInstant(occurrence.moments.end, phone))
        val days = if (span.startDay == span.endDay) fullDay(span.startDay) else range(fullDay(span.startDay), fullDay(span.endDay))
        return string(R.string.calendar_days_all_day, days)
    }

    /** The times that a clock in another place shows: "11:00 – 12:00", with the dates when they differ from here. */
    fun elsewhere(times: TimesElsewhere): String =
        if (times.otherDay) moments(times.start, times.end) else timesOf(times.start.toLocalTime(), times.end.toLocalTime(), sameMoment = times.start == times.end)

    private fun moments(start: LocalDateTime, end: LocalDateTime): String {
        // One that ends at 00:00 ends with the day before, as in a row of Month.
        val sameDay = end.toLocalDate() == start.toLocalDate() || end == start.toLocalDate().plusDays(1).atStartOfDay()
        return if (sameDay) {
            dayAndTime(fullDay(start.toLocalDate()), timesOf(start.toLocalTime(), end.toLocalTime(), sameMoment = start == end))
        } else {
            range(dayAndTime(fullDay(start.toLocalDate()), time(start.toLocalTime())), dayAndTime(fullDay(end.toLocalDate()), time(end.toLocalTime())))
        }
    }

    private fun timesOf(start: LocalTime, end: LocalTime, sameMoment: Boolean): String = if (sameMoment) time(start) else range(time(start), time(end))

    /** A repeat in the event sheet: "Every 2 weeks on Mon and Thu, until Wed, 30 Jun 2027". */
    fun repeat(repeat: EventRepeat): String {
        val every = if (repeat.every == 1) string(repeatName(repeat.kind)) else plural(everyNth(repeat.kind), repeat.every)
        val onDays = if (repeat.weekdays.isEmpty()) {
            every
        } else {
            string(R.string.calendar_repeat_on, every, lists.format(week.filter { it in repeat.weekdays }.map(::weekdayShort)))
        }
        return repeat.lastDay?.let { string(R.string.calendar_repeat_until, onDays, fullDay(it)) } ?: onDays
    }

    /** The choice of a repeat in the form: "Every week", or "Does not repeat" for null. */
    fun repeatChoice(kind: RepeatKind?): String = string(kind?.let(::repeatName) ?: R.string.calendar_does_not_repeat)

    /** The word after the number in **Every**: "weeks", or "week" after a 1. [typed] is what the field holds. */
    fun unit(kind: RepeatKind, typed: String): String =
        resources.getQuantityString(unitOf(kind), typed.trim().toIntOrNull()?.takeIf { it > 0 } ?: MANY)

    /** The line under the repeat in the form: "Dates: Mon 16 Nov, Thu 19 Nov, Mon 30 Nov, …". */
    fun dates(dates: FirstDates, today: LocalDate): String {
        val listed = dates.days.map { shortDay(it, today) }.reduce { list, day -> string(R.string.calendar_list_of_two, list, day) }
        return string(R.string.calendar_dates, if (dates.hasMore) string(R.string.calendar_dates_more, listed) else listed)
    }

    /**
     * The question about the dates that a new repeat leaves out: "The new
     * repeat leaves out Fri 20 Nov and Thu 3 Dec, which you changed on
     * their own.", or the first three "and 4 more".
     */
    fun leftOut(days: List<LocalDate>, today: LocalDate): String {
        val more = days.size - DATES_NAMED
        val named = days.take(DATES_NAMED).map { shortDay(it, today) } + if (more > 0) listOf(plural(R.plurals.calendar_more_dates, more)) else emptyList()
        return resources.getQuantityString(R.plurals.calendar_left_out, days.size, lists.format(named))
    }

    /**
     * A reminder, [minutes] before the start: "15 minutes before". For an
     * all-day event they count back from 00:00 of its first day: "The day
     * before at 18:00" (docs/apps/calendar/spec.md, "The choices in the
     * form").
     */
    fun reminder(minutes: Int, allDay: Boolean): String {
        if (!allDay) return if (minutes == 0) string(R.string.calendar_reminder_at_the_start) else before(minutes)
        // The day that holds the moment, counted back from the first day of the event.
        val days = Math.floorDiv(minutes + MINUTES_OF_DAY - 1, MINUTES_OF_DAY)
        val day = when (days) {
            0 -> string(R.string.calendar_reminder_on_the_day)
            1 -> string(R.string.calendar_reminder_the_day_before)
            else -> before(days * MINUTES_OF_DAY)
        }
        return string(R.string.calendar_reminder_day_at, day, time(LocalTime.ofSecondOfDay((days * MINUTES_OF_DAY - minutes) * SECONDS_OF_MINUTE)))
    }

    /** [minutes] in the largest unit that they are whole: "2 hours before", "45 minutes before". */
    private fun before(minutes: Int): String = when {
        minutes % MINUTES_OF_WEEK == 0 -> plural(R.plurals.calendar_reminder_weeks_before, minutes / MINUTES_OF_WEEK)
        minutes % MINUTES_OF_DAY == 0 -> plural(R.plurals.calendar_reminder_days_before, minutes / MINUTES_OF_DAY)
        minutes % MINUTES_OF_HOUR == 0 -> plural(R.plurals.calendar_reminder_hours_before, minutes / MINUTES_OF_HOUR)
        else -> plural(R.plurals.calendar_reminder_minutes_before, minutes)
    }

    /** A calendar of Settings as TalkBack reads it, before its state: "Work, blue". */
    fun calendarSpoken(name: String, colour: String): String = spoken(listOf(name, colour.lowercase(locale)))

    /** The words of the plural [id] with its number written out: "2 events". */
    fun plural(@PluralsRes id: Int, count: Int): String = resources.getQuantityString(id, count, number(count))

    private fun string(@StringRes id: Int, vararg parts: Any): String = resources.getString(id, *parts)

    private fun range(from: String, to: String): String = string(R.string.calendar_range, from, to)

    private fun dayAndTime(day: String, time: String): String = string(R.string.calendar_day_and_time, day, time)

    private fun rowOf(parts: List<String>): String = parts.reduce { line, part -> string(R.string.calendar_row_parts, line, part) }

    private fun spoken(parts: List<String>): String = parts.reduce { line, part -> string(R.string.calendar_spoken_parts, line, part) }

    private fun pattern(skeleton: String): DateTimeFormatter = shkDateTimeFormatter(locale, skeleton)

    private companion object {
        const val DAYS_OF_A_WEEK = 7
        const val SECONDS_OF_MINUTE = 60L
        const val MINUTES_OF_HOUR = 60
        const val MINUTES_OF_DAY = 24 * MINUTES_OF_HOUR
        const val MINUTES_OF_WEEK = DAYS_OF_A_WEEK * MINUTES_OF_DAY

        /** The question about left out dates names so many, and counts the others. */
        const val DATES_NAMED = 3

        /** Stands for a number that is not typed yet: the unit then shows for many, "weeks". */
        const val MANY = 5

        fun repeatName(kind: RepeatKind): Int = when (kind) {
            RepeatKind.DAILY -> R.string.calendar_every_day
            RepeatKind.WEEKLY -> R.string.calendar_every_week
            RepeatKind.MONTHLY -> R.string.calendar_every_month
            RepeatKind.YEARLY -> R.string.calendar_every_year
        }

        fun everyNth(kind: RepeatKind): Int = when (kind) {
            RepeatKind.DAILY -> R.plurals.calendar_every_days
            RepeatKind.WEEKLY -> R.plurals.calendar_every_weeks
            RepeatKind.MONTHLY -> R.plurals.calendar_every_months
            RepeatKind.YEARLY -> R.plurals.calendar_every_years
        }

        fun unitOf(kind: RepeatKind): Int = when (kind) {
            RepeatKind.DAILY -> R.plurals.calendar_unit_days
            RepeatKind.WEEKLY -> R.plurals.calendar_unit_weeks
            RepeatKind.MONTHLY -> R.plurals.calendar_unit_months
            RepeatKind.YEARLY -> R.plurals.calendar_unit_years
        }
    }
}

/** The [CalendarFormat] of the screen: the phone's language and its 12-hour or 24-hour clock. */
@Composable
internal fun rememberCalendarFormat(): CalendarFormat {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    return remember(resources, locale, is24Hour) { CalendarFormat(resources, locale, is24Hour) }
}
