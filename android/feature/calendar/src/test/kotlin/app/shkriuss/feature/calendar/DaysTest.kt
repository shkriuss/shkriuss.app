package app.shkriuss.feature.calendar

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rows of a day and of Upcoming (docs/apps/calendar/spec.md, "A day" and "Upcoming"). */
class DaysTest {
    private val allGroups = ShownGroups()

    /** What the rows of the one event with [span] say, from its first day to its last. */
    private fun rowsOf(span: Span, first: LocalDate, last: LocalDate): List<RowTime?> =
        Days.between(recordsOf(listOf(item("it", once(span)))), first, last, TBILISI).map { it.events.singleOrNull()?.time }

    @Test
    fun aRowSaysTheTimesOfItsDay() {
        val next = day("2026-11-17")
        assertEquals(listOf(RowTime.FromTo(time("14:00"), time("15:00"))), rowsOf(timed(NOV_16, "14:00", "15:00"), NOV_16, NOV_16))
        assertEquals(listOf(RowTime.At(time("14:00"))), rowsOf(timed(NOV_16, "14:00", "14:00"), NOV_16, NOV_16))
        assertEquals(listOf(null, RowTime.From(time("22:00")), RowTime.Until(time("02:00")), null), rowsOf(timed(NOV_16, "22:00", "02:00", endDay = next), day("2026-11-15"), day("2026-11-18")))
        assertEquals(
            listOf(RowTime.From(time("22:00")), RowTime.Through, RowTime.Through, RowTime.Until(time("02:00"))),
            rowsOf(timed(NOV_16, "22:00", "02:00", endDay = day("2026-11-19")), NOV_16, day("2026-11-19")),
        )
        assertEquals("One that ends at 00:00 has the whole of its last day", listOf(RowTime.From(time("22:00")), RowTime.Through, null), rowsOf(timed(NOV_16, "22:00", "00:00", endDay = day("2026-11-18")), NOV_16, day("2026-11-18")))
        assertEquals(listOf(RowTime.FromTo(time("22:00"), time("00:00")), null), rowsOf(timed(NOV_16, "22:00", "00:00", endDay = next), NOV_16, next))
    }

    @Test
    fun anAllDayRowCountsItsDays() {
        assertEquals(listOf(RowTime.AllDay(1, 1)), rowsOf(allDay(NOV_16), NOV_16, NOV_16))
        assertEquals(listOf(RowTime.AllDay(2, 5), RowTime.AllDay(3, 5)), rowsOf(allDay(NOV_16, day("2026-11-20")), day("2026-11-17"), day("2026-11-18")))
    }

    @Test
    fun theTimesAreThoseOfThePhonesZone() {
        val rows = Days.between(recordsOf(listOf(item("it", once(timed(NOV_16, "22:00", "23:30", BERLIN))))), NOV_16, day("2026-11-17"), TBILISI)
        assertEquals(listOf(emptyList(), listOf(RowTime.FromTo(time("01:00"), time("02:30")))), rows.map { row -> row.events.map { it.time } })
    }

    @Test
    fun everyDayIsThereWithItsHolidaysFirst() {
        val records = recordsOf(listOf(item("party", once(allDay(day("2026-05-12"))))), groups = allGroups)
        val days = Days.between(records, day("2026-05-12"), day("2026-05-13"), TBILISI)
        assertEquals(listOf(day("2026-05-12"), day("2026-05-13")), days.map { it.day })
        assertEquals(listOf(PublicHoliday.SAINT_ANDREW), days[0].holidays)
        assertEquals(listOf("party"), days[0].events.map { it.occurrence.item.id })
        assertEquals(DayRows(day("2026-05-13"), emptyList(), emptyList()), days[1])
        val withoutPublic = Days.between(records.copy(list = records.list.copy(groups = allGroups.copy(holidays = false))), day("2026-05-12"), day("2026-05-12"), TBILISI)
        assertEquals(listOf(Feast.SAINT_ANDREW), withoutPublic.single().holidays)
    }

    @Test
    fun aDayOutsideTheShownDaysHasNothing() {
        val daily = item("daily", Timing(allDay(day("2100-12-30")), EventRepeat(RepeatKind.DAILY)))
        val end = Days.between(recordsOf(listOf(daily), groups = allGroups), day("2100-12-31"), day("2101-01-07"), TBILISI)
        assertEquals(8, end.size)
        assertEquals(1, end.first().events.size)
        assertTrue(end.drop(1).all { it.events.isEmpty() && it.holidays.isEmpty() })
        val start = Days.between(recordsOf(listOf(item("it", once(allDay(day("1970-01-01"))))), groups = allGroups), day("1969-12-29"), day("1970-01-01"), TBILISI)
        assertEquals(listOf(0, 0, 0, 1), start.map { it.events.size })
    }

    private fun upcoming(records: CalendarRecords, time: LocalDateTime = THE_TIME): List<String> = Days.upcoming(records, reading(time)).flatMap { day ->
        day.holidays.map { "${day.day} $it" } + day.events.map { row -> "${day.day} ${row.occurrence.item.id} ${row.time}" + (row.until?.let { " until ${it.day} ${it.time}" }.orEmpty()) }
    }

    @Test
    fun upcomingHasEachOccurrenceOnceUnderTheDayItStartsOrToday() {
        val events = listOf(
            item("over", once(timed(NOV_16, "08:00", "09:30"))),
            item("now", once(timed(NOV_16, "09:00", "10:00"))),
            item("trip", once(allDay(day("2026-11-14"), day("2026-11-18")))),
            item("night", once(timed(day("2026-11-20"), "22:00", "02:00", endDay = day("2026-11-21")))),
            item("yesterday", once(allDay(day("2026-11-15")))),
        )
        assertEquals(
            listOf(
                "2026-11-16 trip AllDay(day=3, of=5) until 2026-11-18 null",
                "2026-11-16 now FromTo(start=09:00, end=10:00)",
                "2026-11-20 night From(start=22:00) until 2026-11-21 02:00",
            ),
            upcoming(recordsOf(events)),
        )
    }

    @Test
    fun upcomingReachesTheNext365DaysWithTheirHolidays() {
        val yearly = item("yearly", Timing(allDay(day("2020-11-16")), EventRepeat(RepeatKind.YEARLY)))
        val after = item("after", once(allDay(day("2027-11-17"))))
        assertEquals(listOf("2026-11-16 yearly AllDay(day=1, of=1)", "2027-11-16 yearly AllDay(day=1, of=1)"), upcoming(recordsOf(listOf(yearly, after))))
        val withHolidays = upcoming(recordsOf(emptyList(), groups = ShownGroups(feasts = false)))
        assertEquals("2026-11-23 GIORGOBA", withHolidays.first())
        assertEquals("2027-10-14 SVETITSKHOVLOBA", withHolidays.last())
        assertEquals("Each of the 18 public holidays once in a year", 18, withHolidays.size)
    }

    @Test
    fun oneWithNoLengthIsOverAtItsStart() {
        val call = recordsOf(listOf(item("call", once(timed(NOV_16, "09:30", "09:30")))))
        assertEquals(emptyList<String>(), upcoming(call))
        assertEquals(1, upcoming(call, THE_TIME.minusSeconds(1)).size)
    }

    @Test
    fun withAClockOutsideTheShownDaysUpcomingStartsAtTheNearerEnd() {
        val daily = recordsOf(listOf(item("daily", Timing(allDay(day("1970-01-01")), EventRepeat(RepeatKind.DAILY)))))
        assertEquals(listOf("2100-12-31 daily AllDay(day=1, of=1)"), upcoming(daily, LocalDateTime.parse("2105-06-01T12:00")))
        val before = upcoming(daily, LocalDateTime.parse("1960-06-01T12:00"))
        assertEquals("1970-01-01 daily AllDay(day=1, of=1)", before.first())
        assertEquals(366, before.size)
    }

    @Test
    fun aRowOfSeveralDaysThatEndsAtMidnightSaysThatMidnight() {
        val fair = recordsOf(listOf(item("fair", once(timed(day("2026-11-20"), "10:00", "00:00", endDay = day("2026-11-22"))))))
        assertEquals(listOf("2026-11-20 fair From(start=10:00) until 2026-11-22 00:00"), upcoming(fair))
    }
}
