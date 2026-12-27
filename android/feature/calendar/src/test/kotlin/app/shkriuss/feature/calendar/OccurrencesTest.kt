package app.shkriuss.feature.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which occurrences there are, and on which days (docs/apps/calendar/spec.md, "A day" and "One occurrence alone"). */
class OccurrencesTest {
    private val auckland = ZoneId.of("Pacific/Auckland")
    private val honolulu = ZoneId.of("Pacific/Honolulu")

    private fun CalendarRecords.days(first: LocalDate, last: LocalDate, phone: ZoneId = TBILISI): List<String> =
        Occurrences.between(this, first, last, phone).map { "${it.item.id} ${it.firstDay}" + if (it.lastDay == it.firstDay) "" else " to ${it.lastDay}" }

    private fun CalendarRecords.inNovember(phone: ZoneId = TBILISI): List<String> = days(day("2026-11-01"), day("2026-11-30"), phone)

    @Test
    fun aRepeatingEventIsOnEachOriginalDayWithNoRecordOfItsOwn() {
        val standup = item("standup", STANDUP)
        assertEquals(listOf("standup 2026-11-16", "standup 2026-11-19", "standup 2026-11-30"), recordsOf(listOf(standup)).inNovember())
        val cancelled = recordsOf(listOf(standup), cancelled = mapOf("standup" to setOf(day("2026-11-19"))))
        assertEquals(listOf("standup 2026-11-16", "standup 2026-11-30"), cancelled.inNovember())
        val moved = recordsOf(listOf(standup), listOf(changedItem("moved", "standup", day("2026-11-19"), timed(day("2026-11-20"), "10:00", "11:00"))))
        assertEquals(listOf("standup 2026-11-16", "moved 2026-11-20", "standup 2026-11-30"), moved.inNovember())
    }

    @Test
    fun aRecordOfADayThatIsNoOriginalDayHidesNothingAndAChangedOneShows() {
        val records = recordsOf(
            listOf(item("standup", STANDUP)),
            listOf(changedItem("left", "standup", day("2026-11-17"), timed(day("2026-11-17"), "08:00", "09:00"))),
            cancelled = mapOf("standup" to setOf(day("2026-11-18"))),
        )
        assertEquals(listOf("standup 2026-11-16", "left 2026-11-17", "standup 2026-11-19", "standup 2026-11-30"), records.inNovember())
    }

    @Test
    fun aChangedOccurrenceWithoutItsEventShowsInMyCalendar() {
        val alone = changedItem("alone", "gone", NOV_16, allDay(NOV_16))
        assertEquals(listOf("alone 2026-11-16"), recordsOf(emptyList(), listOf(alone)).inNovember())
        assertNull(Occurrences.between(recordsOf(emptyList(), listOf(alone)), NOV_16, NOV_16, TBILISI).single().calendar)
    }

    @Test
    fun anEventThatDoesNotRepeatShowsWhateverRecordsItsDaysHave() {
        val dentist = item("dentist", once(timed(NOV_16, "14:00", "15:00")))
        val records = recordsOf(listOf(dentist), listOf(changedItem("changed", "dentist", NOV_16, allDay(NOV_16))), cancelled = mapOf("dentist" to setOf(NOV_16)))
        assertEquals(listOf("changed 2026-11-16", "dentist 2026-11-16"), records.inNovember())
    }

    @Test
    fun aHiddenCalendarLeavesItsEventsOutAlsoItsChangedDates() {
        val work = OwnCalendar("work", "Work", CalendarColour.BLUE, shown = false, createdAt = 0)
        val events = listOf(item("mine", once(allDay(NOV_16))), item("standup", STANDUP, calendarId = "work"), item("lost", once(allDay(NOV_16)), calendarId = "gone"))
        val changed = listOf(changedItem("moved", "standup", day("2026-11-19"), timed(day("2026-11-20"), "10:00", "11:00"), calendarId = "work"))
        assertEquals(listOf("lost 2026-11-16", "mine 2026-11-16"), recordsOf(events, changed, calendars = listOf(work)).inNovember())
        val shown = recordsOf(events, changed, calendars = listOf(work.copy(shown = true)), groups = ShownGroups(mine = false, holidays = false, feasts = false))
        assertEquals("One whose calendar is not here is in My calendar", listOf("standup 2026-11-16", "moved 2026-11-20", "standup 2026-11-30"), shown.inNovember())
    }

    @Test
    fun anItemIsOnEveryDayItTouches() {
        fun on(span: Span, phone: ZoneId = TBILISI) = recordsOf(listOf(item("it", once(span)))).inNovember(phone)
        assertEquals(listOf("it 2026-11-16 to 2026-11-20"), on(allDay(NOV_16, day("2026-11-20"))))
        assertEquals("One that ends at 00:00 is not on the day that begins then", listOf("it 2026-11-16"), on(timed(NOV_16, "22:00", "00:00", endDay = day("2026-11-17"))))
        assertEquals(listOf("it 2026-11-16 to 2026-11-17"), on(timed(NOV_16, "22:00", "00:01", endDay = day("2026-11-17"))))
        assertEquals("One with no length is on the day of its start", listOf("it 2026-11-16"), on(timed(NOV_16, "00:00", "00:00")))
        assertEquals("All day, wherever the phone is", listOf("it 2026-11-16"), on(allDay(NOV_16), honolulu))
    }

    @Test
    fun theDayIsThatOfThePhonesZone() {
        val morning = recordsOf(listOf(item("it", once(timed(NOV_16, "08:00", "09:00", auckland)))))
        assertEquals(listOf("it 2026-11-15"), morning.inNovember(TBILISI))
        assertEquals(listOf("it 2026-11-15"), morning.inNovember(honolulu))
        assertEquals(listOf("it 2026-11-16"), morning.inNovember(auckland))
    }

    @Test
    fun anOccurrenceIsFoundOnItsDayHoweverFarTheZonesAreApart() {
        // From 14 hours ahead to 11 behind: its own date and the phone's differ by up to two days.
        val kiritimati = ZoneId.of("Pacific/Kiritimati")
        val pagoPago = ZoneId.of("Pacific/Pago_Pago")
        val early = item("early", Timing(timed(NOV_16, "00:30", "00:45", kiritimati), EventRepeat(RepeatKind.WEEKLY, weekdays = setOf(DayOfWeek.MONDAY))))
        assertEquals(listOf("early 2026-11-14"), recordsOf(listOf(early)).days(day("2026-11-14"), day("2026-11-14"), pagoPago))
        val late = item("late", Timing(timed(NOV_16, "23:30", "23:45", pagoPago), EventRepeat(RepeatKind.WEEKLY, weekdays = setOf(DayOfWeek.MONDAY))))
        assertEquals(listOf("late 2026-11-18"), recordsOf(listOf(late)).days(day("2026-11-18"), day("2026-11-18"), kiritimati))
    }

    @Test
    fun aLongOccurrenceThatStartedBeforeTheDaysIsFound() {
        val monthly = Timing(allDay(day("2026-10-20"), day("2026-11-20")), EventRepeat(RepeatKind.MONTHLY))
        assertEquals(listOf("camp 2026-10-20 to 2026-11-20", "camp 2026-11-20 to 2026-12-21"), recordsOf(listOf(item("camp", monthly))).days(day("2026-11-20"), day("2026-11-20")))
        assertEquals(listOf("camp 2026-11-20 to 2026-12-21"), recordsOf(listOf(item("camp", monthly))).days(day("2026-11-21"), day("2026-11-21")))
    }

    @Test
    fun allDayComesFirstThenTheStartTheEndAndTheOlderRecord() {
        val events = listOf(
            item("d", once(timed(NOV_16, "14:00", "15:00")), createdAt = 2),
            item("c", once(timed(NOV_16, "14:00", "15:00")), createdAt = 2),
            item("e", once(timed(NOV_16, "14:00", "15:00")), createdAt = 1),
            item("short", once(timed(NOV_16, "14:00", "14:30")), createdAt = 9),
            item("early", once(timed(NOV_16, "00:00", "23:00")), createdAt = 9),
            item("today", once(allDay(NOV_16)), createdAt = 0),
            item("since Sunday", once(allDay(day("2026-11-15"), NOV_16)), createdAt = 9),
            item("until Friday", once(allDay(day("2026-11-15"), day("2026-11-20"))), createdAt = 0),
        )
        val order = Occurrences.between(recordsOf(events), NOV_16, NOV_16, TBILISI).map { it.item.id }
        assertEquals(listOf("since Sunday", "until Friday", "today", "early", "short", "e", "c", "d"), order)
    }

    @Test
    fun anOccurrenceNamesItsOriginalDayAndOneThatDoesNotRepeatNone() {
        val records = recordsOf(listOf(item("standup", STANDUP), item("dentist", once(timed(NOV_16, "10:00", "11:00")))), listOf(changedItem("moved", "standup", day("2026-11-19"), timed(day("2026-11-25"), "10:00", "11:00"))))
        val refs = Occurrences.between(records, NOV_16, day("2026-11-29"), TBILISI).map { it.ref }
        assertEquals(listOf(EventRef("dentist", null), EventRef("standup", NOV_16), EventRef("standup", day("2026-11-19"))), refs)
    }
}
