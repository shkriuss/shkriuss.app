package app.shkriuss.feature.meals

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Today's date and the current minute (docs/apps/meals/spec.md, "Today",
 * point 5, "A day", point 2, "The meal form", rule 2, and "The clock or
 * the time zone changes").
 */
class MealsTodayTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = clockAt(LocalDateTime.of(2026, 12, 16, 9, 30))
    private val pauses = Channel<Long>(Channel.UNLIMITED)
    private val endPause = Channel<Unit>(Channel.UNLIMITED)

    @Volatile
    private var zone: ZoneId = ZoneOffset.UTC

    private val today = MealsToday(clock, scope, { zone }) { millis ->
        pauses.send(millis)
        endPause.receive()
    }

    @After
    fun close() = scope.cancel()

    /** The next pause that began. With a time limit: a clock that stops reading fails the test, and does not hang it. */
    private suspend fun nextPause(): Long = withTimeout(5_000) { pauses.receive() }

    @Test
    fun whileObservedItReadsTheClockAtEachWholeMinuteSoTodayMovesAtMidnight() = runBlocking {
        val observer = scope.launch { today.reading.collect {} }
        // 09:30 sharp: the next read is a minute away.
        assertEquals(60_000L, nextPause())

        clock.setTo(LocalDateTime.of(2026, 12, 16, 23, 59, 30))
        endPause.send(Unit)
        assertEquals("23:59:30: half a minute to the next", 30_000L, nextPause())
        assertEquals(DEC_16, today.reading.value.today)

        clock.setTo(LocalDateTime.of(2026, 12, 17, 0, 0))
        endPause.send(Unit)
        nextPause()
        assertEquals(LocalDate.of(2026, 12, 17), today.reading.value.today)
        observer.cancel()
    }

    @Test
    fun aChangedZoneShowsAtTheNextRead() = runBlocking {
        val observer = scope.launch { today.reading.collect {} }
        nextPause()

        zone = ZoneId.of("Asia/Tbilisi")
        endPause.send(Unit)
        nextPause()

        assertEquals(ZoneId.of("Asia/Tbilisi"), today.reading.value.zone)
        assertEquals("09:30 UTC is 13:30 in Tbilisi", 13 * 60 + 30, today.reading.value.minuteOfDay)
        observer.cancel()
    }

    @Test
    fun theWaitIsAtLeastASecond() = runBlocking {
        clock.setTo(LocalDateTime.of(2026, 12, 16, 9, 30, 59, 600_000_000))
        val observer = scope.launch { today.reading.collect {} }

        assertEquals(1_000L, nextPause())
        observer.cancel()
    }

    @Test
    fun checkReadsTheClockAtOnce() {
        clock.setTo(LocalDateTime.of(2026, 12, 17, 7, 0))
        zone = ZoneId.of("Asia/Tbilisi")

        val reading = today.check()

        assertEquals(reading, today.reading.value)
        assertEquals(LocalDate.of(2026, 12, 17), reading.today)
        assertEquals(11 * 60, reading.minuteOfDay)
    }

    @Test
    fun aNewMealStartsNowOnTodayAndAtNoonOnAnEarlierDay() {
        val reading = MealsClock(millisOf(THE_TIME), ZoneOffset.UTC)

        assertEquals(DayTime(DEC_16, FIVE_PAST_ONE), reading.newMealStart(null))
        assertEquals(DayTime(DEC_16, FIVE_PAST_ONE), reading.newMealStart(DEC_16))
        assertEquals(DayTime(LocalDate.of(2026, 12, 10), 12 * 60), reading.newMealStart(LocalDate.of(2026, 12, 10)))
        assertEquals("A later day, shown only after the clock went back: today, now", DayTime(DEC_16, FIVE_PAST_ONE), reading.newMealStart(LocalDate.of(2026, 12, 20)))
    }

    @Test
    fun aTimeIsLaterOnlyAfterTheCurrentMinute() {
        val reading = MealsClock(millisOf(THE_TIME.plusSeconds(40)), ZoneOffset.UTC)

        assertFalse(reading.isLater(DayTime(DEC_16, FIVE_PAST_ONE)))
        assertFalse(reading.isLater(DayTime(DEC_16, 0)))
        assertFalse(reading.isLater(DayTime(LocalDate.of(2026, 12, 15), 1_439)))
        assertTrue(reading.isLater(DayTime(DEC_16, FIVE_PAST_ONE + 1)))
        assertTrue(reading.isLater(DayTime(LocalDate.of(2026, 12, 17), 0)))
    }

    @Test
    fun aClockOutsideTheDaysMealsKeepsGivesTheNearerEnd() {
        val early = MealsClock(millisOf(LocalDateTime.of(1969, 12, 31, 23, 0)), ZoneOffset.UTC)
        val late = MealsClock(millisOf(LocalDateTime.of(10_000, 1, 1, 0, 0)), ZoneOffset.UTC)

        assertEquals(MealDays.FIRST, early.today)
        assertEquals(MealDays.LAST, late.today)
    }

    @Test
    fun daysAndTimesSortByDayThenMinute() {
        val times = listOf(
            DayTime(DEC_16, 600),
            DayTime(LocalDate.of(2026, 12, 15), 1_000),
            DayTime(DEC_16, 30),
        )

        assertEquals(
            listOf(DayTime(LocalDate.of(2026, 12, 15), 1_000), DayTime(DEC_16, 30), DayTime(DEC_16, 600)),
            times.sorted(),
        )
    }
}
