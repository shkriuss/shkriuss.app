package app.shkriuss.calendar

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.LOCK_SCREEN_TEST_TAG
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.EventReminders
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.Timing
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBiometricPrompt

/**
 * The screens and the reminders together (docs/apps/calendar/spec.md, "The
 * notification", point 3, "Month", point 2, and "As in the other apps",
 * asking for notifications): a tap on a notification starts the real
 * activity with the event's id, after the app lock. Then the line in Month
 * and Upcoming, the question before Android's own, and **Open settings**.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarNotificationsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val device = NotifyTestDevice(app)
    private var scenario: ActivityScenario<CalendarActivity>? = null
    private val thursday = TODAY.plusDays(3)

    @Before
    fun withNotificationsAllowed() {
        use24HourClock()
        device.allowNotifications(true)
    }

    @After
    fun closeTheScreen() {
        scenario?.close()
    }

    private fun start(ready: String = words(R.string.calendar_nothing_on_this_day), intent: Intent = Intent(app, CalendarActivity::class.java)) {
        scenario = ActivityScenario.launch(intent)
        compose.waitForText(ready)
    }

    /** What a tap on the notification of the event [id] starts. */
    private fun tapOn(id: String): Intent = Intent(app, CalendarActivity::class.java).setIdentifier(id)

    private fun nothingShows(text: String) {
        compose.waitForIdle()
        assertTrue("$text shows", compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty())
    }

    private fun heading(day: LocalDate) = hasText(format.longDay(day, TODAY)) and isHeading()

    /** "Standup", with the reminder of Thursday's on screen, which came the day before. */
    private fun standupOnScreen(): String {
        val id = seed { newEvent("Standup", STANDUP, reminders = listOf(1_440)) }
        testApp.test.setClock(THE_TIME.withHour(14).withMinute(0).plusDays(2))
        device.fireTheAlarm()
        checkNotNull(device.shown(id)) { "No reminder shows" }
        return id
    }

    @Test
    fun aTapOnAReminderOpensMonthOnItsDayWithTheSheetOfItsDate() {
        val id = standupOnScreen()
        start(ready = words(R.string.calendar_edit), intent = checkNotNull(device.shown(id)?.tap))
        compose.waitForText("Thu, Nov 19, 2026, 14:00 – 15:00")
        compose.waitFor(rowMatcher("Thursday, November 19") and isSelected())
        compose.onNode(destination(R.string.calendar_month)).assertIsSelected()
    }

    @Test
    fun aTapOnAnEventThatIsGoneOpensMonthOnToday() {
        val id = standupOnScreen()
        seed { deleteEvent(id) }
        start(intent = tapOn(id))
        compose.waitFor(rowMatcher("Wednesday, November 18") and isSelected())
        nothingShows(words(R.string.calendar_edit))
    }

    @Test
    fun turningThePhoneAfterATapLeavesTheScreenAsTheUserLeftIt() {
        val id = standupOnScreen()
        start(ready = words(R.string.calendar_edit), intent = tapOn(id))
        compose.tap(R.string.calendar_delete)
        compose.tap("Only ", substring = true)
        compose.waitForText(words(R.string.calendar_date_deleted))
        compose.waitForGone(hasText(words(R.string.calendar_edit)))
        checkNotNull(scenario).recreate()
        compose.waitFor(heading(thursday))
        nothingShows(words(R.string.calendar_edit))
    }

    /** The tap started the task, so Android passes its intent again when the user opens Calendar from Recents. */
    @Test
    fun openingCalendarAgainFromRecentsDoesNotOpenTheSheetOfAnOldTap() {
        val id = standupOnScreen()
        start(intent = tapOn(id).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        // The event of a tap is looked up on another thread. Once Upcoming has read all events, that would be over.
        compose.goTo(R.string.calendar_upcoming)
        compose.waitFor(rowMatcher("Standup, "))
        nothingShows(words(R.string.calendar_edit))
        compose.goTo(R.string.calendar_month)
        compose.waitFor(rowMatcher("Wednesday, November 18") and isSelected())
    }

    @Test
    @Config(application = AppLockOnCalendarApp::class)
    fun aTapWhileLockedOpensTheSheetOnlyAfterTheUnlock() {
        val id = seed { newEvent("Dentist", Timing(timed(TODAY, "09:00", "10:00"), repeat = null), reminders = listOf(0)) }
        lockTheApp()
        scenario = ActivityScenario.launch(tapOn(id))
        AppLockCheck.checkLockedNow(compose, CalendarActivity::class.java.name)
        unlock()
        compose.waitForText(words(R.string.calendar_edit))
        compose.waitForText("Mon, Nov 16, 2026, 09:00 – 10:00")
    }

    /** Locks the app as the screen turning off does, then turns the screen on again, as the user does to tap a notification. */
    private fun lockTheApp() {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.turnScreenOn(false)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
        power.turnScreenOn(true)
    }

    /** Answers Android's own prompt of the lock screen, as the user does, and waits until the lock screen is gone. */
    private fun unlock() {
        compose.waitUntil(WAIT_MILLIS) { ShadowBiometricPrompt.getCurrentPrompt() != null }
        compose.runOnIdle { ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully() }
        compose.waitForGone(hasTestTag(LOCK_SCREEN_TEST_TAG))
    }

    // The line and the question.

    @Test
    fun beforeAndroidAskedMonthAndUpcomingSaySoAndAllowExplainsFirst() {
        device.allowNotifications(false)
        seed { newEvent("Dentist", Timing(timed(TODAY, "14:00", "15:00"), repeat = null), reminders = listOf(15)) }
        start(ready = words(R.string.calendar_line_not_asked))
        compose.goTo(R.string.calendar_upcoming)
        compose.waitForText(words(R.string.calendar_line_not_asked))
        compose.tap(R.string.calendar_allow)
        compose.waitForText(words(R.string.calendar_question_text))
        compose.tap(R.string.calendar_not_now)
        compose.waitForGone(hasText(words(R.string.calendar_question_text)))
        compose.onNode(hasText(words(R.string.calendar_line_not_asked))).assertExists()
        checkNotNull(scenario).onActivity { assertNull("Android was not asked", shadowOf(it).lastRequestedPermission) }
    }

    @Test
    fun withNoReminderToComeThereIsNoLine() {
        device.allowNotifications(false)
        seed { newEvent("Dentist", timed(TODAY, "14:00", "15:00")) }
        start(ready = "Dentist")
        nothingShows(words(R.string.calendar_line_not_asked))
    }

    @Test
    fun aSaveWithAReminderExplainsAndContinueStartsAndroidsQuestion() {
        device.allowNotifications(false)
        start()
        compose.tap(R.string.calendar_add_event)
        compose.waitForText(words(R.string.calendar_new_event))
        compose.onNode(field(words(R.string.calendar_title))).performTextInput("Dentist")
        compose.tap(R.string.calendar_save)
        compose.waitForText(words(R.string.calendar_question_text))
        compose.tap(R.string.calendar_continue)
        checkNotNull(scenario).onActivity { activity ->
            val asked = checkNotNull(shadowOf(activity).lastRequestedPermission) { "Android's question was not asked" }
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())
        }
        // Robolectric shows no question: the request comes back without a yes, as a no does.
        compose.waitForText(words(R.string.calendar_line_denied))
        compose.waitFor(rowMatcher("Dentist, "))
    }

    @Test
    fun aSaveWithNoReminderAsksNothing() {
        device.allowNotifications(false)
        start()
        compose.tap(R.string.calendar_add_event)
        compose.waitForText(words(R.string.calendar_new_event))
        compose.onNode(field(words(R.string.calendar_title))).performTextInput("Dentist")
        compose.tap(readsAs("Remove the reminder 15 minutes before"))
        compose.tap(R.string.calendar_save)
        compose.waitForText(words(R.string.calendar_event_added))
        nothingShows(words(R.string.calendar_question_text))
    }

    @Test
    fun afterANoOpenSettingsOpensAndroidsPageForCalendar() {
        device.allowNotifications(false)
        testApp.test.notify.permissionAnswered()
        seed { newEvent("Dentist", Timing(timed(TODAY, "14:00", "15:00"), repeat = null), reminders = listOf(15)) }
        start(ready = words(R.string.calendar_line_denied))
        compose.tap(hasText(words(R.string.calendar_open_settings)) and hasClickAction())
        val opened = checkNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened.action)
        assertEquals(app.packageName, opened.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun withTheChannelOffTheLineSaysSoAndOpenSettingsOpensTheChannel() {
        seed { newEvent("Dentist", Timing(timed(TODAY, "14:00", "15:00"), repeat = null), reminders = listOf(15)) }
        device.turnOff(EventReminders.CHANNEL)
        start(ready = words(R.string.calendar_line_channel_off))
        compose.tap(R.string.calendar_open_settings)
        val opened = checkNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, opened.action)
        assertEquals(EventReminders.CHANNEL.id, opened.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }

    private companion object {
        const val WAIT_MILLIS = 30_000L
    }
}
