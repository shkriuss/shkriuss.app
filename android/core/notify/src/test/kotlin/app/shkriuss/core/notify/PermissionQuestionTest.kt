package app.shkriuss.core.notify

import android.app.NotificationManager
import android.provider.Settings
import app.shkriuss.core.testing.TestClock
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [PermissionQuestion] on a real [Notify] and Robolectric's Android, where
 * a test allows notifications or not and turns a channel off. A test that
 * says "the user" does what Android's settings or Android's question do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class PermissionQuestionTest {
    private val context = RuntimeEnvironment.getApplication() as TestApp
    private val notificationManager = context.getSystemService(NotificationManager::class.java)

    private val reminders = NotifyChannel("reminders", android.R.string.ok, android.R.string.cancel, ChannelImportance.Urgent)
    private val summaries = NotifyChannel("summaries", android.R.string.copy, android.R.string.paste, ChannelImportance.Quiet)

    @Before
    fun anAppThatHasNotAsked() {
        context.notify = newNotify()
        context.notify.start()
        allow(false)
    }

    /** What the app class builds when the app starts. The worker runs each piece at once, so a test needs no waiting. */
    private fun newNotify(): Notify {
        val app = TestReminders(TestClock())
        return Notify(context, listOf(reminders, summaries), app, app, TestClock(), hidesText = { false }, worker = Executor { it.run() })
    }

    /** The user allows the app's notifications, or takes that back. */
    private fun allow(allowed: Boolean) = shadowOf(notificationManager).setNotificationsEnabled(allowed)

    /** The user turns [channel] off on Android's page for it. */
    private fun turnOff(channel: NotifyChannel) {
        notificationManager.getNotificationChannel(channel.id).importance = NotificationManager.IMPORTANCE_NONE
    }

    private fun newQuestion(channel: NotifyChannel = reminders) = PermissionQuestion(context.notify, channel)

    @Test
    fun atTheStartItKnowsWhatAndroidAllowsAndAsksNothing() {
        val notAsked = newQuestion()
        assertEquals(NotifyState.NotAsked, notAsked.permission.value)
        assertFalse("nothing asks before the app does", notAsked.asking.value)

        allow(true)
        assertEquals(NotifyState.Ready, newQuestion().permission.value)
    }

    @Test
    fun theDialogOpensWhileAndroidHasNotAskedAndClosesAgain() {
        val question = newQuestion()

        question.ask()
        assertTrue(question.asking.value)

        question.close()
        assertFalse(question.asking.value)
        assertEquals("closing the dialog is no answer to Android's question", NotifyState.NotAsked, question.permission.value)
    }

    @Test
    fun afterNotNowTheNextAskOpensTheDialogAgain() {
        val question = newQuestion()
        question.ask()
        question.close()

        question.ask()

        assertTrue(question.asking.value)
    }

    @Test
    fun afterANoTheDialogNeverOpensAgainAlsoInANewStartOfTheApp() {
        val question = newQuestion()
        question.ask()
        question.close()

        question.answered()

        assertEquals(NotifyState.Denied, question.permission.value)
        question.ask()
        assertFalse(question.asking.value)
        context.notify = newNotify()
        val afterAStart = newQuestion()
        afterAStart.ask()
        assertEquals(NotifyState.Denied, afterAStart.permission.value)
        assertFalse(afterAStart.asking.value)
    }

    @Test
    fun afterAYesNotificationsShowAndTheDialogNeverOpensAgain() {
        val question = newQuestion()
        question.ask()
        question.close()

        allow(true)
        question.answered()

        assertEquals(NotifyState.Ready, question.permission.value)
        question.ask()
        assertFalse(question.asking.value)
        // The user takes it back in Android's settings later. That is a no, and the app does not ask again.
        allow(false)
        question.ask()
        assertEquals(NotifyState.Denied, question.permission.value)
        assertFalse(question.asking.value)
    }

    @Test
    fun withTheChannelOffTheDialogStaysClosed() {
        allow(true)
        turnOff(reminders)
        val question = newQuestion()

        question.ask()

        assertEquals(NotifyState.ChannelOff, question.permission.value)
        assertFalse(question.asking.value)
    }

    @Test
    fun aChangeInAndroidsSettingsShowsAfterARefreshAndOpensNothing() {
        val question = newQuestion()

        allow(true)
        assertEquals("nothing tells the app by itself", NotifyState.NotAsked, question.permission.value)
        question.refresh()
        assertEquals(NotifyState.Ready, question.permission.value)

        allow(false)
        question.refresh()
        assertEquals(NotifyState.NotAsked, question.permission.value)
        assertFalse("only the app asks", question.asking.value)
    }

    @Test
    fun aRefreshLeavesAnOpenDialogOpen() {
        val question = newQuestion()
        question.ask()

        question.refresh()

        assertTrue(question.asking.value)
    }

    @Test
    fun askingReadsWhatAndroidAllowsNowAndNotTheLastAnswer() {
        val allowedMeanwhile = newQuestion()
        allow(true)
        allowedMeanwhile.ask()
        assertFalse(allowedMeanwhile.asking.value)
        assertEquals("the line of the app follows at once", NotifyState.Ready, allowedMeanwhile.permission.value)

        val takenBackMeanwhile = newQuestion()
        allow(false)
        takenBackMeanwhile.ask()
        assertTrue(takenBackMeanwhile.asking.value)
        assertEquals(NotifyState.NotAsked, takenBackMeanwhile.permission.value)
    }

    @Test
    fun eachQuestionIsAboutItsOwnChannel() {
        allow(true)
        turnOff(reminders)

        assertEquals(NotifyState.ChannelOff, newQuestion(reminders).permission.value)
        assertEquals(NotifyState.Ready, newQuestion(summaries).permission.value)
        val page = newQuestion(reminders).settingsIntent()
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, page.action)
        assertEquals("reminders", page.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals(context.packageName, page.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun afterANoTheSettingsPageIsThatOfTheApp() {
        val question = newQuestion()
        question.answered()

        val page = question.settingsIntent()

        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, page.action)
        assertEquals(context.packageName, page.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }
}
