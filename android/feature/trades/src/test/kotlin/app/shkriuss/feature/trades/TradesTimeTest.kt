package app.shkriuss.feature.trades

import app.shkriuss.core.testing.TestClock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The clock of the forms and the shown year (docs/apps/trades/spec.md, "The clock or the time zone changes" and "Results", point 1). */
class TradesTimeTest {
    private val clock = TestClock(millis(NOW))
    private var zone: ZoneId = TBILISI
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val now = TradesNow(clock, scope, { zone }) { awaitCancellation() }
    private val year = ShownYear(now)

    @After
    fun close() = scope.cancel()

    private fun clockAt(time: LocalDateTime) = TradesClock(time.toInstant(ZoneOffset.UTC).toEpochMilli(), ZoneOffset.UTC)

    private fun setTo(time: LocalDateTime) {
        clock.nowMillis = millis(time)
        now.check()
    }

    /** The bar as a screen that observes it sees it. */
    private fun bar(): YearBar = runBlocking { year.bar.first() }.also { assertEquals(it, year.current) }

    @Test
    fun aTimeHasColumnsOfWholeMinutes() {
        val time = at("2026-11-12T14:05")
        assertEquals(20_769, time.storedDay)
        assertEquals(845, time.storedMinute)
        assertEquals(time, timeOf(20_769, 845))
        assertEquals(at("1970-01-01T00:00"), timeOf(0, 0))
        assertEquals(at("2100-12-31T23:59"), timeOf(47_846, 1439))
    }

    @Test
    fun theCurrentMinuteHasComeAndTheNextHasNot() {
        val clock = clockAt(NOW)
        assertEquals(at("2026-12-27T10:00"), clock.minute)
        assertFalse(clock.hasNotCome(at("2026-12-27T10:00")))
        assertTrue(clock.hasNotCome(at("2026-12-27T10:01")))
        assertTrue(clock.hasNotCome(at("2026-12-28T00:00")))
    }

    @Test
    fun aClockOutsideTheDaysGivesTheNearerEnd() {
        val before = clockAt(at("1969-07-20T20:17"))
        assertEquals(LocalDate.of(1970, 1, 1), before.today)
        assertEquals(at("1970-01-01T20:17"), before.minute)
        assertFalse(before.hasNotCome(at("1970-01-01T20:17")))
        assertTrue(before.hasNotCome(at("1970-01-01T20:18")))
        val after = clockAt(at("2101-02-03T04:05"))
        assertEquals(at("2100-12-31T04:05"), after.minute)
        assertFalse("The whole last day has come", after.hasNotCome(at("2100-12-31T23:59")))
    }

    @Test
    fun todayIsTheDateInTheZoneOfThePhone() {
        assertEquals(LocalDate.of(2026, 12, 27), now.check().today)
        zone = ZoneId.of("Pacific/Honolulu")
        assertEquals(LocalDate.of(2026, 12, 26), now.check().today)
    }

    @Test
    fun theShownYearFollowsTheClockOnNewYear() {
        assertEquals(YearBar(2026, isThisYear = true), bar())
        setTo(at("2027-01-01T00:00"))
        assertEquals(YearBar(2027, isThisYear = true), bar())
    }

    @Test
    fun aChosenYearStaysUntilItIsThisYear() {
        year.next()
        year.next()
        assertEquals(YearBar(2028, isThisYear = false), bar())
        setTo(at("2027-01-01T00:00"))
        assertEquals(YearBar(2028, isThisYear = false), bar())
        setTo(at("2028-01-01T00:00"))
        assertEquals(YearBar(2028, isThisYear = true), bar())
        setTo(at("2029-01-01T00:00"))
        assertEquals("It follows again", YearBar(2029, isThisYear = true), bar())
    }

    @Test
    fun aMoveBackToThisYearFollowsAgain() {
        year.previous()
        year.next()
        setTo(at("2027-01-01T00:00"))
        assertEquals(YearBar(2027, isThisYear = true), bar())
        year.previous()
        year.thisYear()
        assertEquals(YearBar(2027, isThisYear = true), bar())
    }

    @Test
    fun eachPressMovesOneYearUpToTheEnds() {
        repeat(56) { year.previous() }
        assertEquals(1970, bar().year)
        assertFalse(bar().hasPrevious)
        year.previous()
        assertEquals(1970, bar().year)
        repeat(200) { year.next() }
        assertEquals(2100, bar().year)
        assertFalse(bar().hasNext)
        assertTrue(bar().hasPrevious)
    }
}
