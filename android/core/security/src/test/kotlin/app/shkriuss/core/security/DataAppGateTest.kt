package app.shkriuss.core.security

import android.content.ComponentName
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.testing.findDamaged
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
 * The one gate of an app with a database ([DataAppGate]): the app lock
 * comes first, then the question about a damaged file, then the screens of
 * the app. What each of the two shows is in [AppLockGateTest] and
 * [DamagedFileGateTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestHostApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DataAppGateTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The plain activity is in no manifest, so it is added to Robolectric's package manager first. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(compose)

    private val app get() = compose.activity.application as TestHostApp
    private val file by lazy { DatabaseFile(app, "data-app-gate-test.db", folders = emptyList()) }

    private fun show() {
        compose.setContent { ShkTheme { DataAppGate(file, WORDS) { ShkText(CONTENT) } } }
        compose.waitForIdle()
    }

    private fun turnOnTheAppLock() {
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.appLock.beginTurnOn(checkNotNull(app.crypto.setup.checkAllWords(key))).finish()
        compose.runOnUiThread { app.appLock.turnedOn(app.appLock.unlockMark()) }
        compose.waitForIdle()
    }

    private fun leaveAndComeBack() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor("Unlock")
    }

    /** Answers the system prompt of the lock screen, as Android does when the user answers it. */
    private fun unlock() {
        val model = ViewModelProvider(compose.activity)[UnlockViewModel::class.java]
        compose.waitUntil(WAIT_MILLIS) { model.state.value.prompt != null }
        compose.runOnUiThread { model.onPromptResult(checkNotNull(model.state.value.prompt), PromptOutcome.SUCCEEDED) }
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(hasText("Unlock")).fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
    }

    private fun waitFor(text: String) = compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    /** Of the lock screen, the question and the screens of the app, only [shown] shows. */
    private fun assertOnly(shown: String) {
        compose.waitForIdle()
        listOf("Unlock", question, CONTENT).forEach { text ->
            if (text == shown) compose.onNodeWithText(text).assertExists() else compose.onNodeWithText(text).assertDoesNotExist()
        }
    }

    private val question: String get() = app.getString(R.string.sec_failed)

    @Test
    fun theScreensOfTheAppShowWithoutAnAppLockAndADamagedFile() {
        show()

        assertOnly(CONTENT)
    }

    @Test
    fun theQuestionAboutADamagedFileTakesTheirPlace() {
        findDamaged(file)

        show()

        assertOnly(question)
    }

    /** The question tells that the app holds records, and its answers change them. */
    @Test
    fun whileTheAppIsLockedNothingAsksAboutADamagedFile() {
        turnOnTheAppLock()
        findDamaged(file)
        show()
        assertOnly(question)

        leaveAndComeBack()

        assertOnly("Unlock")
        unlock()
        assertOnly(question)
    }

    @Test
    fun aDamageThatIsFoundWhileTheAppIsLockedWaitsForTheUnlock() {
        turnOnTheAppLock()
        show()
        assertOnly(CONTENT)
        leaveAndComeBack()

        findDamaged(file)

        assertOnly("Unlock")
        unlock()
        assertOnly(question)
    }

    private companion object {
        const val CONTENT = "The screens of the app"
        const val WAIT_MILLIS = 5_000L

        /** Words of this module in place of an app's own. */
        val WORDS = DamagedFileWords(R.string.sec_failed, R.string.sec_unfinished, R.string.sec_no_key, R.string.sec_set_up)
    }
}
