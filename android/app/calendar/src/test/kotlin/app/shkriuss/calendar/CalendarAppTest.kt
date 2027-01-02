package app.shkriuss.calendar

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.R as NotifyR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.sync.CourierHost
import app.shkriuss.feature.calendar.CalendarRepository
import app.shkriuss.feature.calendar.MY_CALENDAR
import app.shkriuss.feature.calendar.NewEvent
import app.shkriuss.feature.calendar.Span
import app.shkriuss.feature.calendar.Times
import app.shkriuss.feature.calendar.Timing
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The real [CalendarApp], with its own `Notify`, database and threads: that
 * it connects them (docs/architecture/notifications.md, "What an app
 * does"). What a reminder shows and when is tested on parts that the test
 * controls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = CalendarApp::class, qualifiers = "en-rGB")
class CalendarAppTest {
    private val app: CalendarApp = ApplicationProvider.getApplicationContext()
    private val device = NotifyTestDevice(app).also { it.allowNotifications(true) }

    /** The phone-only file (docs/apps/calendar/spec.md, "On this phone only"). */
    private val onThisPhone = app.getSharedPreferences("app.shkriuss.calendar", Context.MODE_PRIVATE)

    @After
    fun close() {
        waitForTheRemindersOf(app)
        app.calendar.database.close()
    }

    /** When the event of [reminderOfTheDentist] starts: a whole minute, 59 to 60 minutes ahead. */
    private val start = Instant.now().truncatedTo(ChronoUnit.MINUTES).plus(Duration.ofHours(1))

    /** Waits for the threads of the app, up to 30 seconds. */
    private fun eventually(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + Duration.ofSeconds(30).toNanos()
        while (!condition()) {
            check(System.nanoTime() < end) { "Never came: $what" }
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /**
     * Adds an event that starts in an hour by the computer's clock, which
     * the app reads. It has a reminder then, and one two hours before, which
     * is over. So nobody waits for the clock, and the save may take its
     * time: Calendar sets the alarm of the first, and then shows the other
     * late, as on a phone that was off at its time. Gives the `id` of the
     * event once that one shows and Calendar has written that it does.
     */
    private fun reminderOfTheDentist(): String {
        val local = start.atOffset(ZoneOffset.UTC)
        val minute = local.hour * 60 + local.minute
        val timing = Timing(Span(local.toLocalDate(), local.toLocalDate(), Times(minute, minute, "UTC")), repeat = null)
        // The start of the app sets alarms too. Once it is over, only the save can set this one.
        waitForTheRemindersOf(app)
        runBlocking { app.calendar.repository.addEvent(NewEvent(MY_CALENDAR, "Dentist", "", "", timing, reminders = listOf(0, 120))) }
        eventually("the alarm") { device.waitingAlarms() == listOf(start.toEpochMilli()) }
        val id = runBlocking { app.calendar.database.events().changedSince(0, 10).single().record.id }
        val late = start.minus(Duration.ofHours(2)).toEpochMilli()
        onThisPhone.edit().putLong("mark.$id", late - 1).commit()
        app.notify.sync()
        eventually("the alarm of the late one") { device.waitingAlarms() == listOf(late) }
        device.fireTheAlarm()
        eventually("the notification") { device.shown(id) != null }
        eventually("the end of the handler") { onThisPhone.getLong("mark.$id", 0) == late }
        return id
    }

    /** A folder stands where the file with the key of the app lock belongs, so nobody can tell whether the app lock is on. */
    private fun makeTheAppLockUncertain() = check(File(app.noBackupFilesDir, "shk-keys/file-key").mkdirs())

    @Test
    fun itSetsTheAlarmsShowsTheReminderAndTakesTheButton() {
        val id = reminderOfTheDentist()
        val time = DateTimeFormatter.ofPattern("HH:mm").format(start.atZone(ZoneId.systemDefault()))
        // Before midnight the event can be tomorrow's: then that word is before the time.
        assertEquals(listOf("Dentist", time), device.shown(id)?.let { listOf(it.title, it.text?.takeLast(time.length)) })
        device.press(id, 0)
        eventually("the end of the notification") { device.shown(id) == null }
        eventually("the alarm of the snooze") { device.waitingAlarms().singleOrNull()?.let { it > System.currentTimeMillis() && it < start.toEpochMilli() } ?: false }
    }

    @Test
    fun aStartTellsAndroidTheChannelAndRemovesWhatNoLongerFits() {
        val id = reminderOfTheDentist()
        assertEquals("Event reminders", device.channel("events")?.name)
        // As if Calendar had stopped before it wrote what it shows, and right after a delete. Only the look at the screen finds it then.
        onThisPhone.edit().clear().commit()
        val unfollowed = CalendarRepository(app.calendar.database, Clock.System, IdSource.RandomUuid)
        checkNotNull(runBlocking { unfollowed.deleteEvent(id) })
        app.notify.start()
        eventually("the end of the notification") { device.shown(id) == null }
    }

    @Test
    fun theSyncAppReachesTheSyncOfTheSameServices() {
        assertSame(app.calendar.courier, (app as CourierHost).courier)
    }

    @Test
    fun onceTheAppLockMayBeOnTheReminderOnScreenLosesItsText() {
        val id = reminderOfTheDentist()
        assertEquals("Dentist", device.shown(id)?.title)
        makeTheAppLockUncertain()
        ActivityScenario.launch(CalendarActivity::class.java).use {
            eventually("the hidden form") { device.shown(id)?.title == "Event reminders" }
        }
    }

    @Test
    fun whileNobodyCanTellWhetherTheAppLockIsOnNothingOfTheEventShows() {
        makeTheAppLockUncertain()
        val id = reminderOfTheDentist()
        assertEquals(listOf("Event reminders", app.getString(NotifyR.string.notify_text_hidden)), device.shown(id)?.let { listOf(it.title, it.text) })
    }
}
