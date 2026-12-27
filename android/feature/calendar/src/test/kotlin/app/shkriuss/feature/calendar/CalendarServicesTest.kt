package app.shkriuss.feature.calendar

import android.app.Activity
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** What the app class starts: the sweep of every start (docs/apps/calendar/spec.md, "Deleting and the wipe", points 4 and 6). */
@RunWith(RobolectricTestRunner::class)
class CalendarServicesTest {
    private val database = memoryDatabase()
    private val clock = clockAt()
    private val ids = TestIdSource()
    private val services = CalendarServices(CalendarDatabase.file(context), database, clock, ids, Dispatchers.Unconfined) { TBILISI }

    /** The repository of an earlier run of Calendar, which stopped before its Undo ended. */
    private val earlier = CalendarRepository(database, clock, ids, checkpoint = { true })

    @After
    fun close() {
        services.scope.cancel()
        database.close()
    }

    private fun add(title: String): String = runBlocking {
        val before = database.events().every().map { it.record.id }
        earlier.addEvent(newEvent(title, STANDUP))
        database.events().every().map { it.record.id }.single { it !in before }
    }

    private fun titleOf(id: String): String? = runBlocking { database.events().find(id)?.title }

    @Test
    fun aStartWipesWhatAStopLeftDeletedAndWhatLost() {
        val standup = add("Standup")
        runBlocking {
            earlier.changeDate(standup, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed"))
            val changed = database.occurrences().every().single()
            database.put(changed.copy(record = changed.record.copy(id = "00000000-0000-4000-8000-0000000000ff", updatedAt = 5), title = "Lost"))
        }
        val dentist = add("Dentist")
        runBlocking { earlier.deleteEvent(dentist) }

        services.start()

        eventually { titleOf(dentist) == "" }
        eventually { runBlocking { database.occurrences().every() }.map { it.title }.toSet() == setOf("Changed", "") }
        assertEquals("Standup", titleOf(standup))
    }

    @Test
    fun aStartLeavesTheRecordsOfAnOpenUndo() {
        val id = add("Standup")
        runBlocking { services.snackbars.offer(services.snackbars.leaveCount(), deleting = id) { services.repository.deleteEvent(id)?.let(CalendarMessage::Deleted) } }
        services.start()
        stays { titleOf(id) == "Standup" }
        services.snackbars.endUndo()
        eventually { titleOf(id) == "" }
    }

    @Test
    fun theChosenDayIsTodayInTheZoneOfThePhone() {
        assertEquals(MonthDays(NOV_16, NOV_16), services.chosenDay.current)
        assertEquals("calendar", CalendarServices.APP_NAME.toString())
    }

    @Test
    fun aScreenOfAnotherAppHasNoCalendar() {
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertThrows(IllegalStateException::class.java) { activity.calendarServices }
    }
}
