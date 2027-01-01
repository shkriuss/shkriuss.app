package app.shkriuss.feature.photos

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The clock time of a photo, and its limits (docs/apps/photos/spec.md, "The time of a photo" and "Table `photo`"). */
class ClockTimeTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")

    @Test
    fun itIsWhatTheClockShowedThereAndNotTheMoment() {
        val moment = Instant.parse("2026-12-24T18:30:00.250Z").toEpochMilli()
        assertEquals(clockTime("2026-12-25T03:30:00.250"), ClockTime.at(moment, tokyo))
        assertEquals(clockTime("2026-12-24T18:30:00.250"), ClockTime.at(moment, ZoneOffset.UTC))
        assertEquals("Summer time counts", clockTime("2026-07-01T14:00:00"), ClockTime.at(Instant.parse("2026-07-01T12:00:00Z").toEpochMilli(), ZoneId.of("Europe/Berlin")))
    }

    @Test
    fun itGoesFromTheYear1800ToTheYear9999() {
        assertEquals(ClockTime.FIRST, clockTime("1800-01-01T00:00:00"))
        assertEquals(ClockTime.LAST, clockTime("9999-12-31T23:59:59.999"))
        assertTrue(ClockTime.allows(ClockTime.FIRST) && ClockTime.allows(ClockTime.LAST))
        assertFalse(ClockTime.allows(ClockTime.FIRST - 1) || ClockTime.allows(ClockTime.LAST + 1))
        assertNull(ClockTime.of(LocalDateTime.parse("1799-12-31T23:59:59")))
        assertNull("It is the year 10000 there", ClockTime.at(ClockTime.LAST, tokyo))
        listOf(Long.MIN_VALUE, Long.MAX_VALUE).forEach { assertNull(ClockTime.at(it, tokyo)) }
    }

    @Test
    fun aDayGoesFromMidnightToMidnightAlsoBefore1970() {
        mapOf(
            "2026-12-24T00:00:00" to "2026-12-24",
            "2026-12-24T23:59:59.999" to "2026-12-24",
            "1969-12-31T23:59:59.999" to "1969-12-31",
            "1800-01-01T00:00:00" to "1800-01-01",
        ).forEach { (time, day) -> assertEquals(time, LocalDate.parse(day), ClockTime.dayOf(clockTime(time))) }
        assertEquals(LocalDateTime.parse("1912-04-15T02:20:00"), ClockTime.dateTimeOf(clockTime("1912-04-15T02:20:00")))
    }

    /** These numbers are in the database of every phone. */
    @Test
    fun whereATimeComesFromKeepsItsNumber() {
        assertEquals(listOf(TakenFrom.PHOTO, TakenFrom.FILE, TakenFrom.ADDED, TakenFrom.USER), (0..3).map(TakenFrom::of))
        assertEquals(listOf(0, 1, 2, 3), TakenFrom.entries.map { it.stored })
    }
}
