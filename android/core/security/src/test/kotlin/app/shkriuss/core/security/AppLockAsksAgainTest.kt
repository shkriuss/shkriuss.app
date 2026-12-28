package app.shkriuss.core.security

import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The app lock screen of an app whose app lock is on, started as Android
 * starts it: it asks for the system prompt when it opens, and again after
 * each lock, also one that comes while its settings show.
 *
 * The first frame after a lock is drawn before the background thread has
 * read the keys again. A test can hold that thread ([holdTheReads]), so
 * that this order is the same on every machine.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestHostApp::class, shadows = [KeyRecordingBiometricPrompt::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppLockAsksAgainTest {
    private val compose = createAndroidComposeRule<AppLockActivity>()

    /** The app lock is on, and the app is unlocked, before the screen starts. */
    private val lockOn = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication() as TestHostApp
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
            val key = app.crypto.setup.createRecoveryKey()
            app.crypto.setup.storeDerivedKeys(key)
            app.crypto.appLock.beginTurnOn(app.crypto.setup.checkAllWords(key)!!).finish()
            app.appLock.turnedOn(app.appLock.unlockMark())
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(lockOn).around(compose)

    private val app get() = compose.activity.application as TestHostApp
    private val model get() = ViewModelProvider(compose.activity)[AppLockViewModel::class.java]

    private fun waitFor(what: String, condition: () -> Boolean) {
        try {
            compose.waitUntil(WAIT_MILLIS, condition)
        } catch (late: ComposeTimeoutException) {
            throw AssertionError("$what, after $WAIT_MILLIS ms", late)
        }
    }

    private fun prompt(): PromptRequest? = (model.state.value as? AppLockAsking)?.prompt

    /** Waits for the system prompt, answers it, and waits until the settings show. */
    private fun answerThePrompt() {
        waitFor("the screen asks for the system prompt") { prompt() != null }
        val asked = checkNotNull(prompt())
        compose.runOnUiThread { model.onPromptResult(asked, PromptOutcome.SUCCEEDED) }
        waitFor("the settings show") { compose.onAllNodes(hasText(turnOff())).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun turnOff() = compose.activity.getString(R.string.sec_turn_off)

    /** Holds every read of a key file on a background thread until [action] is done. */
    private fun holdTheReads(action: () -> Unit) {
        val released = CountDownLatch(1)
        app.keys.keysetReadFails = {
            if (Looper.myLooper() != Looper.getMainLooper()) released.await(WAIT_MILLIS, TimeUnit.MILLISECONDS)
            false
        }
        try {
            action()
        } finally {
            released.countDown()
            app.keys.keysetReadFails = null
        }
    }

    private fun leave() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("the app locks when it leaves the screen", AppGate.LOCKED, app.appLock.gate.value)
    }

    private fun comeBack() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    @Test
    fun afterALockWhileTheSettingsShowItAsksAgain() {
        answerThePrompt()

        repeat(LOCKS) {
            leave()
            holdTheReads {
                comeBack()
                compose.onNodeWithText(turnOff()).assertDoesNotExist()
                assertNull("no prompt before the keys are read", prompt())
            }
            answerThePrompt()
            assertEquals(AppGate.OPEN, app.appLock.gate.value)
        }
    }

    private companion object {
        /** How long a test waits for the screen's background thread. It is done in a few milliseconds. */
        const val WAIT_MILLIS = 5_000L

        /** More than one: the screen asks after each lock, not only after the first. */
        const val LOCKS = 2
    }
}
