package app.shkriuss.feature.repairs

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Today, a time that has passed, and the next one that **Add a next one** fills in (docs/apps/repairs/spec.md, "The next one"). */
class PhoneNowTest {
    private fun at(moment: String, zone: String = "Z") = PhoneReading(Instant.parse(moment).toEpochMilli(), ZoneId.of(zone), Locale.UK)

    @Test
    fun todayIsTheDateOfThePhonesTimeZoneHeldTo1970To9999() {
        assertEquals(LocalDate.of(2026, 12, 24), at("2026-12-24T21:00:00Z").today)
        assertEquals(LocalDate.of(2026, 12, 25), at("2026-12-24T21:00:00Z", "Asia/Tbilisi").today)
        assertEquals(LocalDate.EPOCH, at("1969-06-01T00:00:00Z").today)
        assertEquals("West of Greenwich at the first moment", LocalDate.EPOCH, at("1970-01-01T00:00:00Z", "America/New_York").today)
        assertEquals(LocalDate.of(9999, 12, 31), PhoneReading(Instant.parse("9999-12-31T23:00:00Z").toEpochMilli() + 86_400_000, ZoneOffset.UTC, Locale.UK).today)
    }

    @Test
    fun aTimeHasPassedFromItsOwnMinuteOn() {
        val nine = NextOne(TODAY, 540)
        assertFalse(at("2026-12-24T08:59:59.999Z").hasPassed(nine))
        assertTrue("Not later than the current minute", at("2026-12-24T09:00:00Z").hasPassed(nine))
        assertTrue(at("2026-12-25T00:00:00Z").hasPassed(nine))
        assertFalse("Nine in Georgia comes first", at("2026-12-24T04:59:59Z", "Asia/Tbilisi").hasPassed(nine))
        assertTrue(at("2026-12-24T05:00:00Z", "Asia/Tbilisi").hasPassed(nine))
    }

    @Test
    fun aTimeThatDoesNotExistIsLaterByTheJump() {
        // In Berlin, 02:00 to 03:00 is missing on 28 March 2027. 02:30 stands for 03:30, 01:30 UTC.
        val missing = NextOne(LocalDate.of(2027, 3, 28), 150)
        assertFalse(at("2027-03-28T01:29:59Z", "Europe/Berlin").hasPassed(missing))
        assertTrue(at("2027-03-28T01:30:00Z", "Europe/Berlin").hasPassed(missing))
    }

    @Test
    fun ofATimeThatComesTwiceTheFirstCounts() {
        // 02:30 comes at 00:30 UTC and again at 01:30 UTC on 31 October 2027.
        val twice = NextOne(LocalDate.of(2027, 10, 31), 150)
        assertFalse(at("2027-10-31T00:29:59Z", "Europe/Berlin").hasPassed(twice))
        assertTrue(at("2027-10-31T00:30:00Z", "Europe/Berlin").hasPassed(twice))
    }

    @Test
    fun aNextOneIsOverdueFromTheDayAfter() {
        val next = NextOne(TODAY, 540)
        assertFalse(at("2026-12-24T23:59:59Z").isOverdue(next))
        assertTrue(at("2026-12-25T00:00:00Z").isOverdue(next))
    }

    @Test
    fun theNextOneStartsAYearAfterTheEntryAtNine() {
        assertEquals(NEXT_YEAR, NextOnes.after(TODAY, TODAY))
        val lastMonth = TODAY.minusMonths(1)
        assertEquals(NextOne(LocalDate.of(2027, 11, 24), 540), NextOnes.after(lastMonth, TODAY))
        assertEquals("29 February", NextOne(LocalDate.of(2029, 2, 28), 540), NextOnes.after(LocalDate.of(2028, 2, 29), LocalDate.of(2028, 3, 1)))
    }

    @Test
    fun aYearAfterAnOldEntryIsAYearAfterToday() {
        assertEquals("Not later than today", NEXT_YEAR, NextOnes.after(TODAY.minusYears(1), TODAY))
        assertEquals(NextOne(TODAY.plusDays(1), 540), NextOnes.after(TODAY.minusYears(1).plusDays(1), TODAY))
        assertEquals(NEXT_YEAR, NextOnes.after(LocalDate.of(1999, 1, 1), TODAY))
        assertEquals("The clock went back", NextOne(TODAY.plusYears(3), 540), NextOnes.after(TODAY.plusYears(2), TODAY))
    }

    @Test
    fun noNextOneIsSetAfter2100() {
        val last = LocalDate.of(2100, 12, 31)
        assertEquals(NextOne(last, 540), NextOnes.after(LocalDate.of(2100, 5, 1), LocalDate.of(2100, 5, 1)))
        assertEquals(NextOne(last, 540), NextOnes.after(last, last))
        assertTrue(NextOnes.canBeSet(last))
        assertFalse(NextOnes.canBeSet(last.plusDays(1)))
    }
}
