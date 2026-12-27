package app.shkriuss.feature.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fields of the event form and the rules between them (docs/apps/calendar/spec.md, "The event form"). */
class EventFieldsTest {
    /** A new event of today, at 10:00 to 11:00, with a title. */
    private val fields = EventFields.ofANewEvent(NOV_16, reading()).copy(title = "Dentist")

    private fun startOf(day: LocalDate, now: LocalDateTime): Pair<LocalDateTime, LocalDateTime> =
        EventFields.ofANewEvent(day, reading(now)).let { it.startDay.atTime(it.startTime) to it.endDay.atTime(it.endTime) }

    @Test
    fun aNewEventStartsAtTheNextFullHourOfTodayAndAtNineOnAnotherDay() {
        fun oneHourFrom(start: String) = LocalDateTime.parse(start).let { it to it.plusHours(1) }
        assertEquals(oneHourFrom("2026-11-16T10:00"), startOf(NOV_16, LocalDateTime.parse("2026-11-16T09:30")))
        assertEquals("On the full hour, the next one", oneHourFrom("2026-11-16T10:00"), startOf(NOV_16, LocalDateTime.parse("2026-11-16T09:00")))
        assertEquals("From 23:00 on, tomorrow 00:00", oneHourFrom("2026-11-17T00:00"), startOf(NOV_16, LocalDateTime.parse("2026-11-16T23:15")))
        assertEquals("It can end tomorrow", oneHourFrom("2026-11-16T23:00"), startOf(NOV_16, LocalDateTime.parse("2026-11-16T22:01")))
        assertEquals(oneHourFrom("2026-11-20T09:00"), startOf(day("2026-11-20"), THE_TIME))
    }

    @Test
    fun aNewEventHasTheDefaultsOfTheSpecification() {
        val new = EventFields.ofANewEvent(NOV_16, reading(zone = BERLIN))
        assertEquals(listOf("", "", "", MY_CALENDAR, false, "Europe/Berlin", null, null), listOf(new.title, new.place, new.note, new.calendarId, new.allDay, new.zone, new.repeat, new.lastDay))
        assertEquals(listOf(15), new.reminders)
        assertEquals("On the day at 09:00", listOf(-540), new.withAllDay(true).reminders)
    }

    @Test
    fun aNewEventStaysInTheDaysThatCanBeChosen() {
        val last = startOf(day("2100-12-31"), LocalDateTime.parse("2100-12-31T23:30"))
        assertEquals(LocalDateTime.parse("2100-12-31T23:59") to LocalDateTime.parse("2100-12-31T23:59"), last)
        val late = startOf(day("2100-12-31"), LocalDateTime.parse("2105-01-01T10:00"))
        assertEquals("Today is held to 2100 and is not this day", LocalDateTime.parse("2100-12-31T09:00"), late.first)
    }

    @Test
    fun aNewStartMovesTheEndSoTheLengthStays() {
        val night = fields.copy(startTime = time("22:00"), endDay = day("2026-11-17"), endTime = time("01:30"))
        val later = night.withStartTime(time("23:00"))
        assertEquals(day("2026-11-17") to time("02:30"), later.endDay to later.endTime)
        val earlier = night.withStartTime(time("20:00"))
        assertEquals("The end can move to the day before", day("2026-11-16") to time("23:30"), earlier.endDay to earlier.endTime)
        val moved = night.withStartDay(day("2026-12-31"))
        assertEquals(day("2027-01-01") to time("01:30"), moved.endDay to moved.endTime)
        assertEquals("The start stays when the end moves", night.startDay, night.withEndDay(day("2026-11-19")).startDay)
    }

    @Test
    fun theDaysAreHeldTo1970And2100() {
        assertEquals(ShownDays.LAST, fields.withStartDay(day("2150-01-01")).startDay)
        assertEquals(ShownDays.FIRST, fields.withEndDay(day("1950-01-01")).endDay)
        val long = fields.copy(endDay = day("2026-11-20")).withStartDay(day("2100-12-30"))
        assertEquals("The end is held too", ShownDays.LAST, long.endDay)
        assertNull(long.problems.end)
        val last = fields.copy(startDay = ShownDays.LAST, endDay = ShownDays.LAST).withStartTime(time("23:30"))
        assertEquals(ShownDays.LAST to time("23:59"), last.endDay to last.endTime)
    }

    @Test
    fun allDayTurnedOnAndBackShowsWhatWasThere() {
        val night = fields.copy(startTime = time("20:00"), endDay = day("2026-11-18"), endTime = time("00:00"), timedReminders = listOf(0, 60))
        val allDay = night.withAllDay(true)
        assertEquals("One that ends at 00:00 is not on the day that begins then", allDay(NOV_16, day("2026-11-17")), allDay.span)
        assertEquals(listOf(-540), allDay.reminders)
        assertEquals(night, allDay.withAllDay(false))
        assertEquals(allDay, allDay.withAllDay(true))
        val changed = allDay.withReminder(900).withAllDay(false)
        assertEquals("The old ones return", listOf(0, 60), changed.reminders)
        assertEquals(listOf(-540, 900), changed.withAllDay(true).reminders)
        val sameDay = fields.copy(startTime = time("00:00"), endTime = time("00:00")).withAllDay(true)
        assertEquals("One with no length stays on its day", allDay(NOV_16), sameDay.span)
    }

    @Test
    fun theRulesOfTheTextsShowUnderTheirFields() {
        assertEquals(FormProblems(title = TextProblem.EMPTY), fields.copy(title = "  ").problems)
        assertEquals(TextProblem.TOO_LONG, fields.copy(title = "t".repeat(201)).problems.title)
        assertEquals(TextProblem.TOO_LONG, fields.copy(place = "p".repeat(201)).problems.place)
        assertEquals(TextProblem.TOO_LONG, fields.copy(note = "n".repeat(2_001)).problems.note)
        assertFalse(fields.problems.any)
    }

    @Test
    fun theEndIsNotBeforeTheStartAndNotTooLate() {
        assertNull(fields.copy(endTime = fields.startTime).problems.end)
        assertEquals(EndProblem.BEFORE_START, fields.copy(endTime = time("09:59")).problems.end)
        assertEquals(EndProblem.BEFORE_START, fields.copy(endDay = day("2026-11-15")).problems.end)
        assertNull("The hidden times do not count", fields.copy(allDay = true, endTime = time("00:00")).problems.end)
        assertEquals(EndProblem.BEFORE_START, fields.copy(allDay = true, endDay = day("2026-11-15")).problems.end)
        assertNull(fields.copy(endDay = NOV_16.plusDays(366)).problems.end)
        assertEquals(EndProblem.TOO_LONG, fields.copy(endDay = NOV_16.plusDays(367)).problems.end)
        val daily = fields.withRepeat(RepeatKind.DAILY)
        assertNull(daily.copy(endDay = NOV_16.plusDays(31)).problems.end)
        assertEquals(EndProblem.TOO_LONG_FOR_A_REPEAT, daily.copy(endDay = NOV_16.plusDays(32)).problems.end)
    }

    @Test
    fun everyIsANumberFrom1To99() {
        val daily = fields.withRepeat(RepeatKind.DAILY)
        listOf("1", "99", " 7 ").forEach { assertFalse(it, daily.copy(every = it).problems.every) }
        listOf("", "0", "100", "-1", "1.5", "two", "99999999999").forEach { assertTrue(it, daily.copy(every = it).problems.every) }
        assertFalse("It does not show without a repeat", fields.copy(every = "").problems.any)
        assertNull(daily.copy(every = "").timing)
        assertEquals(7, daily.copy(every = " 7 ").timing?.repeat?.every)
    }

    @Test
    fun everyWeekStartsWithTheDayOfTheStartAndNeedsADay() {
        val weekly = fields.withRepeat(RepeatKind.WEEKLY)
        assertEquals(setOf(DayOfWeek.MONDAY), weekly.weekdays)
        val both = weekly.withWeekday(DayOfWeek.THURSDAY, chosen = true)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), both.weekdays)
        assertEquals("The same choice again changes nothing", both, both.withRepeat(RepeatKind.WEEKLY))
        val none = weekly.withWeekday(DayOfWeek.MONDAY, chosen = false)
        assertTrue(none.problems.weekdays)
        assertNull(none.timing)
        assertEquals(emptySet<DayOfWeek>(), both.withRepeat(RepeatKind.MONTHLY).weekdays)
        assertEquals("Only Every week has the chips", fields, fields.withWeekday(DayOfWeek.MONDAY, chosen = true))
    }

    @Test
    fun saveMovesTheStartToAChosenDayAndTheLineDatesShowsIt() {
        val tuesday = fields.withRepeat(RepeatKind.WEEKLY).copy(every = "2", weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)).withStartDay(day("2026-11-17"))
        assertEquals(FirstDates(listOf(day("2026-11-19"), day("2026-11-30"), day("2026-12-03")), hasMore = true), tuesday.firstDates)
        assertEquals(day("2026-11-19"), tuesday.timing?.span?.startDay)
        assertEquals("The field keeps what was picked", day("2026-11-17"), tuesday.startDay)
        assertTrue("The last date is before the start that Save writes", tuesday.copy(lastDay = day("2026-11-18")).problems.lastDay)
        assertFalse(tuesday.copy(lastDay = day("2026-11-19")).problems.lastDay)
    }

    @Test
    fun theLineDatesEndsWithTheRepeat() {
        val daily = fields.withRepeat(RepeatKind.DAILY)
        assertEquals(FirstDates(listOf(NOV_16, day("2026-11-17")), hasMore = false), daily.copy(lastDay = day("2026-11-17")).firstDates)
        assertEquals(FirstDates(listOf(NOV_16, day("2026-11-17"), day("2026-11-18")), hasMore = false), daily.copy(lastDay = day("2026-11-18")).firstDates)
        assertEquals("No date after 2100", listOf(day("2100-12-31")), daily.withStartDay(day("2100-12-31")).firstDates.days)
        assertEquals(FirstDates(), fields.firstDates)
        assertEquals(FirstDates(), daily.copy(every = "x").firstDates)
        assertEquals(FirstDates(), daily.copy(endDay = day("2026-11-01")).firstDates)
    }

    @Test
    fun aLastDateStartsOneYearAfterTheStart() {
        val daily = fields.withRepeat(RepeatKind.DAILY)
        assertEquals(day("2027-11-16"), daily.withALastDay().lastDay)
        assertEquals(ShownDays.LAST, daily.withStartDay(day("2100-06-01")).withALastDay().lastDay)
        assertTrue(daily.copy(lastDay = day("2026-11-15")).problems.lastDay)
        assertFalse(daily.copy(lastDay = NOV_16).problems.any)
    }

    @Test
    fun atMostThreeRemindersOfTheChoicesInOrder() {
        val three = fields.withReminder(0).withReminder(10_080)
        assertEquals(listOf(0, 15, 10_080), three.reminders)
        assertEquals(emptyList<Int>(), three.reminderChoices)
        assertEquals(three, three.withReminder(60))
        assertEquals("One that is taken, or no choice", fields, fields.withReminder(15).withReminder(45))
        assertEquals(listOf(0, 5, 10, 30, 60, 120, 1_440, 2_880, 10_080), fields.reminderChoices)
        assertEquals(listOf(360, 900, 2_340, 9_540), fields.withAllDay(true).reminderChoices)
        assertEquals(emptyList<Int>(), fields.withoutReminder(15).reminders)
        assertEquals("A stored one that is no choice can go", listOf(15), fields.copy(timedReminders = listOf(15, 45)).withoutReminder(45).reminders)
    }

    @Test
    fun aStoredEventOpensAsItIs() {
        val row = item("Standup", STANDUP.copy(repeat = STANDUP.repeat?.copy(lastDay = day("2027-06-30"))), calendarId = "work").copy(place = "Room 2", note = "News")
        val opened = EventFields.of(row, row.timing, listOf(0, 45), phoneZone = "Europe/Berlin")
        assertEquals(row.timing, opened.timing)
        assertEquals(listOf("Standup", "Room 2", "News", "work", listOf(0, 45), "2"), listOf(opened.title, opened.place, opened.note, opened.calendarId, opened.reminders, opened.every))
        assertFalse(opened.problems.any)
        val trip = EventFields.of(row, once(allDay(NOV_16, day("2026-11-20"))), listOf(900), phoneZone = "Europe/Berlin")
        assertEquals(once(allDay(NOV_16, day("2026-11-20"))), trip.timing)
        assertEquals("Turned off, it is in the phone's zone", Times(540, 600, "Europe/Berlin"), trip.withAllDay(false).span.times)
        assertEquals(listOf(15), trip.withAllDay(false).reminders)
    }

    @Test
    fun whatIsHiddenDoesNotCountAsAChange() {
        assertTrue(fields.withRepeat(RepeatKind.DAILY).copy(every = "9", lastDay = NOV_16).withRepeat(null).showsTheSameAs(fields))
        assertTrue(fields.withAllDay(true).withAllDay(false).showsTheSameAs(fields))
        assertFalse(fields.copy(note = "a").showsTheSameAs(fields))
        assertFalse(fields.withRepeat(RepeatKind.DAILY).showsTheSameAs(fields))
        assertFalse(fields.withoutReminder(15).showsTheSameAs(fields))
        assertFalse(fields.copy(zone = "Europe/Berlin").showsTheSameAs(fields))
    }

    @Test
    fun theWordsUnderAFieldFollowWhatIsTypedAndNoOtherWordsCome() {
        val shown = FormProblems(title = TextProblem.EMPTY, every = true)
        assertEquals(FormProblems(title = TextProblem.TOO_LONG, every = true), shown.following(FormProblems(title = TextProblem.TOO_LONG, place = TextProblem.TOO_LONG, every = true, weekdays = true)))
        assertEquals(FormProblems(), shown.following(FormProblems()))
    }

    @Test
    fun everyFieldThatPassesTheRulesCanBeStored() {
        val kinds = listOf(null) + RepeatKind.entries
        for (kind in kinds) {
            for (allDay in listOf(false, true)) {
                for (days in listOf(0L, 31L, 366L)) {
                    val now = fields.copy(endDay = NOV_16.plusDays(days), lastDay = day("2027-01-01")).withRepeat(kind).withAllDay(allDay).withReminder(900)
                    if (now.problems.any) continue
                    val event = NewEvent(MY_CALENDAR, now.title, "", "", checkNotNull(now.timing), now.reminders)
                    val row = event.toRow(fields("10000000-0000-4000-8000-000000000001"), 1)
                    assertTrue("$kind, all day $allDay, $days days", CalendarRules.isStored(row))
                    assertEquals(event.timing, row.timing)
                }
            }
        }
    }
}
