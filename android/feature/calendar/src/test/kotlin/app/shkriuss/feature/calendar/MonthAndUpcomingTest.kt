package app.shkriuss.feature.calendar

import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What Month and Upcoming show, the chosen day, and midnight (docs/apps/calendar/spec.md, "Month", "Upcoming" and "The clock or the time zone changes"). */
@RunWith(RobolectricTestRunner::class)
class MonthAndUpcomingTest {
    private val parts = CalendarParts()

    @After
    fun close() = parts.close()

    private fun loaded(month: MonthViewModel): MonthScreen = month.state.await { it.loaded }

    private fun MonthScreen.on(text: String): GridDay = weeks.flatten().single { it.day == day(text) }

    private fun moveClockTo(time: String) {
        parts.clock.nowMillis = millisOf(LocalDateTime.parse(time), parts.zone)
        parts.now.check()
    }

    @Test
    fun theGridHasTheWholeWeeksOfTheMonth() {
        val screen = loaded(parts.month())
        assertEquals(YearMonth.of(2026, 11), screen.days.month)
        assertEquals("From Monday in the UK", listOf(day("2026-10-26"), day("2026-12-06")), listOf(screen.weeks.first().first().day, screen.weeks.last().last().day))
        assertEquals(List(6) { 7 }, screen.weeks.map { it.size })
        assertFalse(screen.on("2026-10-31").inMonth)
        assertTrue(screen.on("2026-11-01").inMonth)
        val fromSunday = loaded(parts.month(Locale.US))
        assertEquals(listOf(day("2026-11-01"), day("2026-12-05")), listOf(fromSunday.weeks.first().first().day, fromSunday.weeks.last().last().day))
    }

    @Test
    fun aDayHasADotForEachOfItsFirstThreeEventsAndItsHolidays() {
        val work = parts.addCalendar("Work", CalendarColour.RED)
        parts.addStandup(work.id)
        parts.add(newEvent("Trip", once(allDay(NOV_16, day("2026-11-17")))))
        parts.add(newEvent("Early", once(timed(NOV_16, "08:00", "09:00"))))
        parts.add(newEvent("Late", once(timed(NOV_16, "20:00", "21:00"))))
        val screen = parts.month().state.await { it.loaded && it.on("2026-11-16").events == 4 }
        assertEquals(listOf(CalendarColour.TEAL, CalendarColour.TEAL, CalendarColour.RED), screen.on("2026-11-16").dots)
        assertEquals(listOf(CalendarColour.TEAL) to 1, screen.on("2026-11-17").let { it.dots to it.events })
        assertEquals(listOf(PublicHoliday.GIORGOBA), screen.on("2026-11-23").holidays)
        assertEquals("The day of another month has its own too", listOf(Feast.ENTRY_INTO_THE_TEMPLE), screen.on("2026-12-04").holidays)
        assertEquals(listOf("Trip", "Early", "Standup", "Late"), screen.chosen?.events?.map { it.occurrence.item.title })
    }

    @Test
    fun aTapChoosesADayAndMovesToItsMonth() {
        val month = parts.month()
        loaded(month)
        assertFalse(month.state.value.showsToday)
        month.choose(day("2026-11-20"))
        val chosen = month.state.await { it.chosen?.day == day("2026-11-20") }
        assertTrue(chosen.showsToday)
        assertEquals(listOf(true, false), listOf(chosen.on("2026-11-16").isToday, chosen.on("2026-11-16").isChosen))
        month.choose(day("2026-12-04"))
        assertEquals(YearMonth.of(2026, 12), month.state.await { it.chosen?.day == day("2026-12-04") }.days.month)
        month.today()
        assertEquals(NOV_16, month.state.await { !it.showsToday }.days.chosen)
    }

    @Test
    fun eachPressMovesOneMonthAndChoosesTheFirstOrToday() {
        val month = parts.month()
        loaded(month)
        month.choose(day("2026-11-20"))
        repeat(3) { month.nextMonth() }
        assertEquals(day("2027-02-01"), month.state.await { it.chosen?.day == day("2027-02-01") }.days.chosen)
        repeat(3) { month.previousMonth() }
        assertEquals("Today in this month", NOV_16, month.state.await { it.chosen?.day == NOV_16 }.days.chosen)
    }

    @Test
    fun theMonthsEndIn1970And2100() {
        val month = parts.month()
        month.choose(day("2100-12-15"))
        val last = month.state.await { it.chosen?.day == day("2100-12-15") }
        assertEquals(listOf(true, false), listOf(last.days.hasPrevious, last.days.hasNext))
        assertFalse(last.on("2101-01-01").canBeChosen)
        month.nextMonth()
        assertEquals("The chosen day stays", day("2100-12-15"), parts.chosenDay.current.chosen)
        month.choose(day("2101-01-01"))
        assertEquals(day("2100-12-15"), parts.chosenDay.current.chosen)
        month.choose(day("1970-01-15"))
        val first = month.state.await { it.chosen?.day == day("1970-01-15") }
        assertEquals(listOf(false, true), listOf(first.days.hasPrevious, first.days.hasNext))
        month.previousMonth()
        assertEquals(day("1970-01-15"), parts.chosenDay.current.chosen)
    }

    @Test
    fun atMidnightTodayMovesAndTheChosenDayIfItWasToday() {
        val month = parts.month()
        loaded(month)
        moveClockTo("2026-11-17T00:00")
        val moved = month.state.await { it.days.today == day("2026-11-17") && it.chosen?.day == day("2026-11-17") }
        assertTrue(moved.on("2026-11-17").isToday)

        month.choose(day("2026-11-19"))
        moveClockTo("2026-11-18T00:00")
        assertEquals("Another day stays chosen", day("2026-11-19"), month.state.await { it.days.today == day("2026-11-18") }.days.chosen)
        moveClockTo("2026-11-19T00:00")
        month.state.await { !it.showsToday }
        moveClockTo("2026-11-20T00:00")
        assertEquals("It became today, so it follows again", day("2026-11-20"), month.state.await { it.days.today == day("2026-11-20") && !it.showsToday }.days.chosen)
    }

    @Test
    fun anotherTimeZoneMovesTheEventsAndMaybeToday() {
        parts.add(newEvent("Call", once(timed(NOV_16, "02:00", "03:00"))))
        parts.clock.nowMillis = millisOf(LocalDateTime.parse("2026-11-16T01:30"))
        parts.now.check()
        val month = parts.month()
        month.state.await { it.loaded && it.on("2026-11-16").events == 1 }
        parts.zone = BERLIN
        parts.now.check()
        val inBerlin = month.state.await { it.days.today == day("2026-11-15") }
        assertEquals(listOf(1, 0), listOf(inBerlin.on("2026-11-15").events, inBerlin.on("2026-11-16").events))
        assertEquals(RowTime.FromTo(time("23:00"), time("00:00")), inBerlin.chosen?.events?.single()?.time)
    }

    @Test
    fun upcomingDropsWhatEndedAndMovesAtMidnight() {
        parts.add(newEvent("Now", once(timed(NOV_16, "09:00", "10:00"))))
        parts.add(newEvent("In a year", once(allDay(day("2027-11-17")))))
        parts.add(newEvent("Tomorrow", once(allDay(day("2026-11-17")))))
        val upcoming = parts.upcoming()
        fun titles(screen: UpcomingScreen) = screen.days.flatMap { it.events }.map { it.occurrence.item.title }
        assertEquals(listOf("Now", "Tomorrow"), titles(upcoming.state.await { it.loaded }))
        moveClockTo("2026-11-16T10:00")
        assertEquals(listOf("Tomorrow"), titles(upcoming.state.await { titles(it).size == 1 }))
        moveClockTo("2026-11-17T00:00")
        val next = upcoming.state.await { it.loaded && it.today == day("2026-11-17") }
        assertEquals(listOf("Tomorrow", "In a year"), titles(next))
        assertFalse(next.nothingToCome)
    }

    @Test
    fun withNoEventUpcomingSaysSoAndShowsTheHolidays() {
        val upcoming = parts.upcoming()
        val screen = upcoming.state.await { it.loaded }
        assertTrue(screen.nothingToCome)
        assertEquals(day("2026-11-23"), screen.days.first().day)
        runBlocking {
            parts.repository.flipShown(ShownGroup.HOLIDAYS)
            parts.repository.flipShown(ShownGroup.FEASTS)
        }
        assertTrue(upcoming.state.await { it.days.isEmpty() }.nothingToCome)
    }
}
