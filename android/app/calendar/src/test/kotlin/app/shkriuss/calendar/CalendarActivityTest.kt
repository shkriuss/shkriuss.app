package app.shkriuss.calendar

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.calendar.CalendarMessage
import app.shkriuss.feature.calendar.MY_CALENDAR
import app.shkriuss.feature.calendar.NewEvent
import app.shkriuss.feature.calendar.Span
import app.shkriuss.feature.calendar.Timing
import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Calendar's one activity does itself (docs/apps/calendar/spec.md,
 * "Deleting and the wipe" and "The clock or the time zone changes"): when
 * Calendar leaves the screen, the Undo of the snackbar ends and what it
 * would bring back is wiped, but a turn of the phone keeps it; and when
 * Calendar comes back, today is right at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarActivityTest {
    private val test: TestCalendar = ApplicationProvider.getApplicationContext<UnlockedCalendarApp>().test
    private val today: LocalDate = THE_TIME.toLocalDate()

    private fun titles(): List<String> = runBlocking { test.database.events().changedSince(0, 10).map { it.title } }

    /** Adds "Dentist", deletes it, and gives the snackbar that offers its Undo. */
    private fun deleteAnEvent(): CalendarMessage? = runBlocking {
        val services = test.services
        services.repository.addEvent(NewEvent(MY_CALENDAR, "Dentist", "", "", Timing(Span(today, today, times = null), repeat = null), emptyList()))
        val id = test.database.events().changedSince(0, 10).single().record.id
        services.snackbars.offer(services.snackbars.leaveCount(), deleting = id) { services.repository.deleteEvent(id)?.let(CalendarMessage::Deleted) }
    }

    @Test
    fun leavingCalendarEndsTheUndoAndTheDeletedEventIsWiped() {
        ActivityScenario.launch(CalendarActivity::class.java).use { scenario ->
            assertEquals(deleteAnEvent(), test.services.snackbars.current.value)
            assertEquals(listOf("Dentist"), titles())

            // Another app comes to the front.
            scenario.moveToState(Lifecycle.State.CREATED)

            val end = System.nanoTime() + Duration.ofSeconds(5).toNanos()
            while (titles() != listOf("") && System.nanoTime() < end) Thread.sleep(10)
            assertEquals("Wiped within five seconds", listOf(""), titles())
            assertNull(test.services.snackbars.current.value)
        }
    }

    @Test
    fun turningThePhoneKeepsTheUndo() {
        ActivityScenario.launch(CalendarActivity::class.java).use { scenario ->
            val message = deleteAnEvent()
            scenario.recreate()
            Thread.sleep(500)
            assertTrue(message != null && message == test.services.snackbars.current.value)
            assertEquals(listOf("Dentist"), titles())
        }
    }

    @Test
    fun whenCalendarComesBackTodayIsRightAtOnce() {
        ActivityScenario.launch(CalendarActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.CREATED)
            test.clock.advanceBy(Duration.ofDays(1).toMillis())
            assertEquals(today, test.services.now.reading.value.today)
            scenario.moveToState(Lifecycle.State.STARTED)
            assertEquals(today.plusDays(1), test.services.now.reading.value.today)
            assertEquals("The chosen day moves with it", today.plusDays(1), test.services.chosenDay.current.chosen)
        }
    }
}
