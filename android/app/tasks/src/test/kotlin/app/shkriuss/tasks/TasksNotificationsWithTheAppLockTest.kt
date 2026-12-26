package app.shkriuss.tasks

import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.notify.R as NotifyR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.LOCK_SCREEN_TEST_TAG
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.tasks.Due
import app.shkriuss.feature.tasks.R
import app.shkriuss.feature.tasks.TaskEdit
import app.shkriuss.feature.tasks.TasksAlarms
import java.time.ZoneOffset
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
 * A task's reminder while the app lock is on (docs/apps/tasks/spec.md,
 * "The notification", which takes who sees the title from Reminders): it
 * shows only "Task reminders" and the fixed text of core/notify, with no
 * buttons, so its title is not on a phone that someone else holds. A tap
 * opens Tasks, behind its lock screen, and the task's list and form after
 * the unlock.
 *
 * The app class has the app lock on, with real keys, and the text of
 * notifications hidden, which is the default. The alarm is fired as
 * Android fires it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppLockOnTasksApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TasksNotificationsWithTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<AppLockOnTasksApp>()
    private val device = NotifyTestDevice(app)
    private var scenario: ActivityScenario<TasksActivity>? = null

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
        val bank = seed { addTask("Call the bank", Due(THE_TIME.toLocalDate(), null, 14 * 60)) }
        val due = THE_TIME.toLocalDate().atTime(14, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(listOf(due), device.waitingAlarms())

        app.test.clock.nowMillis = due
        device.fireTheAlarm()

        val shown = checkNotNull(device.shown(bank.id)) { "No reminder shows" }
        assertEquals("only the name of the channel", "Task reminders", shown.title)
        assertEquals(app.getString(NotifyR.string.notify_text_hidden), shown.text)
        assertEquals("no Done and no Snooze", emptyList<String>(), shown.buttons)
        assertEquals("a tap opens Tasks", TasksActivity::class.java.name, shown.tap?.component?.className)
        assertEquals(TasksAlarms.CHANNEL.id, shown.channelId)
    }

    @Test
    fun aTapWhileLockedOpensTheListTheTaskIsInAfterTheUnlock() {
        use24HourClock()
        val (bank, work) = seed {
            val home = addAList("Home")
            val work = addAList("Work")
            addTask("Call the bank", Due(THE_TIME.toLocalDate(), null, 14 * 60), listId = home.id) to work
        }
        lockTheApp()

        scenario = ActivityScenario.launch(Intent(app, TasksActivity::class.java).setIdentifier(bank.id))
        AppLockCheck.checkLockedNow(compose, TasksActivity::class.java.name)

        // Sync moves the task while the lock screen shows.
        seed { changeTask(bank.id, TaskEdit(listId = work.id)) }
        unlock()

        compose.waitForText(words(R.string.tasks_edit_task))
        compose.onNode(hasText(words(R.string.tasks_lists)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
            .assertIsSelected()
        compose.waitFor(hasText("Work") and isHeading())
        compose.field(words(R.string.tasks_title)).assert(hasText("Call the bank"))
    }
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** How long the lock screen's background thread may take to open its prompt, or to close after it. */
private const val WAIT_MILLIS = 5_000L
