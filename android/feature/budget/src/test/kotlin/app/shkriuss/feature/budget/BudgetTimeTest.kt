package app.shkriuss.feature.budget

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The days and months Budget keeps, today and this month, and the shown
 * month that Month and Entries share (docs/apps/budget/spec.md, "The
 * month bar" and "The clock or the time zone changes").
 */
class BudgetTimeTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @After
    fun stop() {
        scope.cancel()
    }

    @Test
    fun theDaysRunFrom1970To2100() {
        assertEquals(0, Days.of(LocalDate.of(1970, 1, 1)))
        assertEquals(47_846, Days.of(LocalDate.of(2100, 12, 31)))
        assertEquals(0..47_846, Days.RANGE)
        assertEquals(DEC_16, Days.dateOf(Days.of(DEC_16)))
        assertThrows { Days.of(LocalDate.of(1969, 12, 31)) }
        assertThrows { Days.of(LocalDate.of(2101, 1, 1)) }
    }

    @Test
    fun theMonthsRunFromJanuary1970ToDecember2100AndDecember2026Is683() {
        assertEquals(0, Months.of(YearMonth.of(1970, 1)))
        assertEquals(683, Months.of(YearMonth.of(2026, 12)))
        assertEquals(1_571, Months.of(YearMonth.of(2100, 12)))
        assertEquals(YearMonth.of(2026, 12), Months.yearMonthOf(683))
        assertEquals(Days.of(LocalDate.of(2026, 12, 1))..Days.of(LocalDate.of(2026, 12, 31)), Months.daysOf(683))
        assertEquals(Days.of(LocalDate.of(2028, 2, 1))..Days.of(LocalDate.of(2028, 2, 29)), Months.daysOf(Months.of(YearMonth.of(2028, 2))))
        assertThrows { Months.of(YearMonth.of(2101, 1)) }
    }

    @Test
    fun todayIsThePhonesDateInItsZoneAndANewEntryIsDatedTodayOrOnThe1st() {
        val late = BudgetClock(millisOf(LocalDateTime.of(2026, 11, 30, 22, 0)), ZoneId.of("Asia/Tbilisi"))
        assertEquals(LocalDate.of(2026, 12, 1), late.today)
        assertEquals(DECEMBER, late.thisMonth)
        assertEquals(LocalDate.of(2026, 12, 1), late.newEntryDay(DECEMBER))
        val clock = BudgetClock(millisOf(THE_TIME), ZoneOffset.UTC)
        assertEquals(DEC_16, clock.newEntryDay(DECEMBER))
        assertEquals(LocalDate.of(2026, 11, 1), clock.newEntryDay(DECEMBER - 1))
        assertEquals(LocalDate.of(2027, 1, 1), clock.newEntryDay(DECEMBER + 1))
    }

    @Test
    fun aClockSetOutsideTheDaysBudgetKeepsStartsAtTheNearerEnd() {
        val before = BudgetClock(millisOf(LocalDateTime.of(1969, 7, 20, 20, 17)), ZoneOffset.UTC)
        assertEquals(Days.FIRST, before.today)
        assertEquals(0, before.thisMonth)
        val after = BudgetClock(millisOf(LocalDateTime.of(2150, 1, 1, 0, 0)), ZoneOffset.UTC)
        assertEquals(Days.LAST, after.today)
        assertEquals(1_571, after.thisMonth)
    }

    @Test
    fun theClockOfTheScreensReadsAgainAtTheNextWholeMinuteWhileItIsObserved() = runBlocking {
        val clock = clockAt(LocalDateTime.of(2026, 12, 31, 23, 59, 15))
        val waits = Channel<Long>(Channel.UNLIMITED)
        val waitEnds = Channel<Unit>(Channel.UNLIMITED)
        val now = BudgetNow(clock, scope, { ZoneOffset.UTC }) { millis ->
            waits.send(millis)
            waitEnds.receive()
        }
        scope.launch { now.reading.collect {} }
        assertEquals(45_000L, withTimeout(5_000) { waits.receive() })
        assertEquals(DECEMBER, now.reading.value.thisMonth)

        clock.setTo(LocalDateTime.of(2027, 1, 1, 0, 0))
        waitEnds.send(Unit)

        assertEquals(60_000L, withTimeout(5_000) { waits.receive() })
        assertEquals(DECEMBER + 1, now.reading.value.thisMonth)
    }

    @Test
    fun theShownMonthStartsOnThisMonthAndEachPressMovesOneMonth() {
        val clock = clockAt()
        val now = BudgetNow(clock, scope, { ZoneOffset.UTC }) { awaitCancellation() }
        val shown = ShownMonth(now)
        val bar = shown.bar.stateIn(scope, SharingStarted.Eagerly, null)
        assertEquals(MonthBar(DECEMBER, isThisMonth = true), bar.value)

        shown.previous()
        shown.previous()
        assertEquals(MonthBar(DECEMBER - 2, isThisMonth = false), bar.value)
        shown.next()
        shown.next()
        assertEquals(MonthBar(DECEMBER, isThisMonth = true), bar.value)
        shown.next()
        assertEquals(MonthBar(DECEMBER + 1, isThisMonth = false), bar.value)
        shown.thisMonth()
        assertEquals(MonthBar(DECEMBER, isThisMonth = true), bar.value)
    }

    @Test
    fun aShownMonthThatWasThisMonthFollowsTheClockAndAChosenOneStays() {
        val clock = clockAt(LocalDateTime.of(2026, 12, 31, 23, 59))
        val now = BudgetNow(clock, scope, { ZoneOffset.UTC }) { awaitCancellation() }
        val shown = ShownMonth(now)
        val bar = shown.bar.stateIn(scope, SharingStarted.Eagerly, null)

        clock.setTo(LocalDateTime.of(2027, 1, 1, 0, 0))
        now.check()
        assertEquals(MonthBar(DECEMBER + 1, isThisMonth = true), bar.value)

        shown.previous()
        clock.setTo(LocalDateTime.of(2027, 2, 1, 0, 0))
        now.check()
        assertEquals("A chosen month stays", MonthBar(DECEMBER, isThisMonth = false), bar.value)

        // The clock is set back into the chosen month: it is this month, and follows from now on.
        clock.setTo(LocalDateTime.of(2026, 12, 20, 12, 0))
        now.check()
        assertEquals(MonthBar(DECEMBER, isThisMonth = true), bar.value)
        clock.setTo(LocalDateTime.of(2027, 3, 1, 0, 0))
        now.check()
        assertEquals(MonthBar(DECEMBER + 3, isThisMonth = true), bar.value)
    }

    @Test
    fun atEitherEndTheButtonIsOffAndAPressDoesNothing() {
        val clock = clockAt(LocalDateTime.of(1970, 1, 10, 12, 0))
        val now = BudgetNow(clock, scope, { ZoneOffset.UTC }) { awaitCancellation() }
        val shown = ShownMonth(now)
        val bar = shown.bar.stateIn(scope, SharingStarted.Eagerly, null)
        assertFalse(bar.value!!.hasPrevious)
        assertTrue(bar.value!!.hasNext)
        shown.previous()
        assertEquals(MonthBar(0, isThisMonth = true), bar.value)

        clock.setTo(LocalDateTime.of(2100, 12, 31, 12, 0))
        now.check()
        assertFalse(bar.value!!.hasNext)
        shown.next()
        assertEquals(MonthBar(1_571, isThisMonth = true), bar.value)
    }

    private fun assertThrows(action: () -> Unit) {
        try {
            action()
        } catch (_: IllegalArgumentException) {
            return
        }
        throw AssertionError("Expected an IllegalArgumentException")
    }
}
