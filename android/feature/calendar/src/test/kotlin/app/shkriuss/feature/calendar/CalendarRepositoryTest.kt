package app.shkriuss.feature.calendar

import android.database.SQLException
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every write of Calendar (docs/apps/calendar/spec.md, "The event form", "One occurrence alone", "Deleting and the wipe"). */
@RunWith(RobolectricTestRunner::class)
class CalendarRepositoryTest {
    private val database = memoryDatabase()
    private val clock = clockAt()
    private var pokes = 0
    private val repository = CalendarRepository(database, clock, TestIdSource(), checkpoint = { true }, changed = { pokes++ })

    private val nov19 = day("2026-11-19")
    private val nov20 = day("2026-11-20")
    private val nov30 = day("2026-11-30")

    @After
    fun close() = database.close()

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    /** Adds [event] and returns its `id`. */
    private suspend fun add(event: NewEvent): String {
        val before = database.events().every().map { it.record.id }
        assertTrue(repository.addEvent(event) is Saved.Added)
        return database.events().every().map { it.record.id }.single { it !in before }
    }

    private suspend fun addStandup(calendarId: String = MY_CALENDAR): String =
        add(newEvent("Standup", STANDUP, calendarId, place = "Room 2", note = "Bring news", reminders = listOf(15)))

    private suspend fun event(id: String): EventEntity = checkNotNull(database.events().find(id))

    private suspend fun recordsOfDates(): List<OccurrenceEntity> = database.occurrences().every()

    private suspend fun recordOf(day: LocalDate): OccurrenceEntity = recordsOfDates().single { it.originalDay == StoredDays.of(day) }

    /** What November shows. */
    private suspend fun november(): List<String> {
        val records = repository.records(day("2026-11-01"), day("2026-11-30")).first().getOrThrow()
        return Occurrences.between(records, day("2026-11-01"), day("2026-11-30"), TBILISI).sortedBy { it.moments.start }.map { "${it.item.title} ${it.firstDay.dayOfMonth}" }
    }

    /** Checks that [block] writes to no table and pokes nobody. */
    private suspend fun <T> writesNothing(block: suspend () -> T): T {
        suspend fun all() = listOf(database.calendars().every(), database.events().every(), recordsOfDates(), database.settings().every())
        val before = all()
        val pokesBefore = pokes
        val result = block()
        assertEquals(before, all())
        assertEquals("No poke without a write", pokesBefore, pokes)
        return result
    }

    private fun edit(title: String? = null, place: String? = null, note: String? = null, calendarId: String? = null, timing: Timing? = null, reminders: List<Int>? = null, wasAllDay: Boolean = false) =
        EventEdit(wasAllDay, title, place, note, calendarId, timing, reminders)

    /** A record that another phone made for the occurrence of [event] on [day], as it arrives by sync. */
    private fun fromElsewhere(number: Long, event: String, day: LocalDate, title: String?, updatedAt: Long): OccurrenceEntity {
        val content = newEvent(title ?: "-", once(timed(day, "18:00", "19:00"))).toRow(fields("x"), 0)
        val row = OccurrenceEntity(
            record = fields("%08x-0000-4000-8000-000000000000".format(number), updatedAt), changeNumber = 0, eventId = event, originalDay = StoredDays.of(day), cancelled = 0,
            title = content.title, place = "", note = "", allDay = 0, startDay = content.startDay, startMinute = content.startMinute,
            endDay = content.endDay, endMinute = content.endMinute, zone = content.zone, remind1 = null, remind2 = null, remind3 = null,
        )
        return database.put(if (title == null) CalendarRules.cancelled(row) else row)
    }

    // Calendars and settings

    @Test
    fun aNewCalendarIsShown() = test {
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.PINK))
        assertEquals(OwnCalendar(work.id, "Work", CalendarColour.PINK, shown = true, createdAt = clock.nowMillis), work)
        assertEquals(CalendarList(listOf(work), ShownGroups()), repository.calendarList().first().getOrThrow())
        assertEquals(1, pokes)
    }

    @Test
    fun atMost20CalendarsAreMade() = test {
        val made = (1..20).map { checkNotNull(repository.addCalendar("Work", CalendarColour.BLUE)) }
        writesNothing { assertNull(repository.addCalendar("One more", CalendarColour.BLUE)) }
        repository.deleteCalendar(made[0].id, emptySet())
        assertNotEquals("A deleted one does not count", null, repository.addCalendar("One more", CalendarColour.BLUE))
    }

    @Test
    fun aSaveOfACalendarChangesOnlyWhatItSays() = test {
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.PINK))
        repository.flipShown(work.id)
        assertEquals(Written.WRITTEN, repository.changeCalendar(work.id, name = "Job"))
        assertEquals(work.copy(name = "Job", shown = false), repository.calendarList().first().getOrThrow().calendars.single())
        assertEquals(Written.WRITTEN, repository.changeCalendar(work.id, colour = CalendarColour.RED))
        assertEquals(work.copy(name = "Job", colour = CalendarColour.RED, shown = false), repository.calendarList().first().getOrThrow().calendars.single())
        writesNothing { assertEquals(Written.NOTHING, repository.changeCalendar(work.id, name = "Job")) }
        repository.deleteCalendar(work.id, emptySet())
        writesNothing { assertEquals(Written.GONE, repository.changeCalendar(work.id, name = "Late")) }
    }

    @Test
    fun eachPressOnATickCounts() = test {
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.PINK))
        repository.flipShown(work.id)
        repository.flipShown(work.id)
        assertTrue(repository.calendarList().first().getOrThrow().calendars.single().shown)
        repository.flipShown(ShownGroup.FEASTS)
        assertEquals(ShownGroups(feasts = false), repository.calendarList().first().getOrThrow().groups)
        repository.flipShown(ShownGroup.MINE)
        repository.flipShown(ShownGroup.HOLIDAYS)
        repository.flipShown(ShownGroup.FEASTS)
        assertEquals(ShownGroups(mine = false, holidays = false, feasts = true), repository.calendarList().first().getOrThrow().groups)
        assertEquals("One settings record", 1, database.settings().every().size)
    }

    @Test
    fun deletingACalendarDeletesTheEventsItsQuestionCountedWithTheirChangedDates() = test {
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.PINK))
        val standup = addStandup(work.id)
        repository.changeDate(standup, nov19, edit(title = "Moved"))
        repository.deleteDate(standup, nov30)
        val gone = add(newEvent("Moved away", once(allDay(NOV_16)), work.id))
        val mine = add(newEvent("Mine", once(allDay(NOV_16))))
        val counted = repository.eventIdsOf(work.id)
        assertEquals(setOf(standup, gone), counted)
        repository.changeEvent(gone, edit(calendarId = MY_CALENDAR, wasAllDay = true))
        val late = add(newEvent("From sync", once(allDay(NOV_16)), work.id))

        val undo = checkNotNull(repository.deleteCalendar(work.id, counted))

        assertEquals(Undo.Action.CALENDAR_DELETED, undo.action)
        assertTrue(event(standup).record.isDeleted)
        assertTrue(recordOf(nov19).record.isDeleted)
        assertFalse("A cancelled record stays", recordOf(nov30).record.isDeleted)
        assertEquals("One that was moved away or came later stays", listOf(false, false, false), listOf(gone, mine, late).map { event(it).record.isDeleted })
        assertEquals(setOf("Moved away 16", "Mine 16", "From sync 16"), november().toSet())
        writesNothing { assertNull(repository.deleteCalendar(work.id, counted)) }

        assertTrue(repository.undo(undo))
        assertEquals(setOf("Standup 16", "Moved 19", "Moved away 16", "Mine 16", "From sync 16"), november().toSet())
        assertEquals("The event kept the name of its calendar", work.id, event(late).calendarId)
    }

    // Events

    @Test
    fun aNewEventIsStoredWhole() = test {
        val id = addStandup()
        val row = event(id)
        assertEquals(
            row.copy(
                calendarId = "", title = "Standup", place = "Room 2", note = "Bring news", allDay = 0, startDay = 20_773, startMinute = 840, endDay = 20_773, endMinute = 900,
                zone = "Asia/Tbilisi", repeat = 2, every = 2, weekdays = 9, lastDay = null, remind1 = 15, remind2 = null, remind3 = null,
            ),
            row,
        )
        assertEquals(newEvent("Standup", STANDUP).timing, checkNotNull(repository.findEvent(id)).timing)
        val trip = event(add(newEvent("Trip", once(allDay(NOV_16, nov20)), reminders = listOf(-540, 900, 1_440))))
        assertEquals(listOf(1, 20_773, null, 20_777, null, "", 0, 0, 0, null), listOf(trip.allDay, trip.startDay, trip.startMinute, trip.endDay, trip.endMinute, trip.zone, trip.repeat, trip.every, trip.weekdays, trip.lastDay))
        assertEquals(listOf(-540, 900, 1_440), listOf(trip.remind1, trip.remind2, trip.remind3))
        assertEquals(2, pokes)
    }

    @Test
    fun aNewEventInAHiddenCalendarSaysSo() = test {
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.PINK))
        assertEquals(Saved.Added(null), repository.addEvent(newEvent("A", once(allDay(NOV_16)), work.id)))
        repository.flipShown(work.id)
        assertEquals(Saved.Added(HiddenCalendar.Own(work.copy(shown = false))), repository.addEvent(newEvent("A", once(allDay(NOV_16)), work.id)))
        assertEquals(Saved.Added(null), repository.addEvent(newEvent("A", once(allDay(NOV_16)))))
        repository.flipShown(ShownGroup.MINE)
        assertEquals(Saved.Added(HiddenCalendar.Mine), repository.addEvent(newEvent("A", once(allDay(NOV_16)))))
        repository.deleteCalendar(work.id, emptySet())
        assertEquals("One whose calendar is gone is in My calendar", Saved.Added(HiddenCalendar.Mine), repository.addEvent(newEvent("A", once(allDay(NOV_16)), work.id)))
    }

    @Test
    fun aValueOutsideTheLimitsIsNeverWritten() = test {
        val id = addStandup()
        writesNothing {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.addEvent(newEvent("", STANDUP)) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.changeEvent(id, edit(title = " x")) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.changeDate(id, nov19, edit(note = "n".repeat(2_001))) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.addCalendar("", CalendarColour.RED) } }
        }
    }

    @Test
    fun aSaveKeepsWhatItDoesNotSay() = test {
        val id = addStandup()
        val before = event(id)
        clock.advanceBy(1_000)
        assertEquals(Saved.Stored, repository.changeEvent(id, edit(place = "Room 3")))
        val after = event(id)
        assertEquals(before.copy(record = after.record, changeNumber = after.changeNumber, place = "Room 3"), after)
        assertEquals(clock.nowMillis, after.record.updatedAt)
        writesNothing { assertEquals(Saved.NoChange, repository.changeEvent(id, edit(place = "Room 3"))) }
        writesNothing { assertEquals(Saved.NoChange, repository.changeEvent(id, edit())) }
        repository.changeEvent(id, edit(reminders = listOf(0, 60)))
        assertEquals(listOf(0, 60), checkNotNull(repository.findEvent(id)).reminders)
        val new = Timing(timed(nov20, "10:00", "11:00", BERLIN), EventRepeat(RepeatKind.MONTHLY, lastDay = day("2027-11-20")))
        repository.changeEvent(id, edit(timing = new))
        assertEquals(new, checkNotNull(repository.findEvent(id)).timing)
        repository.deleteEvent(id)
        writesNothing { assertEquals(Saved.Gone, repository.changeEvent(id, edit(place = "Late"))) }
        writesNothing { assertEquals(Saved.Gone, repository.changeEvent("none", edit(place = "Late"))) }
    }

    @Test
    fun ifAllDayChangedElsewhereASaveOfTheTimingOrTheRemindersAloneWritesNothing() = test {
        val id = addStandup()
        val nowAllDay = Timing(allDay(NOV_16), null)
        repository.changeEvent(id, edit(timing = nowAllDay, reminders = listOf(-540)))
        writesNothing {
            val byTiming = repository.changeEvent(id, edit(title = "New", timing = STANDUP))
            assertEquals(Saved.ChangedElsewhere(nowAllDay, listOf(-540)), byTiming)
            assertEquals(Saved.ChangedElsewhere(nowAllDay, listOf(-540)), repository.changeEvent(id, edit(reminders = listOf(60))))
        }
        assertEquals("The other parts can change", Saved.Stored, repository.changeEvent(id, edit(title = "New")))
        assertEquals("Both together win", Saved.Stored, repository.changeEvent(id, edit(timing = STANDUP, reminders = listOf(60))))
        assertEquals(listOf(60), checkNotNull(repository.findEvent(id)).reminders)
    }

    @Test
    fun anEditThatTurnsAllDayOnOrOffGivesTheRemindersToo() {
        assertThrows(IllegalArgumentException::class.java) { edit(timing = once(allDay(NOV_16))) }
        assertThrows(IllegalArgumentException::class.java) { edit(timing = STANDUP, wasAllDay = true) }
    }

    @Test
    fun aNewTimingAsksBeforeItDeletesTheChangedDatesItLeavesOut() = test {
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Thursday"))
        repository.changeDate(id, nov30, edit(title = "Monday", timing = once(timed(day("2026-12-01"), "09:00", "10:00"))))
        repository.deleteDate(id, day("2026-12-03"))
        val mondays = edit(timing = STANDUP.copy(repeat = STANDUP.repeat?.copy(weekdays = setOf(DayOfWeek.MONDAY))))

        val asks = writesNothing { repository.changeEvent(id, mondays) as Saved.AsksFirst }
        assertEquals(listOf("Thursday"), asks.dates.map { it.item.title })
        assertEquals(nov19, asks.dates.single().item.changedDay)

        assertEquals(Saved.Stored, repository.changeEvent(id, mondays, asks.dates))
        assertEquals("Wiped, with no Undo", CalendarRules.wiped(recordOf(day("1970-01-01"))), recordOf(day("1970-01-01")))
        assertEquals("The changed date that is still one stays", "Monday", recordOf(nov30).title)
        assertFalse("A cancelled record always stays", recordOf(day("2026-12-03")).record.isDeleted)
    }

    @Test
    fun withNoRepeatEveryChangedDateGoesInTheOrderOfTheirDays() = test {
        val id = addStandup()
        listOf(nov30, NOV_16, nov19).forEach { repository.changeDate(id, it, edit(title = "Changed ${it.dayOfMonth}")) }
        val asks = repository.changeEvent(id, edit(timing = STANDUP.copy(repeat = null))) as Saved.AsksFirst
        assertEquals(listOf("Changed 16", "Changed 19", "Changed 30"), asks.dates.map { it.item.title })
        repository.changeEvent(id, edit(timing = STANDUP.copy(repeat = null)), asks.dates)
        assertEquals(listOf("Standup 16"), november())
    }

    @Test
    fun aDateThatChangedAfterTheQuestionStays() = test {
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Before"))
        repository.changeDate(id, nov30, edit(title = "Asked about"))
        val noRepeat = edit(timing = STANDUP.copy(repeat = null))
        val asks = repository.changeEvent(id, noRepeat) as Saved.AsksFirst
        repository.changeDate(id, nov19, edit(title = "After"))
        repository.changeDate(id, day("2026-12-03"), edit(title = "New"))
        assertEquals(Saved.Stored, repository.changeEvent(id, noRepeat, asks.dates))
        assertEquals(setOf("After", "New"), recordsOfDates().filter { !it.record.isDeleted }.map { it.title }.toSet())
        assertEquals("It shows, so nothing typed goes missing", listOf("Standup 16", "After 19"), november())
    }

    @Test
    fun aNewRepeatWithNoDateLeftIsNotWritten() = test {
        val id = addStandup()
        repository.deleteDate(id, NOV_16)
        fun until(last: LocalDate) = edit(title = "Short", timing = STANDUP.copy(repeat = STANDUP.repeat?.copy(lastDay = last)))
        assertEquals("Only Monday, which was deleted alone", Saved.NoDateLeft, writesNothing { repository.changeEvent(id, until(NOV_16)) })
        repository.changeDate(id, nov19, edit(title = "Thursday"))
        assertEquals("Before it asks about a changed date", Saved.NoDateLeft, writesNothing { repository.changeEvent(id, until(NOV_16)) })
        assertEquals("A changed date is one that shows", Saved.Stored, repository.changeEvent(id, until(nov19)))
        assertEquals(listOf("Thursday 19"), november())
        assertEquals("With no repeat the event shows itself", Saved.Stored, repository.changeEvent(id, edit(timing = STANDUP.copy(repeat = null)), agreed = emptyList()))
    }

    @Test
    fun aRepeatThatStartsAfter2100IsNotAdded() = test {
        val thursdays = Timing(allDay(day("2100-12-31")), EventRepeat(RepeatKind.WEEKLY, weekdays = setOf(DayOfWeek.THURSDAY)))
        val moved = Repeats.startingOnAChosenDay(thursdays)
        assertEquals(day("2101-01-06"), moved.span.startDay)
        assertEquals(Saved.NoDateLeft, writesNothing { repository.addEvent(newEvent("Late", moved)) })
        assertEquals(Saved.Added(hiddenIn = null), repository.addEvent(newEvent("Last", thursdays.copy(span = allDay(day("2100-12-30"))))))
    }

    @Test
    fun theWipeOfADateThatASaveLeavesOutEndsAlsoWhenItsCallerIsGone() = test {
        var checkpoints = 0
        val leaving = CalendarRepository(
            database, clock, TestIdSource(),
            // As the real one, it can be cancelled while it waits.
            checkpoint = {
                yield()
                checkpoints++
                true
            },
        )
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Private"))
        val noRepeat = edit(timing = STANDUP.copy(repeat = null))
        val asks = repository.changeEvent(id, noRepeat) as Saved.AsksFirst
        coroutineScope {
            launch {
                cancel()
                leaving.changeEvent(id, noRepeat, asks.dates)
            }
        }
        assertEquals(CalendarRules.wiped(recordsOfDates().single()), recordsOfDates().single())
        assertEquals("Its words leave the write-ahead file too", 1, checkpoints)
    }

    @Test
    fun aSaveOfAnythingButTheTimingAsksNothing() = test {
        val id = addStandup()
        // Another phone changed a date that is none of the event's.
        fromElsewhere(9, id, day("2026-11-17"), "Elsewhere", updatedAt = 5)
        assertEquals(Saved.Stored, repository.changeEvent(id, edit(title = "New")))
        assertEquals("Elsewhere", recordOf(day("2026-11-17")).title)
    }

    // One occurrence

    @Test
    fun theFirstSaveOfOneDateMakesARecordWithWhatTheEventHasAndTheChange() = test {
        val id = addStandup()
        writesNothing { assertEquals(Saved.NoChange, repository.changeDate(id, nov19, edit())) }
        writesNothing { assertEquals(Saved.NoChange, repository.changeDate(id, nov19, edit(title = "Standup"))) }
        assertEquals(Saved.Stored, repository.changeDate(id, nov19, edit(title = "Longer")))
        val record = recordOf(nov19)
        val expected = record.copy(
            eventId = id, originalDay = 20_776, cancelled = 0, title = "Longer", place = "Room 2", note = "Bring news", allDay = 0,
            startDay = 20_776, startMinute = 840, endDay = 20_776, endMinute = 900, zone = "Asia/Tbilisi", remind1 = 15, remind2 = null, remind3 = null,
        )
        assertEquals(expected, record)
        assertEquals("The event itself did not change", "Standup", event(id).title)
        assertEquals(listOf("Standup 16", "Longer 19", "Standup 30"), november())
    }

    @Test
    fun aLaterSaveOfOneDateChangesItsRecordAndNotTheEvent() = test {
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Longer"))
        repository.changeEvent(id, edit(place = "Room 9"))
        repository.changeDate(id, nov19, edit(timing = once(timed(nov20, "10:00", "12:00"))))
        assertEquals("It keeps its own place", "Room 2", recordOf(nov19).place)
        assertEquals(listOf("Standup 16", "Longer 20", "Standup 30"), november())
        assertEquals(1, recordsOfDates().size)
        writesNothing { assertEquals(Saved.NoChange, repository.changeDate(id, nov19, edit(title = "Longer"))) }
    }

    @Test
    fun aDateOfAnEventThatIsGoneOrCancelledCannotBeSaved() = test {
        val id = addStandup()
        repository.deleteDate(id, nov19)
        writesNothing { assertEquals(Saved.Gone, repository.changeDate(id, nov19, edit(title = "Late"))) }
        assertFalse(repository.canBeSaved(EventRef(id, nov19)).first().getOrThrow())
        assertTrue(repository.canBeSaved(EventRef(id, nov30)).first().getOrThrow())
        assertTrue(repository.canBeSaved(EventRef(id, null)).first().getOrThrow())
        repository.deleteEvent(id)
        writesNothing { assertEquals(Saved.Gone, repository.changeDate(id, nov30, edit(title = "Late"))) }
        assertFalse(repository.canBeSaved(EventRef(id, nov30)).first().getOrThrow())
        assertFalse(repository.canBeSaved(EventRef(id, null)).first().getOrThrow())
    }

    @Test
    fun aDateThatANewRepeatLeavesOutCanStillBeSavedFromItsOpenForm() = test {
        val id = addStandup()
        repository.changeEvent(id, edit(timing = STANDUP.copy(repeat = null)))
        assertTrue(repository.canBeSaved(EventRef(id, nov19)).first().getOrThrow())
        assertEquals(Saved.Stored, repository.changeDate(id, nov19, edit(title = "Typed")))
        assertEquals(listOf("Standup 16", "Typed 19"), november())
    }

    @Test
    fun aSaveOfTheOneDateOfAnEventThatRepeatsNoMoreChangesTheEvent() = test {
        val id = addStandup()
        repository.changeEvent(id, edit(timing = STANDUP.copy(repeat = null)))
        writesNothing { assertEquals(Saved.NoChange, repository.changeDate(id, NOV_16, edit(title = "Standup"))) }
        assertEquals(Saved.Stored, repository.changeDate(id, NOV_16, edit(title = "Typed", timing = once(timed(NOV_16, "15:00", "16:00")))))
        assertEquals("Not twice on that day", listOf("Typed 16"), november())
        assertEquals(once(timed(NOV_16, "15:00", "16:00")), event(id).timing)
        assertEquals(emptyList<OccurrenceEntity>(), recordsOfDates())
    }

    @Test
    fun ifAllDayChangedElsewhereASaveOfOneDateWritesNothingToo() = test {
        val id = addStandup()
        repository.changeEvent(id, edit(timing = Timing(allDay(NOV_16), STANDUP.repeat), reminders = listOf(-540)))
        val ofTheEvent = writesNothing { repository.changeDate(id, nov19, edit(reminders = listOf(60))) }
        assertEquals("With the dates of this occurrence", Saved.ChangedElsewhere(once(allDay(nov19)), listOf(-540)), ofTheEvent)
        repository.changeDate(id, nov19, edit(title = "Own", wasAllDay = true))
        assertEquals(Saved.ChangedElsewhere(once(allDay(nov19)), listOf(-540)), writesNothing { repository.changeDate(id, nov19, edit(timing = once(timed(nov19, "10:00", "11:00")))) })
    }

    // Deleting and Undo

    @Test
    fun deletingAllDatesTakesTheChangedOnesAndLeavesTheCancelledOnes() = test {
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Changed"))
        repository.deleteDate(id, nov30)
        val undo = checkNotNull(repository.deleteEvent(id))
        assertEquals(Undo.Action.EVENT_DELETED, undo.action)
        assertEquals(emptyList<String>(), november())
        assertFalse(recordOf(nov30).record.isDeleted)
        writesNothing { assertNull(repository.deleteEvent(id)) }

        assertTrue(repository.undo(undo))
        assertEquals("The deleted date stays away", listOf("Standup 16", "Changed 19"), november())
        writesNothing { assertFalse("Once", repository.undo(undo)) }
        repository.wipe(undo)
        assertEquals("What came back is not wiped", "Standup", event(id).title)
    }

    @Test
    fun theEndOfAnUndoWipesItsRecordsAndKeepsTheirFields() = test {
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Changed"))
        val undo = checkNotNull(repository.deleteEvent(id))
        val deleted = event(id)
        var isWiped = false
        repository.wipe(undo) { isWiped = true }
        assertTrue(isWiped)
        val wiped = event(id)
        assertEquals(CalendarRules.wiped(deleted).copy(changeNumber = wiped.changeNumber), wiped)
        assertTrue("A new change number", wiped.changeNumber > deleted.changeNumber)
        assertEquals("", recordsOfDates().single().title)
        writesNothing { assertFalse("Too late", repository.undo(undo)) }
    }

    @Test
    fun theWipeTellsTheSyncAppThatTheDeletionsCanGo() = test {
        val undo = checkNotNull(repository.deleteEvent(addStandup()))
        val pokesBefore = pokes
        repository.wipe(undo)
        assertEquals(pokesBefore + 1, pokes)
        writesNothing { repository.wipe(undo) }
    }

    @Test
    fun undoLeavesARecordThatChangedSinceAsItIs() = test {
        val id = addStandup()
        val first = checkNotNull(repository.deleteEvent(id))
        repository.undo(first)
        val second = checkNotNull(repository.deleteEvent(id))
        writesNothing { assertFalse(repository.undo(first)) }
        writesNothing { repository.wipe(first) }
        assertTrue(repository.undo(second))
    }

    @Test
    fun undoOfADateLeavesItAsItIsIfItWasChangedSince() = test {
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Changed"))
        val undo = (repository.deleteDate(id, nov19) as DateDelete.Deleted).undo
        assertTrue(repository.undo(undo))
        repository.changeDate(id, nov19, edit(title = "Later"))
        writesNothing { assertFalse(repository.undo(undo)) }
        assertEquals("Later", recordOf(nov19).title)
    }

    @Test
    fun deletingOneDateMakesACancelledRecordAndUndoTakesItBack() = test {
        val id = addStandup()
        val deleted = repository.deleteDate(id, nov19) as DateDelete.Deleted
        assertEquals(Undo.Action.DATE_DELETED, deleted.undo.action)
        assertEquals(listOf("Standup 16", "Standup 30"), november())
        assertTrue(CalendarRules.isStored(recordOf(nov19)))
        assertEquals(1, recordOf(nov19).cancelled)
        writesNothing { assertEquals(DateDelete.Gone, repository.deleteDate(id, nov19)) }

        assertTrue(repository.undo(deleted.undo))
        assertEquals(listOf("Standup 16", "Standup 19", "Standup 30"), november())
        val record = recordsOfDates().single()
        assertTrue(record.record.isDeleted)
        assertEquals("Deleted and wiped", CalendarRules.wiped(record), record)
    }

    @Test
    fun deletingAChangedDateClearsItsWordsInThatWriteAndUndoWritesThemBack() = test {
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Changed", note = "Words", reminders = listOf(0, 30, 60)))
        val before = recordOf(nov19)
        val deleted = repository.deleteDate(id, nov19) as DateDelete.Deleted
        val cancelled = recordOf(nov19)
        assertEquals(CalendarRules.cancelled(before).copy(record = cancelled.record, changeNumber = cancelled.changeNumber), cancelled)
        assertFalse("The words of the user go into no text", "Words" in deleted.undo.toString() + deleted.undo.steps)

        assertTrue(repository.undo(deleted.undo))
        val after = recordOf(nov19)
        assertEquals(before.copy(record = after.record, changeNumber = after.changeNumber), after)
        assertTrue("It is a new write, so it wins over the delete on every phone", after.record.updatedAt > before.record.updatedAt)
    }

    @Test
    fun aDateThatIsNoneCannotBeDeleted() = test {
        val id = addStandup()
        writesNothing { assertEquals(DateDelete.Gone, repository.deleteDate(id, day("2026-11-17"))) }
        writesNothing { assertEquals(DateDelete.Gone, repository.deleteDate("none", nov19)) }
    }

    @Test
    fun deletingTheLastDateThatIsLeftDeletesTheEvent() = test {
        val id = add(newEvent("Course", STANDUP.copy(repeat = STANDUP.repeat?.copy(lastDay = nov30))))
        repository.deleteDate(id, NOV_16)
        repository.changeDate(id, nov19, edit(title = "Changed"))
        assertEquals(Undo.Action.DATE_DELETED, (repository.deleteDate(id, nov30) as DateDelete.Deleted).undo.action)
        val last = repository.deleteDate(id, nov19) as DateDelete.Deleted
        assertEquals(Undo.Action.EVENT_DELETED, last.undo.action)
        assertTrue(event(id).record.isDeleted)
        assertEquals(emptyList<String>(), november())
        repository.undo(last.undo)
        assertEquals(listOf("Changed 19"), november())
    }

    @Test
    fun anEventWhoseOtherDatesAreAllAfter2100CountsAsHavingNoneLeft() = test {
        val id = add(newEvent("New Year", Timing(allDay(day("2100-01-01")), EventRepeat(RepeatKind.YEARLY))))
        assertEquals(Undo.Action.EVENT_DELETED, (repository.deleteDate(id, day("2100-01-01")) as DateDelete.Deleted).undo.action)
    }

    @Test
    fun deletingTheOneDateOfAnEventThatDoesNotRepeatDeletesTheEvent() = test {
        val id = add(newEvent("Dentist", once(allDay(NOV_16))))
        assertEquals(Undo.Action.EVENT_DELETED, (repository.deleteDate(id, NOV_16) as DateDelete.Deleted).undo.action)
        assertTrue(event(id).record.isDeleted)
    }

    @Test
    fun aChangedDateThatStandsAloneIsDeletedWithAllItsRecords() = test {
        fromElsewhere(1, "10000000-0000-4000-8000-00000000000f", nov19, "Older", updatedAt = 5)
        fromElsewhere(2, "10000000-0000-4000-8000-00000000000f", nov19, "Newer", updatedAt = 6)
        assertEquals(listOf("Newer 19"), november())
        val deleted = repository.deleteDate("10000000-0000-4000-8000-00000000000f", nov19) as DateDelete.Deleted
        assertEquals("Event deleted", Undo.Action.EVENT_DELETED, deleted.undo.action)
        assertEquals("The older one does not show in its place", emptyList<String>(), november())
        repository.undo(deleted.undo)
        assertEquals("Only the one that counted comes back", listOf("Newer"), recordsOfDates().filter { !it.record.isDeleted }.map { it.title })
        repository.wipe(deleted.undo)
        assertEquals(setOf("Newer", ""), recordsOfDates().map { it.title }.toSet())
    }

    // Two records of one occurrence

    @Test
    fun ofTwoRecordsOfOneDateOnlyTheLaterShowsAndItIsTheOneASaveChanges() = test {
        val id = addStandup()
        fromElsewhere(1, id, nov19, "Older", updatedAt = 5)
        fromElsewhere(2, id, nov19, "Newer", updatedAt = 6)
        assertEquals(listOf("Standup 16", "Newer 19", "Standup 30"), november())
        repository.changeDate(id, nov19, edit(note = "Typed"))
        assertEquals(mapOf("Older" to "", "Newer" to "Typed"), recordsOfDates().associate { it.title to it.note })
        val asNew = fromElsewhere(3, id, nov30, "Smaller id", updatedAt = 7)
        val larger = fromElsewhere(4, id, nov30, "Larger id", updatedAt = 7)
        assertTrue(asNew.record.id < larger.record.id)
        assertEquals(listOf("Standup 16", "Newer 19", "Larger id 30"), november())
    }

    @Test
    fun aCancelledRecordThatIsNewerHidesTheDate() = test {
        val id = addStandup()
        fromElsewhere(1, id, nov19, "Older", updatedAt = 5)
        fromElsewhere(2, id, nov19, title = null, updatedAt = 6)
        assertEquals(listOf("Standup 16", "Standup 30"), november())
        assertNull(repository.findOpened(EventRef(id, nov19)))
        fromElsewhere(3, id, nov30, title = null, updatedAt = 5)
        fromElsewhere(4, id, nov30, "Newer", updatedAt = 6)
        assertEquals(listOf("Standup 16", "Newer 30"), november())
    }

    @Test
    fun aChangedRecordThatLostIsDeletedAndWipedWithTheTimeOfTheOneThatCounts() = test {
        val id = addStandup()
        val lost = fromElsewhere(1, id, nov19, "Lost", updatedAt = 5)
        val counts = fromElsewhere(2, id, nov19, "Counts", updatedAt = 9)
        repository.deleteLost(openUndo = setOf(counts.record.id))
        assertEquals("It waits for an open Undo of that date", lost, database.occurrences().find(lost.record.id))
        repository.deleteLost()
        val after = checkNotNull(database.occurrences().find(lost.record.id))
        assertEquals(CalendarRules.wiped(lost).copy(record = lost.record.copy(updatedAt = 9, deletedAt = 9), changeNumber = after.changeNumber), after)
        assertEquals(counts, database.occurrences().find(counts.record.id))
        writesNothing { repository.deleteLost() }
    }

    @Test
    fun theWordsOfARecordThatLostLeaveTheWriteAheadFileToo() = test {
        val wrote = ArrayList<String>()
        val tidying = CalendarRepository(database, clock, TestIdSource(), checkpoint = { wrote.add("checkpoint") }, changed = { wrote.add("poke") })
        val id = addStandup()
        tidying.deleteLost()
        assertEquals("Nothing lost, nothing to do", emptyList<String>(), wrote)
        fromElsewhere(1, id, nov19, "Lost", updatedAt = 5)
        fromElsewhere(2, id, nov19, "Counts", updatedAt = 9)
        tidying.deleteLost()
        assertEquals(listOf("poke", "checkpoint"), wrote)
    }

    @Test
    fun aRecordAsNewAndACancelledOneThatLostStay() = test {
        val id = addStandup()
        fromElsewhere(1, id, nov19, "As new", updatedAt = 9)
        fromElsewhere(2, id, nov19, "Counts", updatedAt = 9)
        fromElsewhere(3, id, nov30, title = null, updatedAt = 5)
        fromElsewhere(4, id, nov30, "Counts", updatedAt = 9)
        writesNothing { repository.deleteLost() }
    }

    // The sweep

    @Test
    fun theSweepWipesWhatIsDeletedButNotTheRecordsOfAnOpenUndo() = test {
        val id = addStandup()
        repository.changeDate(id, nov19, edit(title = "Changed"))
        val open = add(newEvent("Open", once(allDay(NOV_16))))
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.GREY))
        fromElsewhere(1, open, nov30, "Lost", updatedAt = 5)
        fromElsewhere(2, open, nov30, "Counts", updatedAt = 9)
        repository.deleteEvent(id)
        repository.deleteCalendar(work.id, emptySet())
        val undo = checkNotNull(repository.deleteEvent(open))
        assertEquals("With both records of its changed date", 3, undo.ids.size)
        assertTrue(repository.sweep(undo.ids))
        assertEquals("", event(id).title)
        assertEquals("", checkNotNull(database.calendars().find(work.id)).name)
        assertEquals("Open", event(open).title)
        assertEquals("Its changed dates wait too", setOf("", "Lost", "Counts"), recordsOfDates().map { it.title }.toSet())
        assertTrue(repository.sweep())
        assertEquals("", event(open).title)
        assertEquals(emptyList<String>(), recordsOfDates().map { it.title }.filter { it != "" })
        writesNothing { repository.sweep() }
    }

    @Test
    fun aSweepThatTheDatabaseRefusesStillCutsTheWriteAheadFile() = test {
        var checkpoints = 0
        val sweeping = CalendarRepository(
            database, clock, TestIdSource(),
            checkpoint = {
                checkpoints++
                true
            },
        )
        repository.deleteEvent(addStandup())
        database.refuseWritesTo("event")
        assertThrows(SQLException::class.java) { runBlocking { sweeping.sweep() } }
        assertEquals("What an earlier wipe cleared can still be in it", 1, checkpoints)
    }

    @Test
    fun theSweepDeletesWhatLost() = test {
        val id = addStandup()
        fromElsewhere(1, id, nov19, "Lost", updatedAt = 5)
        fromElsewhere(2, id, nov19, "Counts", updatedAt = 9)
        repository.sweep()
        assertEquals(setOf("", "Counts"), recordsOfDates().map { it.title }.toSet())
    }

    // Limits

    @Test
    fun atMost20000EventsAreAdded() = test {
        val first = addStandup()
        database.fill("event", first, CalendarLimits.MOST_EVENTS - 2)
        assertTrue(repository.canAddAnEvent())
        addStandup()
        assertFalse(repository.canAddAnEvent())
        val pokesBefore = pokes
        assertEquals(Saved.TooMany, repository.addEvent(newEvent("One more", STANDUP)))
        assertEquals(pokesBefore, pokes)
        assertEquals(20_000, database.events().liveCount())
        val undo = checkNotNull(repository.deleteEvent(first))
        assertTrue(repository.canAddAnEvent())
        addStandup()
        assertTrue("Undo may bring the count past the limit", repository.undo(undo))
        assertEquals(20_001, database.events().liveCount())
    }

    @Test
    fun atMost20000DatesAreChangedOrCancelledOnTheirOwn() = test {
        val id = add(newEvent("Daily", Timing(allDay(NOV_16), EventRepeat(RepeatKind.DAILY))))
        repository.changeDate(id, NOV_16, edit(title = "Changed", wasAllDay = true))
        database.fill("occurrence", recordOf(NOV_16).record.id, CalendarLimits.MOST_SINGLE_DATES - 1)
        val pokesBefore = pokes
        assertEquals(Saved.TooMany, repository.changeDate(id, day("2099-01-01"), edit(title = "New", wasAllDay = true)))
        assertEquals(DateDelete.TooMany, repository.deleteDate(id, day("2099-01-01")))
        assertEquals(pokesBefore, pokes)
        assertEquals("One that has its record can change", Saved.Stored, repository.changeDate(id, NOV_16, edit(title = "Again", wasAllDay = true)))
        assertTrue(repository.deleteDate(id, NOV_16) is DateDelete.Deleted)
        val other = add(newEvent("Other", once(allDay(NOV_16))))
        repository.deleteEvent(id)
        val weekly = addStandup()
        assertEquals("The records of a deleted event do not count", Saved.Stored, repository.changeDate(weekly, nov19, edit(title = "New")))
        assertNotEquals(other, weekly)
    }

    @Test
    fun theCancelledDatesThatADeletedEventLeavesDoNotCount() = test {
        val id = add(newEvent("Daily", Timing(allDay(NOV_16), EventRepeat(RepeatKind.DAILY))))
        repository.deleteDate(id, NOV_16)
        database.fill("occurrence", recordOf(NOV_16).record.id, CalendarLimits.MOST_SINGLE_DATES - 1)
        val weekly = addStandup()
        assertEquals(Saved.TooMany, repository.changeDate(weekly, nov19, edit(title = "New")))
        // They stay, so that the dates stay away if another phone brings the event back.
        repository.deleteEvent(id)
        assertEquals(20_000, recordsOfDates().count { !it.record.isDeleted })
        assertEquals(Saved.Stored, repository.changeDate(weekly, nov19, edit(title = "New")))
    }

    // What the reminders follow

    @Test
    fun theRemindersFollowEachWriteOfAnEventOrADateBeforeAnyoneElse() = test {
        val log = ArrayList<String>()
        val follower = object : ReminderFollower {
            override suspend fun <T> following(wrote: (T) -> Boolean, comingBack: suspend () -> List<Item>, write: suspend () -> T): T {
                val back = comingBack().map { it.title }
                if (back.isNotEmpty()) log += "back: $back of ${november().size}"
                return try {
                    write().also { log += if (wrote(it)) "wrote" else "wrote nothing" }
                } catch (refused: SQLException) {
                    log += "failed"
                    throw refused
                }
            }

            override suspend fun followingARestore(restore: suspend () -> Map<String, String>) = error("No repository restores")

            override suspend fun followingAPage(came: List<ItemFromSync>) = error("No repository takes a page of sync")
        }
        val followed = CalendarRepository(database, clock, TestIdSource(), checkpoint = { log.add("checkpoint") }, reminders = follower, changed = { log += "poke" })
        suspend fun logOf(write: suspend () -> Unit): List<String> = log.also { it.clear() }.let { write(); it.toList() }
        val wrote = listOf("wrote", "poke")
        val nothing = listOf("wrote nothing")

        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.GREY))
        assertEquals(wrote, logOf { followed.addEvent(newEvent("Standup", STANDUP, work.id)) })
        val id = database.events().every().single().record.id
        assertEquals(wrote, logOf { followed.changeEvent(id, edit(note = "Note")) })
        assertEquals(nothing, logOf { followed.changeEvent(id, edit(note = "Note")) })
        assertEquals(wrote, logOf { followed.changeDate(id, nov19, edit(title = "Changed")) })
        lateinit var undo: Undo
        assertEquals(wrote, logOf { undo = (followed.deleteDate(id, nov19) as DateDelete.Deleted).undo })
        assertEquals(nothing, logOf { followed.deleteDate(id, nov19) })
        assertEquals("What comes back counts first", listOf("back: [Changed] of 2") + wrote, logOf { followed.undo(undo) })
        assertEquals(nothing, logOf { followed.undo(undo) })
        assertEquals(wrote, logOf { undo = (followed.deleteDate(id, nov30) as DateDelete.Deleted).undo })
        assertEquals("The event itself is none that comes back", wrote, logOf { followed.undo(undo) })
        assertEquals(wrote, logOf { undo = checkNotNull(followed.deleteCalendar(work.id, setOf(id))) })
        assertEquals(listOf("back: [Standup, Changed] of 0") + wrote, logOf { followed.undo(undo) })
        assertEquals(wrote, logOf { undo = checkNotNull(followed.deleteEvent(id)) })
        assertEquals("A wipe changes no item", listOf("poke", "checkpoint"), logOf { followed.wipe(undo) })
        database.refuseWritesTo("event")
        assertEquals(listOf("failed"), logOf { runCatching { followed.addEvent(newEvent("New", STANDUP)) } })
    }

    // What the database refuses

    @Test
    fun aRefusedWriteThrowsAndWritesNothingOfItsAction() = test {
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.PINK))
        val id = addStandup(work.id)
        repository.changeDate(id, nov19, edit(title = "Changed"))
        database.refuseWritesTo("occurrence")
        writesNothing {
            assertThrows(SQLException::class.java) { runBlocking { repository.deleteCalendar(work.id, setOf(id)) } }
            assertThrows(SQLException::class.java) { runBlocking { repository.deleteEvent(id) } }
            assertThrows(SQLException::class.java) { runBlocking { repository.deleteDate(id, nov30) } }
            assertThrows(SQLException::class.java) { runBlocking { repository.changeDate(id, nov30, edit(title = "New")) } }
        }
        database.acceptWritesTo("occurrence")
        val undo = checkNotNull(repository.deleteCalendar(work.id, setOf(id)))
        database.refuseWritesTo("occurrence")
        writesNothing {
            assertThrows(SQLException::class.java) { runBlocking { repository.undo(undo) } }
            assertThrows(SQLException::class.java) { runBlocking { repository.wipe(undo) } }
        }
        database.acceptWritesTo("occurrence")
        assertTrue(repository.undo(undo))
        assertEquals(listOf("Standup 16", "Changed 19", "Standup 30"), november())
    }

    // What a sheet opens on

    @Test
    fun aSheetOpensOnWhatCountsForItsDate() = test {
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.PINK))
        val id = addStandup(work.id)
        val plain = checkNotNull(repository.findOpened(EventRef(id, nov19)))
        assertEquals(listOf(id, nov19, id, work), listOf(plain.item.id, plain.originalDay, plain.event?.id, plain.calendar))
        assertTrue(plain.asksWhich)
        repository.changeDate(id, nov19, edit(title = "Changed"))
        val changed = checkNotNull(repository.findOpened(EventRef(id, nov19)))
        assertEquals(listOf("Changed", nov19, work), listOf(changed.item.title, changed.item.changedDay, changed.calendar))
        assertTrue(changed.asksWhich)
        assertNull("No date of the event", repository.findOpened(EventRef(id, day("2026-11-17"))))
        repository.deleteEvent(id)
        assertNull(repository.findOpened(EventRef(id, nov19)))
        assertNull(repository.findOpened(EventRef("none", null)))
    }

    @Test
    fun anEventThatDoesNotRepeatOpensAsItselfAndAsksNothing() = test {
        val id = add(newEvent("Dentist", once(allDay(NOV_16))))
        fromElsewhere(1, id, NOV_16, title = null, updatedAt = 5)
        val opened = checkNotNull(repository.findOpened(EventRef(id, null)))
        assertEquals(id, opened.item.id)
        assertEquals(NOV_16, opened.originalDay)
        assertFalse(opened.asksWhich)
    }

    @Test
    fun anEventThatRepeatsNoMoreOpensAsItselfBesideAChangedRecordOfItsDay() = test {
        val id = add(newEvent("Dentist", once(allDay(NOV_16))))
        fromElsewhere(1, id, NOV_16, "Elsewhere", updatedAt = 5)
        assertEquals("Both show, each with its own row", listOf("Dentist 16", "Elsewhere 16"), november())
        assertEquals("Dentist", repository.findOpened(EventRef(id, null))?.item?.title)
        assertEquals("Elsewhere", repository.findOpened(EventRef(id, NOV_16))?.item?.title)
    }

    @Test
    fun aChangedDateThatStandsAloneAsksNothing() = test {
        fromElsewhere(1, "10000000-0000-4000-8000-00000000000f", nov19, "Alone", updatedAt = 5)
        val opened = checkNotNull(repository.findOpened(EventRef("10000000-0000-4000-8000-00000000000f", nov19)))
        assertEquals(listOf("Alone", null, null, false), listOf(opened.item.title, opened.event, opened.calendar, opened.asksWhich))
    }

    // What is read for a run of days

    @Test
    fun aRunOfDaysHoldsEveryEventThatTouchesItAndNoOther() = test {
        val names = mapOf(
            "long, ends on the first day" to once(allDay(day("2025-10-31"), day("2026-11-01"))),
            "ended the day before" to once(allDay(day("2026-10-01"), day("2026-10-29"))),
            "starts on the last day" to once(allDay(day("2026-11-30"))),
            "starts long after" to once(allDay(day("2026-12-03"))),
            "daily since 1970" to Timing(allDay(day("1970-01-01")), EventRepeat(RepeatKind.DAILY)),
            "last date a month before, but 31 days long" to Timing(allDay(day("2026-10-01"), day("2026-11-01")), EventRepeat(RepeatKind.YEARLY, lastDay = day("2026-10-01"))),
            "over for good" to Timing(allDay(day("2026-01-01")), EventRepeat(RepeatKind.DAILY, lastDay = day("2026-09-01"))),
        )
        names.forEach { (name, timing) -> add(newEvent(name, timing)) }
        val read = repository.records(day("2026-11-01"), day("2026-11-30")).first().getOrThrow()
        val shown = Occurrences.between(read, day("2026-11-01"), day("2026-11-30"), TBILISI).map { it.item.title }.toSet()
        assertEquals(names.keys - "ended the day before" - "starts long after" - "over for good", shown)
        assertFalse("over for good" in read.events.map { it.title })
    }

    @Test
    fun anEventOfAFarTimeZoneIsReadForTheDayItHasHere() = test {
        // 1 December, 00:30 there is 30 November, 14:30 in Tbilisi. 31 October, 20:00 there is 1 November, 11:00.
        add(newEvent("Kiritimati", once(timed(day("2026-12-01"), "00:30", "01:00", ZoneId.of("Pacific/Kiritimati")))))
        add(newEvent("Pago Pago", once(timed(day("2026-10-31"), "20:00", "21:00", ZoneId.of("Pacific/Pago_Pago")))))
        assertEquals(listOf("Pago Pago 1", "Kiritimati 30"), november())
    }

    @Test
    fun aDateThatStartedALongTimeBeforeTheDaysAndWasChangedDoesNotShowTwice() = test {
        // 31 days long, so the one of October still touches November. It was moved to one day in December.
        val id = add(newEvent("Camp", Timing(allDay(day("2026-10-15"), day("2026-11-15")), EventRepeat(RepeatKind.MONTHLY, every = 3))))
        repository.changeDate(id, day("2026-10-15"), edit(timing = once(allDay(day("2026-12-24"))), wasAllDay = true))
        assertEquals(emptyList<String>(), november())
    }

    @Test
    fun aChangedDateCanBeLongerThanAnyDateOfItsRepeat() = test {
        val id = add(newEvent("Camp", Timing(allDay(day("2026-08-01")), EventRepeat(RepeatKind.YEARLY))))
        repository.changeDate(id, day("2026-08-01"), edit(timing = once(allDay(day("2026-08-01"), day("2026-11-05"))), wasAllDay = true))
        assertEquals("It still shows three months after it began", listOf("Camp 1"), november())
        assertEquals(1, repository.records(day("2026-11-05"), day("2026-11-05")).first().getOrThrow().changed.size)
        assertEquals("Until a day of another time zone after it", 0, repository.records(day("2026-11-08"), day("2026-11-08")).first().getOrThrow().changed.size)
    }

    @Test
    fun aChangedDateGoesToMyCalendarOnceItsEventIsDeleted() = test {
        val work = checkNotNull(repository.addCalendar("Work", CalendarColour.BLUE))
        val id = addStandup(work.id)
        val changed = fromElsewhere(1, id, nov19, "Changed", updatedAt = 5)
        suspend fun calendarOfIt() = repository.records(nov19, nov19).first().getOrThrow().changed.single().calendarId
        assertEquals(work.id, calendarOfIt())
        repository.deleteEvent(id)
        // Another phone changed it later than that delete: it stands alone.
        database.put(changed.copy(record = changed.record.copy(id = "00000002-0000-4000-8000-000000000000", updatedAt = clock.nowMillis + 5)))
        assertEquals(MY_CALENDAR, calendarOfIt())
    }

    @Test
    fun aWriteIsSeenByWhoReads() = test {
        val seen = ArrayList<Int>()
        repository.records(NOV_16, NOV_16).first { result ->
            seen += result.getOrThrow().events.size
            if (seen.last() == 0) add(newEvent("New", once(allDay(NOV_16))))
            seen.last() == 1
        }
        assertEquals(listOf(0, 1), seen)
    }
}
