package app.shkriuss.feature.calendar

import android.app.Activity
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the app class starts: the sweep of every start
 * (docs/apps/calendar/spec.md, "Deleting and the wipe", points 4 and 6),
 * and how the writes and the reminders belong together.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class)
class CalendarServicesTest {
    private val database = memoryDatabase()
    private val clock = clockAt()
    private val ids = TestIdSource()
    private val app: RemindersTestApp = ApplicationProvider.getApplicationContext()
    private val keystore = SoftwareKeysApp(File(app.filesDir, "shk-keys"), CalendarServices.APP_NAME)
    private val services = CalendarServices(
        app,
        CalendarDatabase.file(app),
        database,
        clock,
        ids,
        Intent(),
        notify = { app.notify },
        keystore.crypto,
        Dispatchers.Unconfined,
    ) { TBILISI }

    /** The repository of an earlier run of Calendar, which stopped before its Undo ended. */
    private val earlier = CalendarRepository(database, clock, ids, checkpoint = { true })

    @Before
    fun startNotify() {
        val reminders = services.reminders
        app.notify = Notify(app, listOf(EventReminders.CHANNEL), reminders, reminders, clock, hidesText = { false }, worker = { it.run() })
    }

    @After
    fun close() {
        // The work of a start ends first, or it finds the database closed.
        val running = services.scope.coroutineContext.job
        runBlocking { withTimeout(LONGEST_MILLIS) { running.cancelAndJoin() } }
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
    fun aSaveSetsTheAlarmOfItsEvent() {
        runBlocking { services.repository.addEvent(newEvent("Birthday", once(allDay(NOV_16)), reminders = listOf(-600))) }
        assertEquals("At 10:00 in the zone of the phone", listOf(millisOf(NOV_16.atTime(10, 0))), NotifyTestDevice(app).waitingAlarms())
        assertEquals(1, ReminderMemory.of(app).all().size)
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
