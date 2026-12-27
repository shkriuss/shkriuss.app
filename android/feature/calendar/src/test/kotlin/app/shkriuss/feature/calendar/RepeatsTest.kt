package app.shkriuss.feature.calendar

import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The original days of an event (docs/apps/calendar/spec.md, "Repeats"). The dates are typed from the page. */
class RepeatsTest {
    private fun allDayFrom(start: String, repeat: EventRepeat?, days: Long = 0): Timing =
        Timing(allDay(day(start), day(start).plusDays(days)), repeat)

    private fun Timing.firstDays(count: Int, from: LocalDate = span.startDay): List<String> =
        Repeats.originalDays(this, from).take(count).map { it.toString() }.toList()

    @Test
    fun standupIsOnTheDaysOfTheSpecification() {
        assertEquals(listOf("2026-11-16", "2026-11-19", "2026-11-30", "2026-12-03", "2026-12-14"), STANDUP.firstDays(5))
    }

    @Test
    fun standupSavedWithAStartOnATuesdayStartsOnTheThursday() {
        val tuesday = STANDUP.copy(span = STANDUP.span.startingOn(day("2026-11-17")))
        val saved = Repeats.startingOnAChosenDay(tuesday)
        assertEquals(day("2026-11-19"), saved.span.startDay)
        assertEquals("The end moves with the start", day("2026-11-19"), saved.span.endDay)
        assertEquals(listOf("2026-11-19", "2026-11-30", "2026-12-03"), saved.firstDays(3))
        assertEquals("It starts on a chosen day already", STANDUP, Repeats.startingOnAChosenDay(STANDUP))
        val daily = tuesday.copy(repeat = EventRepeat(RepeatKind.DAILY))
        assertEquals("Only a weekly one has chosen days", daily, Repeats.startingOnAChosenDay(daily))
        assertEquals(once(tuesday.span), Repeats.startingOnAChosenDay(once(tuesday.span)))
    }

    @Test
    fun rentAtTheEndOfAMonthIsOnTheLastDayOfAShorterOne() {
        val rent = allDayFrom("2027-01-31", EventRepeat(RepeatKind.MONTHLY))
        assertEquals(listOf("2027-01-31", "2027-02-28", "2027-03-31", "2027-04-30"), rent.firstDays(4))
        assertEquals("29 in a leap year", listOf("2028-02-29", "2028-03-31"), rent.firstDays(2, from = day("2028-02-01")))
        assertEquals("Asked for from the middle of a month", listOf("2027-04-30"), rent.firstDays(1, from = day("2027-04-01")))
    }

    @Test
    fun a29thOfFebruaryIsOnThe28thOfAYearWithoutIt() {
        val yearly = allDayFrom("2028-02-29", EventRepeat(RepeatKind.YEARLY))
        assertEquals(listOf("2028-02-29", "2029-02-28", "2030-02-28", "2031-02-28", "2032-02-29"), yearly.firstDays(5))
        assertEquals("2100 is no leap year", listOf("2100-02-28"), yearly.firstDays(1, from = day("2100-01-01")))
    }

    @Test
    fun everyCountsFromTheStart() {
        assertEquals(listOf("2026-12-30", "2027-01-02", "2027-01-05"), allDayFrom("2026-12-30", EventRepeat(RepeatKind.DAILY, every = 3)).firstDays(3))
        assertEquals(listOf("2026-11-30", "2027-04-30", "2027-09-30"), allDayFrom("2026-11-30", EventRepeat(RepeatKind.MONTHLY, every = 5)).firstDays(3))
        assertEquals(listOf("2026-11-16", "2125-11-16"), allDayFrom("2026-11-16", EventRepeat(RepeatKind.YEARLY, every = 99)).firstDays(2))
    }

    @Test
    fun theWeeksBeginOnMondaySoASundayBelongsToTheWeekBefore() {
        val everyOther = EventRepeat(RepeatKind.WEEKLY, every = 2, weekdays = setOf(MONDAY, SUNDAY))
        assertEquals(listOf("2026-11-22", "2026-11-30", "2026-12-06"), allDayFrom("2026-11-22", everyOther).firstDays(3))
    }

    @Test
    fun theLastDateIsTheLastDayAnOccurrenceCanStartOn() {
        fun until(last: String) = allDayFrom("2026-11-16", EventRepeat(RepeatKind.DAILY, every = 2, lastDay = day(last)), days = 3).firstDays(9)
        assertEquals(listOf("2026-11-16", "2026-11-18", "2026-11-20"), until("2026-11-20"))
        assertEquals(listOf("2026-11-16", "2026-11-18"), until("2026-11-19"))
        assertEquals(listOf("2026-11-16"), until("2026-11-16"))
    }

    @Test
    fun noOccurrenceEndsAfterTheYear9999() {
        val daily = Timing(allDay(day("9999-12-20"), day("9999-12-22")), EventRepeat(RepeatKind.DAILY, every = 3))
        assertEquals(listOf("9999-12-20", "9999-12-23", "9999-12-26", "9999-12-29"), daily.firstDays(9))
        RepeatKind.entries.forEach { kind ->
            val weekdays = if (kind == RepeatKind.WEEKLY) DayOfWeek.entries.toSet() else emptySet()
            val one = allDayFrom("9999-12-31", EventRepeat(kind, every = 99, weekdays = weekdays))
            assertEquals("$kind", listOf("9999-12-31"), one.firstDays(9))
        }
    }

    @Test
    fun oneThatDoesNotRepeatHasItsStartAlone() {
        val one = once(allDay(NOV_16))
        assertEquals(listOf("2026-11-16"), one.firstDays(3))
        assertEquals(emptyList<String>(), one.firstDays(3, from = day("2026-11-17")))
        assertTrue(Repeats.isOriginalDay(one, NOV_16))
        assertFalse(Repeats.isOriginalDay(one, day("2026-11-17")))
    }

    @Test
    fun aDayIsAnOriginalDayOnlyIfTheRepeatStartsAnOccurrenceOnIt() {
        assertTrue(Repeats.isOriginalDay(STANDUP, day("2026-11-19")))
        assertFalse("Not in the week between", Repeats.isOriginalDay(STANDUP, day("2026-11-23")))
        assertFalse("Not before the start", Repeats.isOriginalDay(STANDUP, day("2026-11-02")))
        assertFalse("Not after the last date", Repeats.isOriginalDay(STANDUP.copy(repeat = STANDUP.repeat?.copy(lastDay = NOV_16)), day("2026-11-19")))
    }

    @Test
    fun aRunOfDaysFarFromTheStartHoldsWhatCountingDayByDayFinds() {
        val starts = listOf("1970-01-01", "1970-01-31", "1972-02-29", "1999-08-30")
        for (start in starts) {
            for (every in listOf(1, 2, 3, 7, 99)) {
                for (kind in RepeatKind.entries) {
                    val weekdays = if (kind == RepeatKind.WEEKLY) setOf(day(start).dayOfWeek, FRIDAY, SUNDAY) else emptySet()
                    val timing = allDayFrom(start, EventRepeat(kind, every, weekdays))
                    for (from in listOf(day(start), day("2026-11-01"), day("2096-02-01"))) {
                        val until = from.plusDays(400)
                        val expected = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= until }.filter { countsOn(timing, it) }.toList()
                        assertEquals("$kind every $every from $start, asked from $from", expected, Repeats.originalDays(timing, from).takeWhile { it <= until }.toList())
                    }
                }
            }
        }
    }

    /** The words of the page, for one day, worked out in another way than the app does: by the distance between the two dates. */
    private fun countsOn(timing: Timing, day: LocalDate): Boolean {
        val start = timing.span.startDay
        val repeat = checkNotNull(timing.repeat)
        if (day < start) return false
        val isOnDayOfMonth = day.dayOfMonth == start.dayOfMonth || (day.dayOfMonth == day.lengthOfMonth() && start.dayOfMonth > day.dayOfMonth)
        val months = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), day.withDayOfMonth(1))
        return when (repeat.kind) {
            RepeatKind.DAILY -> ChronoUnit.DAYS.between(start, day) % repeat.every == 0L
            RepeatKind.WEEKLY -> {
                val mondays = listOf(start, day).map { it.with(TemporalAdjusters.previousOrSame(MONDAY)) }
                day.dayOfWeek in repeat.weekdays && ChronoUnit.WEEKS.between(mondays[0], mondays[1]) % repeat.every == 0L
            }
            RepeatKind.MONTHLY -> isOnDayOfMonth && months % repeat.every == 0L
            RepeatKind.YEARLY -> isOnDayOfMonth && months % (12L * repeat.every) == 0L
        }
    }

    @Test
    fun theDaysFarFromTheStartAreFoundWithoutCountingToThem() {
        // Counted day by day, this would take tens of seconds.
        val timing = allDayFrom("1970-01-01", EventRepeat(RepeatKind.DAILY))
        val started = System.nanoTime()
        repeat(20_000) { assertEquals(LocalDate.of(9_000, 1, 1), Repeats.originalDays(timing, LocalDate.of(9_000, 1, 1)).first()) }
        assertTrue("20,000 searches took ${(System.nanoTime() - started) / 1_000_000} ms", System.nanoTime() - started < 5_000_000_000)
    }

    @Test
    fun aWeeklyOneWithNoChosenDayHasNoDays() {
        // The form asks for one, and no record without one is stored. A form that is open can still ask for its days.
        assertEquals(emptyList<String>(), allDayFrom("2026-11-16", EventRepeat(RepeatKind.WEEKLY)).firstDays(1))
        assertEquals(setOf(MONDAY, THURSDAY), STANDUP.repeat?.weekdays)
    }
}
