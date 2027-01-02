package app.shkriuss.feature.calendar

import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import app.shkriuss.feature.calendar.data.SettingsEntity
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The limits of every stored value, the wiped forms and which record counts (docs/apps/calendar/spec.md, "Data"). */
class CalendarRulesTest {
    private val id = "10000000-0000-4000-8000-000000000001"
    private val otherId = "20000000-0000-4000-8000-000000000002"

    private val work = CalendarEntity(fields(id), changeNumber = 1, name = "Work", colour = 1, shown = 1)

    /** Mon 16 Nov 2026, 14:00 to 15:00 in Tbilisi, once, with two reminders. */
    private val event: EventEntity =
        newEvent("Dentist", once(timed(NOV_16, "14:00", "15:00")), otherId, "Room 2", "Bring the card.\nAnd the form.", listOf(15, 60)).toRow(fields(id), changeNumber = 1)

    private val allDayEvent = newEvent("Trip", once(allDay(NOV_16, day("2026-11-20"))), reminders = listOf(-540)).toRow(fields(id), changeNumber = 1)
    private val weekly = newEvent("Standup", STANDUP).toRow(fields(id), changeNumber = 1)
    private val changed = occurrenceOf(event)
    private val cancelled = CalendarRules.cancelled(changed)
    private val settings = SettingsEntity(fields(id), changeNumber = 1, showMine = 1, showHolidays = 0, showFeasts = 1)

    private fun occurrenceOf(event: EventEntity) = OccurrenceEntity(
        record = fields(id), changeNumber = 1, eventId = otherId, originalDay = 20_773, cancelled = 0,
        title = event.title, place = event.place, note = event.note, allDay = event.allDay,
        startDay = event.startDay, startMinute = event.startMinute, endDay = event.endDay, endMinute = event.endMinute, zone = event.zone,
        remind1 = event.remind1, remind2 = event.remind2, remind3 = event.remind3,
    )

    private fun refused(vararg rows: EventEntity) = rows.forEach { assertFalse("$it".substringAfter("changeNumber"), CalendarRules.isStored(it)) }

    private fun stored(vararg rows: EventEntity) = rows.forEach { assertTrue("$it".substringAfter("changeNumber"), CalendarRules.isStored(it)) }

    @Test
    fun aCalendarHasANameAColourAndATick() {
        assertTrue(CalendarRules.isStored(work))
        listOf(work.copy(name = "n".repeat(60)), work.copy(name = "🎈".repeat(60)), work.copy(colour = 0), work.copy(colour = 7), work.copy(shown = 0))
            .forEach { assertTrue("$it", CalendarRules.isStored(it)) }
        val wrong = listOf("", " ", " Work", "Work ", "Wo\nrk", "Wo\trk", "n".repeat(61)).map { work.copy(name = it) } +
            listOf(work.copy(colour = -1), work.copy(colour = 8), work.copy(shown = 2), work.copy(shown = -1))
        wrong.forEach { assertFalse("$it", CalendarRules.isStored(it)) }
    }

    @Test
    fun aTitleAPlaceAndANoteHaveTheirLimits() {
        stored(event, event.copy(title = "t".repeat(200)), event.copy(place = "p".repeat(200)), event.copy(place = "", note = ""), event.copy(note = "n".repeat(2_000)))
        refused(event.copy(title = ""), event.copy(title = "t".repeat(201)), event.copy(title = "a\nb"), event.copy(title = "a "))
        refused(event.copy(place = "p".repeat(201)), event.copy(place = " a"), event.copy(place = "a\u0007"))
        refused(event.copy(note = "n".repeat(2_001)), event.copy(note = "a\n"), event.copy(note = "a\r\nb"), event.copy(note = "a\tb"), event.copy(note = "a\u2028b"))
    }

    @Test
    fun theCalendarOfAnEventIsAnIdOrMyCalendar() {
        stored(event.copy(calendarId = MY_CALENDAR), event.copy(calendarId = otherId))
        refused(event.copy(calendarId = "Work"), event.copy(calendarId = otherId.uppercase().replace('0', 'A')), event.copy(calendarId = "$otherId "))
    }

    @Test
    fun anItemThatIsNotAllDayHasTwoTimesAndAZone() {
        refused(event.copy(startMinute = null), event.copy(endMinute = null), event.copy(zone = ""), event.copy(allDay = 2), event.copy(allDay = 1))
        refused(event.copy(startMinute = -1), event.copy(endMinute = 1_440), event.copy(startMinute = 1_440, endDay = event.endDay + 1))
        stored(event.copy(startMinute = 0, endMinute = 0), event.copy(startMinute = 1_439, endMinute = 1_439))
    }

    @Test
    fun anAllDayItemHasNoTimeAndNoZone() {
        stored(allDayEvent, allDayEvent.copy(endDay = allDayEvent.startDay))
        refused(allDayEvent.copy(startMinute = 0), allDayEvent.copy(endMinute = 0), allDayEvent.copy(zone = "Asia/Tbilisi"), allDayEvent.copy(allDay = 0))
    }

    @Test
    fun nothingEndsBeforeItStarts() {
        stored(event.copy(endMinute = 14 * 60), event.copy(endMinute = 0, endDay = event.startDay + 1))
        refused(event.copy(endMinute = 14 * 60 - 1), event.copy(endDay = event.startDay - 1), allDayEvent.copy(endDay = allDayEvent.startDay - 1))
    }

    @Test
    fun nothingIsLongerThanItMayBe() {
        stored(event.copy(endDay = event.startDay + 366), weekly.copy(endDay = weekly.startDay + 31))
        refused(event.copy(endDay = event.startDay + 367), weekly.copy(endDay = weekly.startDay + 32))
    }

    @Test
    fun theDaysReachFrom1970To9999() {
        stored(event.copy(startDay = 0, endDay = 0), event.copy(startDay = 2_932_896, endDay = 2_932_896))
        refused(event.copy(startDay = -1, endDay = 0), event.copy(startDay = 2_932_896, endDay = 2_932_897), event.copy(startDay = Int.MIN_VALUE, endDay = Int.MAX_VALUE))
    }

    @Test
    fun aZoneIsKeptAlsoIfThisPhoneDoesNotKnowIt() {
        stored(event.copy(zone = "Mars/Base"), event.copy(zone = "Etc/GMT+12"), event.copy(zone = "America/Port-au-Prince"), event.copy(zone = "+04:00"), event.copy(zone = "z".repeat(64)))
        refused(event.copy(zone = "z".repeat(65)), event.copy(zone = "Asia Tbilisi"), event.copy(zone = "Asia/თბილისი"), event.copy(zone = "Asia/Tbilisi\n"))
    }

    @Test
    fun everyZoneThatThisJavaKnowsCanBeStored() {
        java.time.ZoneId.getAvailableZoneIds().forEach { assertTrue(it, CalendarRules.isZoneName(it)) }
    }

    @Test
    fun thePartsOfARepeatAreAllThereOrAllMissing() {
        stored(weekly, weekly.copy(every = 1), weekly.copy(every = 99), weekly.copy(weekdays = 127))
        refused(event.copy(every = 1), event.copy(weekdays = 1), event.copy(lastDay = event.startDay), event.copy(repeat = 5, every = 1), event.copy(repeat = -1))
        refused(weekly.copy(every = 0), weekly.copy(every = 100), weekly.copy(weekdays = 0), weekly.copy(weekdays = 128), weekly.copy(weekdays = 129))
        listOf(1, 3, 4).forEach { repeat ->
            stored(event.copy(repeat = repeat, every = 1))
            refused(event.copy(repeat = repeat, every = 1, weekdays = 1))
        }
    }

    @Test
    fun aWeeklyOneStartsOnAChosenDay() {
        assertEquals("Monday 1 and Thursday 8", 9, weekly.weekdays)
        refused(weekly.copy(weekdays = 8), weekly.copy(startDay = weekly.startDay + 1, endDay = weekly.endDay + 1))
        assertEquals(listOf(1, 2, 4, 8, 16, 32, 64), DayOfWeek.entries.map(CalendarRules::bitOf))
    }

    @Test
    fun theLastDateIsNotBeforeTheStart() {
        stored(weekly.copy(lastDay = weekly.startDay), weekly.copy(lastDay = 2_932_896))
        refused(weekly.copy(lastDay = weekly.startDay - 1), weekly.copy(lastDay = 2_932_897))
    }

    @Test
    fun theRemindersAreInOrderEachOnceWithNoGap() {
        stored(event.copy(remind1 = null, remind2 = null), event.copy(remind1 = 0, remind2 = 15, remind3 = 40_320))
        refused(event.copy(remind1 = null, remind2 = 15), event.copy(remind1 = 15, remind2 = null, remind3 = 60), event.copy(remind1 = 15, remind2 = 15), event.copy(remind1 = 60, remind2 = 15))
        refused(event.copy(remind1 = -1, remind2 = null), event.copy(remind1 = 40_321, remind2 = null))
        stored(allDayEvent.copy(remind1 = -1_439, remind2 = 40_320))
        refused(allDayEvent.copy(remind1 = -1_440), allDayEvent.copy(remind1 = 40_321))
    }

    @Test
    fun aChangedOccurrenceHasContentAsAnEventThatDoesNotRepeat() {
        assertTrue(CalendarRules.isStored(changed))
        assertTrue(CalendarRules.isStored(changed.copy(endDay = changed.startDay + 366)))
        assertTrue("It may be on another day than its original day", CalendarRules.isStored(changed.copy(originalDay = 0)))
        val wrong = listOf(
            changed.copy(eventId = ""), changed.copy(eventId = "event"), changed.copy(originalDay = -1), changed.copy(originalDay = 2_932_897),
            changed.copy(cancelled = 2), changed.copy(title = ""), changed.copy(zone = ""), changed.copy(endDay = changed.startDay + 367), changed.copy(remind1 = -1),
        )
        wrong.forEach { assertFalse("$it", CalendarRules.isStored(it)) }
    }

    @Test
    fun aCancelledOccurrenceHoldsNothingButItsEventAndItsDay() {
        assertTrue(CalendarRules.isStored(cancelled))
        assertEquals(otherId, cancelled.eventId)
        assertEquals(20_773, cancelled.originalDay)
        val withContent = listOf(
            cancelled.copy(title = "a"), cancelled.copy(place = "a"), cancelled.copy(note = "a"), cancelled.copy(allDay = 1), cancelled.copy(startDay = 1),
            cancelled.copy(startMinute = 0), cancelled.copy(endDay = 1), cancelled.copy(endMinute = 0), cancelled.copy(zone = "a"),
            cancelled.copy(remind1 = 0), cancelled.copy(remind2 = 0), cancelled.copy(remind3 = 0), cancelled.copy(eventId = ""),
        )
        withContent.forEach { assertFalse("$it", CalendarRules.isStored(it)) }
    }

    @Test
    fun aSettingIsZeroOrOne() {
        assertTrue(CalendarRules.isStored(settings))
        listOf(settings.copy(showMine = 2), settings.copy(showHolidays = -1), settings.copy(showFeasts = 7)).forEach { assertFalse("$it", CalendarRules.isStored(it)) }
        assertFalse("A deleted one is refused", CalendarRules.mayBeTaken(settings.copy(record = fields(id, deletedAt = 5))))
        assertTrue(CalendarRules.mayBeTaken(settings))
    }

    @Test
    fun aDeletedRecordHoldsItsContentOrExactlyItsWipedForm() {
        val deleted = fields(id, deletedAt = 2_000)
        val rows = listOf(event, allDayEvent, weekly).map { it.copy(record = deleted) }
        rows.forEach { row ->
            assertTrue(CalendarRules.mayBeTaken(row))
            assertTrue(CalendarRules.mayBeTaken(CalendarRules.wiped(row)))
            assertFalse("A wiped form is outside the limits", CalendarRules.isStored(CalendarRules.wiped(row)))
            assertFalse("Only a deleted record can be wiped", CalendarRules.mayBeTaken(CalendarRules.wiped(row).copy(record = fields(id))))
            assertFalse("Partly wiped", CalendarRules.mayBeTaken(row.copy(title = "")))
            assertFalse("Partly wiped", CalendarRules.mayBeTaken(CalendarRules.wiped(row).copy(note = "left")))
        }
        listOf(changed, cancelled).map { it.copy(record = deleted) }.forEach { row ->
            assertTrue(CalendarRules.mayBeTaken(row))
            assertTrue(CalendarRules.mayBeTaken(CalendarRules.wiped(row)))
            assertFalse(CalendarRules.isStored(CalendarRules.wiped(row)))
            assertFalse(CalendarRules.mayBeTaken(CalendarRules.wiped(row).copy(record = fields(id))))
            assertFalse(CalendarRules.mayBeTaken(CalendarRules.wiped(row).copy(originalDay = 1)))
        }
        val calendar = work.copy(record = deleted)
        assertTrue(CalendarRules.mayBeTaken(calendar))
        assertTrue(CalendarRules.mayBeTaken(CalendarRules.wiped(calendar)))
        assertFalse(CalendarRules.mayBeTaken(CalendarRules.wiped(work)))
        assertFalse(CalendarRules.mayBeTaken(CalendarRules.wiped(calendar).copy(colour = 1)))
    }

    @Test
    fun theWipedFormsAreThoseOfTheSpecification() {
        assertEquals(CalendarEntity(fields(id), changeNumber = 1, name = "", colour = 0, shown = 0), CalendarRules.wiped(work))
        val wipedEvent = CalendarRules.wiped(weekly.copy(remind1 = 1, remind2 = 2, remind3 = 3, lastDay = 30_000))
        assertEquals(
            EventEntity(
                record = fields(id), changeNumber = 1, calendarId = "", title = "", place = "", note = "", allDay = 0, startDay = 0, startMinute = null, endDay = 0, endMinute = null,
                zone = "", repeat = 0, every = 0, weekdays = 0, lastDay = null, remind1 = null, remind2 = null, remind3 = null,
            ),
            wipedEvent,
        )
        assertEquals(
            OccurrenceEntity(
                record = fields(id), changeNumber = 1, eventId = "", originalDay = 0, cancelled = 0, title = "", place = "", note = "", allDay = 0, startDay = 0, startMinute = null,
                endDay = 0, endMinute = null, zone = "", remind1 = null, remind2 = null, remind3 = null,
            ),
            CalendarRules.wiped(changed),
        )
        assertEquals(CalendarRules.wiped(changed), CalendarRules.wiped(cancelled))
    }

    @Test
    fun theNewestSettingsAreInUseAndOfTwoAsNewTheLargerId() {
        val older = settings.copy(record = fields(otherId, updatedAt = 1_000))
        val newer = settings.copy(record = fields(id, updatedAt = 1_001))
        assertEquals(newer, CalendarRules.settingsInUse(listOf(older, newer)))
        assertEquals(newer, CalendarRules.settingsInUse(listOf(newer, older)))
        val asNew = older.copy(record = fields(otherId, updatedAt = 1_001))
        assertEquals(asNew, CalendarRules.settingsInUse(listOf(asNew, newer)))
        assertNull(CalendarRules.settingsInUse(emptyList()))
        assertNull(CalendarRules.settingsInUse(listOf(settings.copy(record = fields(id, deletedAt = 1)))))
    }

    @Test
    fun ofTwoRecordsOfOneOccurrenceTheLaterCountsThenTheLargerId() {
        val older = changed.copy(record = fields(otherId, updatedAt = 1_000))
        val newer = cancelled.copy(record = fields(id, updatedAt = 1_001))
        assertEquals(newer, CalendarRules.theOneThatCounts(listOf(older, newer)))
        assertEquals("A deleted one does not count", older, CalendarRules.theOneThatCounts(listOf(older, newer.copy(record = fields(id, updatedAt = 1_001, deletedAt = 5)))))
        val asNew = older.copy(record = fields(otherId, updatedAt = 1_001))
        assertEquals(asNew, CalendarRules.theOneThatCounts(listOf(asNew, newer)))
        assertEquals(asNew, CalendarRules.theOneThatCounts(listOf(newer, asNew)))
    }

    @Test
    fun aTextIsKeptAsTypedAndTrimmedAtSave() {
        assertEquals("a b c d", TextRules.TITLE.typed("a\nb\tc\r\nd"))
        assertEquals(" a ", TextRules.TITLE.typed(" a "))
        assertEquals("a", TextRules.TITLE.saved(" a\n"))
        assertEquals("a\nb\nc\nd", TextRules.NOTE.typed("a\r\nb\rc\u2029d\u0000"))
        assertEquals("a\n\nb", TextRules.NOTE.saved("\n a\n\nb \n"))
        assertEquals(TextProblem.EMPTY, TextRules.TITLE.problemOf(" \n "))
        assertNull(TextRules.PLACE.problemOf(" "))
        assertNull(TextRules.NOTE.problemOf(""))
        assertEquals(TextProblem.TOO_LONG, TextRules.NAME.problemOf("🎈".repeat(61)))
        assertNull("The spaces at the ends do not count", TextRules.NAME.problemOf("  " + "n".repeat(60) + "  "))
    }

    /**
     * Android 15 and 16 count U+180E as a space and later versions do not, so
     * `trim()` would store on one phone what another refuses from sync and
     * from a backup. The list is the category "space separator" of Unicode.
     */
    @Test
    fun whichCharactersAreSpacesIsFixed() {
        val cutOff = (Char.MIN_VALUE..Char.MAX_VALUE).filter { TextRules.NOTE.saved("$it") == "" && TextRules.NOTE.typed("$it") == "$it" }
        assertEquals("\n\u0020\u00a0\u1680" + ('\u2000'..'\u200a').joinToString("") + "\u202f\u205f\u3000", cutOff.joinToString(""))
        assertEquals("\u180ea\u180e", TextRules.TITLE.saved(" \u180ea\u180e\u3000"))
        assertTrue(TextRules.TITLE.isStored("\u180ea\u180e"))
    }

    @Test
    fun aNewCalendarTakesTheFirstFreeColourAfterTeal() {
        assertEquals(CalendarColour.BLUE, CalendarColour.forANew(emptyList()))
        assertEquals(CalendarColour.PINK, CalendarColour.forANew(listOf(CalendarColour.PURPLE, CalendarColour.BLUE)))
        assertEquals("Teal is My calendar's", CalendarColour.GREY, CalendarColour.forANew(CalendarColour.entries - CalendarColour.GREY - CalendarColour.TEAL))
        assertEquals("All taken", CalendarColour.BLUE, CalendarColour.forANew(CalendarColour.entries))
    }

    @Test
    fun theStoredNumbersOfTheColoursAndTheRepeatsAreThoseOfTheSpecification() {
        assertEquals(listOf("TEAL", "BLUE", "PURPLE", "PINK", "RED", "ORANGE", "GREEN", "GREY"), (0..7).map { CalendarColour.ofCode(it)?.name })
        assertEquals(listOf(null, "DAILY", "WEEKLY", "MONTHLY", "YEARLY", null), (0..5).map { RepeatKind.ofCode(it)?.name })
        assertNull(CalendarColour.ofCode(8))
    }
}
