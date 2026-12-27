package app.shkriuss.calendar

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.notify.R as NotifyR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.notify.fixtures.ShownNotification
import app.shkriuss.feature.calendar.MY_CALENDAR
import app.shkriuss.feature.calendar.NewEvent
import app.shkriuss.feature.calendar.Span
import app.shkriuss.feature.calendar.Times
import app.shkriuss.feature.calendar.Timing
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A reminder in the whole app (docs/apps/calendar/spec.md, "The
 * notification"): who sees its text with the app lock on, locked or off,
 * and the screen that a tap starts. The keys and the app lock are real.
 */
@RunWith(RobolectricTestRunner::class)
class RemindersOfCalendarTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val test: TestCalendar = (app as CalendarTestApp).test
    private val device = NotifyTestDevice(app).also { it.allowNotifications(true) }

    @After
    fun close() = test.database.close()

    /** "Dentist" in "Main Street 5", today at 14:00: shown 15 minutes before. */
    private fun reminderOfTheDentist(): ShownNotification {
        val day = THE_TIME.toLocalDate()
        val timing = Timing(Span(day, day, Times(startMinute = 14 * 60, endMinute = 15 * 60, zone = "UTC")), repeat = null)
        runBlocking { test.services.repository.addEvent(NewEvent(MY_CALENDAR, "Dentist", "Main Street 5", "Bring the letter", timing, reminders = listOf(15))) }
        test.clock.nowMillis = device.waitingAlarms().single()
        device.fireTheAlarm()
        val id = runBlocking { test.database.events().changedSince(0, 10).single().record.id }
        return checkNotNull(device.shown(id)) { "No reminder shows" }.also { assertEquals("The tap names the event by its ID alone", id, it.tap?.identifier) }
    }

    private fun checkThatItIsHidden(shown: ShownNotification) {
        assertEquals(listOf("Event reminders", app.getString(NotifyR.string.notify_text_hidden)), listOf(shown.title, shown.text))
        assertEquals("No button", emptyList<String>(), shown.buttons)
    }

    @Test
    @Config(application = UnlockedCalendarApp::class)
    fun withoutTheAppLockItShowsTheEventAndATapStartsCalendarAnew() {
        val shown = reminderOfTheDentist()
        assertEquals("Dentist", shown.title)
        assertEquals("Main Street 5", shown.text?.substringAfter(" · "))
        assertFalse("The note stays inside Calendar", "letter" in shown.text.orEmpty())
        val tap = checkNotNull(shown.tap)
        assertEquals(CalendarActivity::class.java.name, tap.component?.className)
        assertEquals("An open form closes", Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK, tap.flags)
        assertEquals("No text goes with it", listOf(null, null), listOf(tap.extras, tap.data))
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun withTheAppLockOnNothingOfTheEventShows() = checkThatItIsHidden(reminderOfTheDentist())

    @Test
    @Config(application = LockedCalendarApp::class)
    fun whileCalendarIsLockedTheReminderStillComesAndNothingOfTheEventShows() = checkThatItIsHidden(reminderOfTheDentist())
}
