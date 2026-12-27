package app.shkriuss.feature.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * From the stored dates, clock times and time zones to moments
 * (docs/apps/calendar/spec.md, "Time", and ADR 0055). The moments are typed
 * with their offsets, not worked out by the code.
 */
class CalendarTimeTest {
    private fun at(text: String): Instant = Instant.parse(text)

    /** The clock times in [phone] of the occurrence of [timing] on [day]. */
    private fun Timing.on(day: String, phone: ZoneId): Pair<LocalDateTime, LocalDateTime> {
        val moments = span.startingOn(day(day)).momentsOn(phone)
        return moments.start.atZone(phone).toLocalDateTime() to moments.end.atZone(phone).toLocalDateTime()
    }

    @Test
    fun callIsAtTheTimesOfTheSpecification() {
        val friday = EventRepeat(RepeatKind.WEEKLY, weekdays = setOf(java.time.DayOfWeek.FRIDAY))
        fun call(madeIn: ZoneId) = Timing(timed(day("2027-03-26"), "14:00", "15:00", madeIn), friday)
        fun hours(start: String) = LocalDateTime.parse(start) to LocalDateTime.parse(start).plusHours(1)
        assertEquals(hours("2027-03-26T11:00"), call(TBILISI).on("2027-03-26", BERLIN))
        assertEquals(hours("2027-04-02T12:00"), call(TBILISI).on("2027-04-02", BERLIN))
        assertEquals(hours("2027-03-26T17:00"), call(BERLIN).on("2027-03-26", TBILISI))
        assertEquals(hours("2027-04-02T16:00"), call(BERLIN).on("2027-04-02", TBILISI))
    }

    @Test
    fun aTimeThatTheClockJumpsOverMovesLaterByTheJump() {
        // Berlin, 28 March 2027: 02:00 +01:00 becomes 03:00 +02:00.
        val moments = timed(day("2027-03-28"), "02:30", "04:00", BERLIN).momentsOn(TBILISI)
        assertEquals(at("2027-03-28T01:30:00Z"), moments.start)
        assertEquals(at("2027-03-28T02:00:00Z"), moments.end)
    }

    @Test
    fun anEndThatSoFallsBeforeItsStartIsAtTheStart() {
        // 02:30 moves to 03:30. 03:00 is there, and is earlier.
        val moments = timed(day("2027-03-28"), "02:30", "03:00", BERLIN).momentsOn(BERLIN)
        assertEquals(at("2027-03-28T01:30:00Z"), moments.start)
        assertEquals(at("2027-03-28T01:30:00Z"), moments.end)
    }

    @Test
    fun aTimeThatHappensTwiceIsTheFirst() {
        // Berlin, 31 October 2027: 03:00 +02:00 becomes 02:00 +01:00.
        val moments = timed(day("2027-10-31"), "02:30", "03:30", BERLIN).momentsOn(TBILISI)
        assertEquals("02:30 +02:00", at("2027-10-31T00:30:00Z"), moments.start)
        assertEquals("03:30 +01:00", at("2027-10-31T02:30:00Z"), moments.end)
        val both = timed(day("2027-10-31"), "02:30", "02:45", BERLIN).momentsOn(TBILISI)
        assertEquals("Both are of the first hour", at("2027-10-31T00:45:00Z"), both.end)
    }

    @Test
    fun allDayIsFromMidnightToMidnightWhereverThePhoneIs() {
        val holiday = allDay(day("2026-11-16"), day("2026-11-17"))
        assertEquals(Moments(at("2026-11-15T20:00:00Z"), at("2026-11-17T20:00:00Z")), holiday.momentsOn(TBILISI))
        assertEquals(Moments(at("2026-11-15T23:00:00Z"), at("2026-11-17T23:00:00Z")), holiday.momentsOn(BERLIN))
        assertEquals("23 hours, when the clock jumps", Moments(at("2027-03-27T23:00:00Z"), at("2027-03-28T22:00:00Z")), allDay(day("2027-03-28")).momentsOn(BERLIN))
    }

    @Test
    fun anAllDayOneStartsWhenItsDayDoesWhereTheClockJumpsAtMidnight() {
        // Beirut, 28 March 2027: 00:00 +02:00 becomes 01:00 +03:00.
        val beirut = ZoneId.of("Asia/Beirut")
        val moments = allDay(day("2027-03-28")).momentsOn(beirut)
        assertEquals(LocalDateTime.parse("2027-03-28T01:00"), moments.start.atZone(beirut).toLocalDateTime())
        assertEquals(LocalDateTime.parse("2027-03-29T00:00"), moments.end.atZone(beirut).toLocalDateTime())
    }

    @Test
    fun aZoneThatThePhoneDoesNotKnowCountsAsThePhones() {
        val span = Span(NOV_16, NOV_16, Times(14 * 60, 15 * 60, "Mars/Base"))
        assertNull(zoneOf("Mars/Base"))
        assertEquals(at("2026-11-16T10:00:00Z"), span.momentsOn(TBILISI).start)
        assertEquals(at("2026-11-16T13:00:00Z"), span.momentsOn(BERLIN).start)
        // Every name within the limits of the column is either known or not. None ends the app.
        listOf("+25:00", "+", "GMT+99", "UTC+", "/", "::", "Z", "z", "A").forEach { zoneOf(it) }
    }

    @Test
    fun theTimesInAnotherZoneShowOnlyWhereTheyDiffer() {
        val moments = timed(NOV_16, "14:00", "15:00", BERLIN).momentsOn(TBILISI)
        assertEquals(
            TimesElsewhere(LocalDateTime.parse("2026-11-16T14:00"), LocalDateTime.parse("2026-11-16T15:00"), otherDay = false),
            moments.timesIn(BERLIN, than = TBILISI),
        )
        assertNull("The same clock time in another zone", moments.timesIn(BERLIN, than = ZoneId.of("Europe/Paris")))
        assertEquals("The date differs too", true, moments.timesIn(ZoneId.of("Pacific/Auckland"), than = TBILISI)?.otherDay)
        // Berlin and Tunis show the same time until Berlin's clock jumps, so the start agrees and the end does not.
        val night = Span(day("2027-03-28"), day("2027-03-28"), Times(30, 5 * 60, "Europe/Berlin")).momentsOn(BERLIN)
        assertEquals(LocalDateTime.parse("2027-03-28T04:00"), night.timesIn(ZoneId.of("Africa/Tunis"), than = BERLIN)?.end)
    }

    @Test
    fun todayIsHeldToTheDaysCalendarShows() {
        fun todayAt(date: String) = reading(LocalDateTime.parse("${date}T12:00")).today
        assertEquals(day("2026-11-16"), todayAt("2026-11-16"))
        assertEquals(day("1970-01-01"), todayAt("1969-12-31"))
        assertEquals(day("2100-12-31"), todayAt("2101-01-01"))
    }

    @Test
    fun theDayAndTheTimeAreThoseOfThePhonesZone() {
        val clock = CalendarClock(at("2026-11-16T21:30:00Z").toEpochMilli(), TBILISI)
        assertEquals(LocalDateTime.parse("2026-11-17T01:30"), clock.local)
        assertEquals(day("2026-11-17"), clock.today)
        assertEquals(day("2026-11-16"), clock.copy(zone = ZoneOffset.UTC).today)
    }

    @Test
    fun theStoredDaysReachFrom1970To9999() {
        assertEquals(0..2_932_896, StoredDays.RANGE)
        assertEquals(LocalDate.of(1970, 1, 1), StoredDays.dateOf(0))
        assertEquals(LocalDate.of(9999, 12, 31), StoredDays.dateOf(2_932_896))
        assertEquals(20_773, StoredDays.of(day("2026-11-16")))
    }

    @Test
    fun aMinuteOfTheDayIsAClockTime() {
        assertEquals(time("00:00"), timeOf(0))
        assertEquals(time("23:59"), timeOf(1_439))
        assertEquals(870, time("14:30").minuteOfDay)
    }
}
