package app.shkriuss.feature.calendar.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.calendar.BERLIN
import app.shkriuss.feature.calendar.CalendarColour
import app.shkriuss.feature.calendar.EventRepeat
import app.shkriuss.feature.calendar.EventRow
import app.shkriuss.feature.calendar.Feast
import app.shkriuss.feature.calendar.FirstDates
import app.shkriuss.feature.calendar.GridDay
import app.shkriuss.feature.calendar.LastDay
import app.shkriuss.feature.calendar.NOV_16
import app.shkriuss.feature.calendar.Occurrence
import app.shkriuss.feature.calendar.Occurrences
import app.shkriuss.feature.calendar.OwnCalendar
import app.shkriuss.feature.calendar.PublicHoliday
import app.shkriuss.feature.calendar.RepeatKind
import app.shkriuss.feature.calendar.RowTime
import app.shkriuss.feature.calendar.Span
import app.shkriuss.feature.calendar.TBILISI
import app.shkriuss.feature.calendar.TimesElsewhere
import app.shkriuss.feature.calendar.allDay
import app.shkriuss.feature.calendar.day
import app.shkriuss.feature.calendar.item
import app.shkriuss.feature.calendar.once
import app.shkriuss.feature.calendar.time
import app.shkriuss.feature.calendar.timed
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every date, time, repeat, reminder and count that Calendar's screens show
 * and that TalkBack reads (docs/apps/calendar/spec.md, "Screens" and
 * "TalkBack"), in British English, as in the examples of the specification.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB")
class CalendarFormatTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val format = CalendarFormat(resources, Locale.UK, is24Hour = true)
    private val work = OwnCalendar("work", "Work", CalendarColour.PURPLE, shown = true, createdAt = 0)

    private fun occurrence(span: Span, place: String = "", calendar: OwnCalendar? = null): Occurrence =
        Occurrences.of(item("Standup", once(span)).copy(place = place), span.startDay, calendar, TBILISI)

    private fun row(time: RowTime, until: LastDay? = null, place: String = "", calendar: OwnCalendar? = null) = EventRow(occurrence(timed(NOV_16, "14:00", "15:00"), place, calendar), time, until)

    // Days.

    @Test
    fun aDateHasItsYearOnlyWhenItIsNotThisYear() {
        val newYear = day("2027-01-01")
        assertEquals(listOf("Mon 16 Nov", "Fri, 1 Jan 2027"), listOf(NOV_16, newYear).map { format.shortDay(it, NOV_16) })
        assertEquals(listOf("Monday 16 November", "Friday, 1 January 2027"), listOf(NOV_16, newYear).map { format.longDay(it, NOV_16) })
        assertEquals("The sheet and the form always say it", "Mon 16 Nov 2026", format.fullDay(NOV_16).replace(",", ""))
        assertEquals("November 2026", format.month(YearMonth.of(2026, 11)))
        assertEquals(listOf("Today", "Tomorrow", "Wednesday 18 November"), (0L..2L).map { format.comingDay(NOV_16.plusDays(it), NOV_16) })
    }

    @Test
    fun theWeekStartsAsOnThePhone() {
        assertEquals(DayOfWeek.MONDAY, format.week.first())
        assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), format.week.map(format::weekdayShort))
        assertEquals("Thursday", format.weekday(DayOfWeek.THURSDAY))
        assertEquals(DayOfWeek.SUNDAY, CalendarFormat(resources, Locale.US, is24Hour = false).week.first())
    }

    @Test
    fun aDayOfTheGridSaysItsEventsAndHolidays() {
        fun day(events: Int, holidays: List<PublicHoliday> = emptyList(), isToday: Boolean = false) = GridDay(NOV_16, inMonth = true, isToday, isChosen = false, dots = emptyList(), events, holidays)
        assertEquals("Mon 16", format.dayRow(day(0)).replace("16 Mon", "Mon 16"))
        assertEquals("Mon 16 · 2 events · New Year", format.dayRow(day(2, listOf(PublicHoliday.NEW_YEAR))).replace("16 Mon", "Mon 16"))
        assertEquals("Monday 16 November, 1 event, today", format.daySpoken(day(1, isToday = true), NOV_16))
        assertEquals("Monday 16 November, 2 events, New Year, public holiday", format.daySpoken(day(2, listOf(PublicHoliday.NEW_YEAR)), NOV_16))
    }

    // Rows.

    @Test
    fun aRowSaysTheTimeThePlaceAndTheCalendar() {
        val rows = mapOf(
            row(RowTime.FromTo(time("14:00"), time("15:00")), place = "Room 2", calendar = work) to
                ("14:00 – 15:00 · Room 2 · Work" to "Standup, from 14:00 to 15:00, Room 2, Work"),
            row(RowTime.At(time("14:00"))) to ("14:00 · My calendar" to "Standup, at 14:00, My calendar"),
            row(RowTime.From(time("14:00"))) to ("From 14:00 · My calendar" to "Standup, from 14:00, My calendar"),
            row(RowTime.Until(time("15:00"))) to ("Until 15:00 · My calendar" to "Standup, until 15:00, My calendar"),
            row(RowTime.Through) to ("All day · My calendar" to "Standup, all day, My calendar"),
            row(RowTime.AllDay(day = 1, of = 1)) to ("All day · My calendar" to "Standup, all day, My calendar"),
            row(RowTime.AllDay(day = 2, of = 5)) to ("All day · Day 2 of 5 · My calendar" to "Standup, all day, day 2 of 5, My calendar"),
        )
        for ((row, words) in rows) assertEquals(words, format.rowLine(row, NOV_16) to format.rowSpoken(row, NOV_16))
    }

    @Test
    fun inUpcomingARowOfSeveralDaysSaysItsLastDay() {
        val trip = row(RowTime.AllDay(day = 1, of = 5), until = LastDay(day("2026-11-20"), time = null))
        assertEquals("All day · until Fri 20 Nov · My calendar", format.rowLine(trip, NOV_16))
        assertEquals("Standup, all day, until Friday 20 November, My calendar", format.rowSpoken(trip, NOV_16))
        val party = row(RowTime.From(time("22:00")), until = LastDay(day("2026-11-21"), time("02:00")))
        assertEquals("From 22:00 · until Sat 21 Nov, 02:00 · My calendar", format.rowLine(party, NOV_16))
    }

    // The event sheet.

    @Test
    fun theSheetSaysWhenItIs() {
        fun whenItIs(span: Span) = format.whenItIs(occurrence(span), TBILISI).replace("Mon, ", "Mon ").replace("Tue, ", "Tue ").replace("Fri, ", "Fri ")
        assertEquals("Mon 16 Nov 2026, 14:00 – 15:00", whenItIs(timed(NOV_16, "14:00", "15:00")))
        assertEquals("Mon 16 Nov 2026, 14:00", whenItIs(timed(NOV_16, "14:00", "14:00")))
        assertEquals("It ends with its day", "Mon 16 Nov 2026, 14:00 – 00:00", whenItIs(timed(NOV_16, "14:00", "00:00", endDay = NOV_16.plusDays(1))))
        assertEquals("Mon 16 Nov 2026, 22:00 – Tue 17 Nov 2026, 02:00", whenItIs(timed(NOV_16, "22:00", "02:00", endDay = NOV_16.plusDays(1))))
        assertEquals("In the phone's zone", "Mon 16 Nov 2026, 17:00 – 18:00", whenItIs(timed(NOV_16, "14:00", "15:00", BERLIN)))
        assertEquals("Mon 16 Nov 2026, all day", whenItIs(allDay(NOV_16)))
        assertEquals("Mon 16 Nov 2026 – Fri 20 Nov 2026, all day", whenItIs(allDay(NOV_16, day("2026-11-20"))))
    }

    @Test
    fun theTimesElsewhereHaveTheirDatesOnlyWhenTheyDiffer() {
        fun elsewhere(start: String, end: String, otherDay: Boolean) = format.elsewhere(TimesElsewhere(LocalDateTime.parse(start), LocalDateTime.parse(end), otherDay))
        assertEquals("11:00 – 12:00", elsewhere("2026-11-16T11:00", "2026-11-16T12:00", otherDay = false))
        assertEquals("11:00", elsewhere("2026-11-16T11:00", "2026-11-16T11:00", otherDay = false))
        assertEquals("Sun 15 Nov 2026, 23:00 – 23:30", elsewhere("2026-11-15T23:00", "2026-11-15T23:30", otherDay = true).replace("Sun, ", "Sun "))
    }

    @Test
    fun aRepeatInWords() {
        val monAndThu = setOf(DayOfWeek.THURSDAY, DayOfWeek.MONDAY)
        assertEquals(
            listOf("Every day", "Every 3 days", "Every week on Mon", "Every 2 weeks on Mon and Thu", "Every month", "Every 2 months", "Every year", "Every 4 years"),
            listOf(
                EventRepeat(RepeatKind.DAILY),
                EventRepeat(RepeatKind.DAILY, every = 3),
                EventRepeat(RepeatKind.WEEKLY, weekdays = setOf(DayOfWeek.MONDAY)),
                EventRepeat(RepeatKind.WEEKLY, every = 2, weekdays = monAndThu),
                EventRepeat(RepeatKind.MONTHLY),
                EventRepeat(RepeatKind.MONTHLY, every = 2),
                EventRepeat(RepeatKind.YEARLY),
                EventRepeat(RepeatKind.YEARLY, every = 4),
            ).map(format::repeat),
        )
        val withAnEnd = EventRepeat(RepeatKind.WEEKLY, every = 2, weekdays = monAndThu, lastDay = day("2027-06-30"))
        assertEquals("Every 2 weeks on Mon and Thu, until Wed 30 Jun 2027", format.repeat(withAnEnd).replace("Wed, ", "Wed "))
        assertEquals(listOf("Does not repeat", "Every day", "Every week", "Every month", "Every year"), (listOf(null) + RepeatKind.entries).map(format::repeatChoice))
    }

    // The form.

    @Test
    fun theUnitFollowsTheNumber() {
        assertEquals(listOf("week", "weeks", "weeks", "weeks", "weeks"), listOf("1", "2", "", "0", "x").map { format.unit(RepeatKind.WEEKLY, it) })
        assertEquals(listOf("day", "month", "year"), listOf(RepeatKind.DAILY, RepeatKind.MONTHLY, RepeatKind.YEARLY).map { format.unit(it, " 1 ") })
    }

    @Test
    fun theFirstDatesOfARepeat() {
        val days = listOf(NOV_16, day("2026-11-19"), day("2026-11-30"))
        assertEquals("Dates: Mon 16 Nov, Thu 19 Nov, Mon 30 Nov, …", format.dates(FirstDates(days, hasMore = true), NOV_16))
        assertEquals("Dates: Mon 16 Nov", format.dates(FirstDates(days.take(1), hasMore = false), NOV_16))
    }

    @Test
    fun theDatesThatANewRepeatLeavesOut() {
        val days = listOf("2026-11-20", "2026-12-03", "2026-12-04", "2026-12-05", "2027-01-01").map(::day)
        assertEquals("The new repeat leaves out Fri 20 Nov, which you changed on its own.", format.leftOut(days.take(1), NOV_16))
        assertEquals("The new repeat leaves out Fri 20 Nov and Thu 3 Dec, which you changed on their own.", format.leftOut(days.take(2), NOV_16))
        assertEquals("The new repeat leaves out Fri 20 Nov, Thu 3 Dec, Fri 4 Dec and 2 more, which you changed on their own.", format.leftOut(days, NOV_16))
    }

    @Test
    fun aReminderCountsBackFromTheStart() {
        assertEquals(
            listOf("At the start", "5 minutes before", "45 minutes before", "1 hour before", "2 hours before", "90 minutes before", "1 day before", "2 days before", "1 week before"),
            listOf(0, 5, 45, 60, 120, 90, 1_440, 2_880, 10_080).map { format.reminder(it, allDay = false) },
        )
        assertEquals(
            listOf("On the day at 09:00", "The day before at 09:00", "The day before at 18:00", "2 days before at 09:00", "1 week before at 09:00", "On the day at 00:00", "The day before at 00:00"),
            listOf(-540, 900, 360, 2_340, 9_540, 0, 1_440).map { format.reminder(it, allDay = true) },
        )
    }

    // The phone's language and clock.

    @Test
    fun theTimesFollowThePhonesClock() {
        val usual = CalendarFormat(resources, Locale.US, is24Hour = false)
        assertEquals("2:05 PM", usual.time(time("14:05")).replace('\u202f', ' '))
        assertEquals("14:05", format.time(time("14:05")))
    }

    /** No language of a phone makes a screen fail, also one with a calendar of its own in its tag. */
    @Test
    fun everyLanguageIsWritten() {
        val languages = Locale.getAvailableLocales().toList() + listOf("en-u-ca-chinese", "tok", "ar-EG-u-nu-arab").map(Locale::forLanguageTag)
        val standup = EventRepeat(RepeatKind.WEEKLY, every = 2, weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), lastDay = NOV_16)
        for (language in languages) {
            val words = CalendarFormat(resources, language, is24Hour = language.language.length % 2 == 0)
            words.month(YearMonth.of(2026, 11))
            words.longDay(NOV_16, NOV_16)
            words.fullDay(NOV_16)
            words.repeat(standup)
            words.leftOut(listOf(NOV_16, NOV_16.plusDays(1)), NOV_16)
            words.dayRow(GridDay(NOV_16, inMonth = true, isToday = true, isChosen = true, dots = emptyList(), events = 4, holidays = emptyList()))
            words.week.map(words::weekday)
        }
    }

    /** Each holiday, feast and colour has a name of its own. */
    @Test
    fun everyHolidayFeastAndColourHasAName() {
        val twice = { names: List<String> -> names.groupingBy { it }.eachCount().filterValues { it > 1 } }
        assertEquals("Its two days", mapOf("New Year" to 2), twice(PublicHoliday.entries.map(format::holidayName)))
        assertEquals("In spring and in autumn", mapOf("Giorgoba, Saint George" to 2), twice(Feast.entries.map(format::holidayName)))
        val colours = CalendarColour.entries.map { resources.getString(it.nameRes) }
        assertEquals(listOf("Teal", "Blue", "Purple", "Pink", "Red", "Orange", "Green", "Grey"), colours)
        assertEquals("Work, purple", format.calendarSpoken("Work", "Purple"))
        assertEquals(CalendarColour.entries.size, CalendarColour.entries.map { it.mark }.distinct().size)
    }
}
