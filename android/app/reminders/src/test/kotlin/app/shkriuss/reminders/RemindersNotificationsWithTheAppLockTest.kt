package app.shkriuss.reminders

import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.notify.R as NotifyR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.LOCK_SCREEN_TEST_TAG
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.reminders.R
import app.shkriuss.feature.reminders.RemindersAlarms
import app.shkriuss.feature.reminders.Repeat
import app.shkriuss.feature.reminders.Schedule
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBiometricPrompt

/**
 * A reminder while the app lock is on (docs/apps/reminders/spec.md, "The
 * notification", who sees the title, point 2): it shows only "Reminders"
 * and the fixed text of core/notify, with no buttons, so its title is not
 * on a phone that someone else holds. A tap opens Reminders, behind its
 * lock screen, and the form of the reminder after the unlock.
 *
 * The app class has the app lock on, with real keys, and the text of
 * notifications hidden, which is the default. The alarm is fired as
 * Android fires it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppLockOnRemindersApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemindersNotificationsWithTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<AppLockOnRemindersApp>()
    private val device = NotifyTestDevice(app)
    private var scenario: ActivityScenario<RemindersActivity>? = null

    @After
    fun closeTheScreenAndTheDatabase() {
        scenario?.close()
        app.test.database.close()
    }

    /** Locks the app as the screen turning off does, then turns the screen on again, as the user does to tap a notification. */
    private fun lockTheApp() {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.turnScreenOn(false)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
        power.turnScreenOn(true)
    }

    /** Answers Android's own system prompt of the lock screen, as the user does, and waits until the lock screen is gone. */
    private fun unlock() {
        compose.waitUntil(WAIT_MILLIS) { ShadowBiometricPrompt.getCurrentPrompt() != null }
        compose.runOnIdle { ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully() }
        compose.waitForGone(hasTestTag(LOCK_SCREEN_TEST_TAG))
    }

    @Test
    fun withTheAppLockOnAReminderShowsInItsHiddenFormWithoutButtons() {
        device.allowNotifications(true)
        val pills = runBlocking {
            app.test.services.repository.addSaved("Pills", Schedule(Repeat.DAILY, THE_TIME.toLocalDate(), 9 * 60))
        }
        val due = THE_TIME.toLocalDate().plusDays(1).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(listOf(due), device.waitingAlarms())

        app.test.clock.nowMillis = due
        device.fireTheAlarm()

        val shown = checkNotNull(device.shown(pills.id)) { "No reminder shows" }
        assertEquals("only the name of the channel", "Reminders", shown.title)
        assertEquals(app.getString(NotifyR.string.notify_text_hidden), shown.text)
        assertEquals("no Done and no Snooze", emptyList<String>(), shown.buttons)
        assertEquals("a tap opens Reminders", RemindersActivity::class.java.name, shown.tap?.component?.className)
        assertEquals(RemindersAlarms.CHANNEL.id, shown.channelId)
    }

    @Test
    fun aTapWhileLockedOpensTheFormOfTheReminderAfterTheUnlock() {
        val pills = runBlocking {
            app.test.services.repository.addSaved("Pills", Schedule(Repeat.DAILY, THE_TIME.toLocalDate(), 9 * 60))
        }
        lockTheApp()

        scenario = ActivityScenario.launch(Intent(app, RemindersActivity::class.java).setIdentifier(pills.id))
        AppLockCheck.checkLockedNow(compose, RemindersActivity::class.java.name)
        unlock()

        compose.waitForText(words(R.string.reminders_edit_reminder))
        compose.onNode(hasText(words(R.string.reminders_upcoming)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
            .assertIsSelected()
        compose.field(words(R.string.reminders_title)).assert(hasText("Pills"))
    }
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** How long the lock screen's background thread may take to open its prompt, or to close after it. */
private const val WAIT_MILLIS = 5_000L
