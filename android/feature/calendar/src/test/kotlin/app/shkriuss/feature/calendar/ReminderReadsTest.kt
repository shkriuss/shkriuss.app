package app.shkriuss.feature.calendar

import app.shkriuss.core.testing.TestIdSource
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which items can remind (docs/apps/calendar/spec.md, "Words used on this page", "Item"), read from a real database. */
@RunWith(RobolectricTestRunner::class)
class ReminderReadsTest {
    private val parts = CalendarParts()
    private val database = parts.database
    private val reads = ReminderReads(database)

    @After
    fun close() = parts.close()

    private fun all(today: LocalDate = NOV_16, vararg ids: String): Map<String, RemindingItem> = runBlocking { reads.all(today, ids.toSet()) }

    /** The titles of what [all] gives. Each one must also be what [ReminderReads.find] gives. */
    private fun titles(today: LocalDate = NOV_16, vararg ids: String): List<String> = all(today, *ids).map { (id, item) ->
        val found = runBlocking { reads.find(id) }
        assertEquals(item.item, found?.item)
        assertEquals(id, item.id)
        item.item.title
    }.sorted()

    private fun add(title: String, timing: Timing, vararg reminders: Int): String = parts.add(newEvent(title, timing, reminders = reminders.toList()))

    @Test
    fun onlyWhatHasAReminderAndIsNotDeleted() {
        add("With", once(timed(NOV_16, "14:00", "15:00")), 0)
        add("Without", once(timed(NOV_16, "14:00", "15:00")))
        val gone = add("Deleted", STANDUP, 15)
        runBlocking { parts.repository.deleteEvent(gone) }
        assertEquals(listOf("With"), titles(NOV_16, gone, "never-stored"))
        assertNull(runBlocking { reads.find(gone) })
    }

    @Test
    fun anEventOfAHiddenCalendarRemindsToo() {
        val work = parts.addCalendar("Work")
        parts.addStandup(work.id)
        runBlocking { parts.repository.flipShown(work.id) }
        assertEquals(listOf("Standup"), titles())
    }

    @Test
    fun whatIsLongOverIsReadOnlyIfThePhoneRemembersIt() {
        val old = add("Old", once(timed(day("2026-11-12"), "14:00", "15:00")), 15)
        add("Three days ago", once(allDay(day("2026-11-13"))), -540)
        add("Repeat that ended", Timing(allDay(day("2026-01-01")), EventRepeat(RepeatKind.DAILY, lastDay = day("2026-11-12"))), -540)
        add("Repeat that ends", Timing(allDay(day("2026-01-01")), EventRepeat(RepeatKind.DAILY, lastDay = day("2026-11-13"))), -540)
        add("Repeat", Timing(allDay(day("1970-01-01")), EventRepeat(RepeatKind.YEARLY)), -540)
        assertEquals(listOf("Repeat", "Repeat that ends", "Three days ago"), titles())
        assertEquals(listOf("Old", "Repeat", "Repeat that ends", "Three days ago"), titles(NOV_16, old))
    }

    @Test
    fun aChangedDateIsAnItemWhileItsRecordCounts() {
        val standup = parts.addStandup()
        runBlocking {
            parts.repository.changeDate(standup, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed"))
            parts.repository.deleteDate(standup, day("2026-11-30"))
        }
        assertEquals(listOf("Changed", "Standup"), titles())
        val event = all().getValue(standup)
        assertEquals(listOf(true, false, false), listOf("2026-11-16", "2026-11-19", "2026-11-30").map { event.takesPlaceOn(day(it)) })
        assertFalse(checkNotNull(runBlocking { reads.find(standup) }).takesPlaceOn(day("2026-11-19")))

        // Another phone changed that date too, later.
        val here = runBlocking { database.occurrences().every() }.single { it.title == "Changed" }
        val there = database.put(here.copy(record = here.record.copy(id = "ffffffff-0000-4000-8000-000000000000", updatedAt = here.record.updatedAt + 1), title = "Newer"))
        assertEquals(listOf("Newer", "Standup"), titles(NOV_16, here.record.id))
        assertNull(runBlocking { reads.find(here.record.id) })
        assertNotNull(runBlocking { reads.find(there.record.id) })
        assertEquals("It is about its original day", day("2026-11-19"), all().getValue(there.record.id).item.changedDay)
    }

    @Test
    fun aDateThatWasDeletedLongAgoTakesPlaceNoMore() {
        val standup = parts.addStandup()
        runBlocking { parts.repository.deleteDate(standup, NOV_16) }
        val later = day("2027-06-01")
        for (event in listOf(all(later).getValue(standup), checkNotNull(runBlocking { reads.find(standup) }))) {
            assertEquals(listOf(false, true), listOf(NOV_16, day("2026-11-19")).map(event::takesPlaceOn))
        }
    }

    @Test
    fun aChangedDateRemindsAlsoWithoutItsEvent() {
        val standup = parts.addStandup()
        runBlocking { parts.repository.changeDate(standup, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed")) }
        val changed = runBlocking { database.occurrences().every() }.single()
        database.put(changed.copy(record = changed.record.copy(id = "ffffffff-0000-4000-8000-000000000000"), eventId = TestIdSource.idNumber(99)))
        assertTrue(titles().count { it == "Changed" } == 2)
    }

    @Test
    fun moreThanOneQueryCanNameAreAllFound() {
        val old = add("Old", once(timed(day("2026-11-01"), "14:00", "15:00")), 15)
        database.fill("event", old, 1_200)
        val ids = runBlocking { database.events().every() }.map { it.record.id }
        assertEquals(0, all().size)
        assertEquals(1_201, all(NOV_16, *ids.toTypedArray()).size)
    }

    @Test
    fun aClockFarOutsideTheStoredDaysReadsWithoutAFailure() {
        parts.addStandup()
        assertEquals(listOf("Standup"), titles(LocalDate.of(1900, 1, 1)))
        assertEquals(listOf("Standup"), titles(LocalDate.of(20_000, 1, 1)))
    }
}
