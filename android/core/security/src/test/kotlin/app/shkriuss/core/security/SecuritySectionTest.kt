package app.shkriuss.core.security

import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performClick
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTheme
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
 * The section "Security" of an app's Settings ([SecuritySectionContent]):
 * what each row says for each state of the keys, as a person sees it and as
 * TalkBack reads it, and what a tap on it opens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestHostApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecuritySectionTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The plain activity is in no manifest, so it is added to Robolectric's package manager first. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(compose)

    private val app get() = compose.activity.application as TestHostApp
    private var keys by mutableStateOf(KeysNow(RecoveryKeyLine.NOT_SET_UP, AppLockLine.OFF))

    /** What the app went on with, once the recovery key was there. */
    private val ready = mutableListOf<RecoveryKeyNeed>()

    private fun show() {
        compose.setContent {
            ShkTheme {
                val firstNeed = rememberRecoveryKeyFirstNeedState()
                RecoveryKeyFirstNeed(firstNeed, onReady = { ready += it }, background = inline)
                Column { SecuritySectionContent(keys, firstNeed) }
            }
        }
        compose.waitForIdle()
    }

    /** The screen that a tap opened, or null. */
    private fun opened(): Intent? = shadowOf(compose.activity).peekNextStartedActivity()

    private fun tap(row: String) {
        compose.onNode(hasText(row) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    @Test
    fun theSectionHasAHeaderAndTwoRowsThatCanBeTapped() {
        show()

        compose.onNode(hasText("Security")).assert(isHeading())
        listOf("Recovery key", "App lock").forEach {
            compose.onNode(hasText(it) and hasClickAction()).assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(2)
    }

    @Test
    fun eachStateOfTheRecoveryKeyHasItsWords() {
        show()
        val words = mapOf(
            RecoveryKeyLine.NOT_SET_UP to "Not set up",
            RecoveryKeyLine.UNFINISHED to "Setup not finished",
            RecoveryKeyLine.SET_UP to "Set up",
            RecoveryKeyLine.NOT_READ to "Could not be read now",
        )
        assertEquals(RecoveryKeyLine.entries.toSet(), words.keys)
        words.forEach { (state, said) ->
            keys = KeysNow(state, AppLockLine.OFF)
            compose.waitForIdle()

            compose.onNode(hasText(said) and hasContentDescription("Recovery key, $said") and hasClickAction()).assertExists()
            compose.onNode(hasContentDescription("App lock, Off")).assertExists()
        }
    }

    @Test
    fun eachStateOfTheAppLockHasItsWords() {
        show()
        val words = mapOf(AppLockLine.OFF to "Off", AppLockLine.ON to "On", AppLockLine.NEEDS_REPAIR to "Needs repair")
        assertEquals(AppLockLine.entries.toSet(), words.keys)
        words.forEach { (state, said) ->
            keys = KeysNow(RecoveryKeyLine.SET_UP, state)
            compose.waitForIdle()

            compose.onNode(hasText(said) and hasContentDescription("App lock, $said") and hasClickAction()).assertExists()
            compose.onNode(hasContentDescription("Recovery key, Set up")).assertExists()
        }
    }

    /** Also with no recovery key, and while nobody can tell: that screen says what is wrong. */
    @Test
    fun theRecoveryKeyAlwaysOpensTheSecurityScreen() {
        show()
        RecoveryKeyLine.entries.forEach { state ->
            keys = KeysNow(state, AppLockLine.OFF)
            compose.waitForIdle()

            tap("Recovery key")

            assertEquals("$state", ComponentName(app, SecurityActivity::class.java), opened()?.component)
            shadowOf(compose.activity).nextStartedActivity
        }
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        assertEquals(emptyList<RecoveryKeyNeed>(), ready)
    }

    @Test
    fun theAppLockAsksForTheRecoveryKeyFirst() {
        show()

        tap("App lock")

        compose.onNode(hasText(app.getString(R.string.sec_first_need_app_lock_text))).assertExists()
        assertEquals(emptyList<RecoveryKeyNeed>(), ready)
        assertNull(opened())
    }

    @Test
    fun withARecoveryKeyTheAppGoesOnToTheAppLock() {
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        show()

        tap("App lock")

        assertEquals(listOf(RecoveryKeyNeed.APP_LOCK), ready)
        compose.onAllNodes(isDialog()).assertCountEquals(0)
    }
}
