package app.shkriuss.core.security

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.AppLockOnForTests
import app.shkriuss.core.testing.LockedAppForTests
import app.shkriuss.core.testing.NewAppForTests
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The check that every screen of an app is behind the app lock
 * (`AppLockCheck` of core/testing), on sample screens: it passes a screen
 * whose content is all in [AppLockGate], and fails, naming the screen and
 * what it showed, for a screen without the gate, with content beside it,
 * around it, in a dialog of its own or in a plain view, and for an app with
 * no screen to check.
 *
 * A library has no merged manifest of an app, so each test names the
 * activities it would hold: the samples, and the eight screens of this
 * module, which the check leaves out. The samples are added to
 * Robolectric's package manager, so that they can start. Water's test reads
 * a real merged manifest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedSampleApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppLockCheckTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** The activities of a merged manifest with [screens] and the eight of this module. */
    private fun manifestWith(vararg screens: Class<out Activity>): List<String> {
        val app = RuntimeEnvironment.getApplication()
        screens.forEach { shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, it)) }
        return screens.map { it.name } + AppLockCheck.SECURITY_SCREENS
    }

    private fun failureOf(vararg screens: Class<out Activity>): String {
        val manifest = manifestWith(*screens)
        return assertThrows(AssertionError::class.java) { AppLockCheck.checkEveryScreen(compose, manifest) }.message.orEmpty()
    }

    @Test
    fun aScreenWhoseContentIsAllInTheGatePassesAndTheScreensOfTheModuleAreLeftOut() {
        val manifest = manifestWith(GatedScreen::class.java)
        assertEquals(listOf(GatedScreen::class.java.name), AppLockCheck.checkEveryScreen(compose, manifest))
    }

    @Test
    fun aScreenWithoutTheGateFails() {
        val failure = failureOf(GatedScreen::class.java, UngatedScreen::class.java)
        assertTrue(failure, failure.contains("${UngatedScreen::class.java.name} shows the lock screen 0 times, not once"))
        assertTrue(failure, failure.contains("\"A secret record\""))
        assertFalse("a screen that passes is not named", failure.contains("${GatedScreen::class.java.name} "))
    }

    @Test
    fun contentBesideTheGateFails() {
        val failure = failureOf(BesideTheGateScreen::class.java)
        assertTrue(failure, failure.contains("${BesideTheGateScreen::class.java.name} shows \"A secret record\" beside the lock screen"))
    }

    @Test
    fun contentAroundTheGateFails() {
        val failure = failureOf(AroundTheGateScreen::class.java)
        assertTrue(failure, failure.contains("${AroundTheGateScreen::class.java.name} shows \"A secret record\" around the lock screen"))
    }

    @Test
    fun aDialogOutsideTheGateFails() {
        val failure = failureOf(DialogOutsideTheGateScreen::class.java)
        assertTrue(failure, failure.contains("${DialogOutsideTheGateScreen::class.java.name} shows \"A secret record\" beside the lock screen"))
    }

    @Test
    fun aPlainViewBesideTheComposeContentFails() {
        val failure = failureOf(ViewBesideTheGateScreen::class.java)
        assertTrue(failure, failure.contains("${ViewBesideTheGateScreen::class.java.name} has a android.widget.TextView beside its Compose content"))
    }

    @Test
    fun anAppWithNoScreenOutsideThisModuleFails() {
        val failure = failureOf()
        assertTrue(failure, failure.contains("holds no screen outside core/security, so nothing was checked"))
    }

    @Test
    fun theScreensLeftOutAreTheEightOfThisModule() {
        assertEquals(
            listOf(
                SecurityActivity::class.java,
                CreateRecoveryKeyActivity::class.java,
                EnterRecoveryKeyActivity::class.java,
                ShowRecoveryKeyActivity::class.java,
                AppLockActivity::class.java,
                TurnOnAppLockActivity::class.java,
                HandoverActivity::class.java,
                GetKeysActivity::class.java,
            ).map { it.name },
            AppLockCheck.SECURITY_SCREENS,
        )
    }
}

/** The check refuses an app class that does not start locked. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestHostApp::class)
class AppLockCheckWithoutALockedAppTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun anAppClassThatDoesNotStartLockedIsRefused() {
        val failure = assertThrows(AssertionError::class.java) {
            AppLockCheck.checkEveryScreen(compose, listOf(GatedScreen::class.java.name))
        }.message.orEmpty()
        assertTrue(failure, failure.contains("The app must start locked, but its gate is OPEN"))
    }
}

/**
 * The check for sheets and dialogs (`AppLockCheck.checkLockedNow`): with
 * the app lock on and the app open, a screen shows a dialog, the screen
 * turns off and the app locks. A dialog drawn from inside the gate goes
 * with the rest of the screen; one outside it stays, and the check names
 * it. The check also refuses to run while the app is open.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = OpenSampleApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppLockCheckLockedNowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun showThenLock(screen: Class<out Activity>, check: () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, screen))
        ActivityScenario.launch<Activity>(Intent.makeMainActivity(ComponentName(app, screen))).use {
            compose.waitForIdle()
            compose.onNode(hasText(SECRET)).assertExists()
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
            check()
        }
    }

    @Test
    fun aDialogInsideTheGateGoesWhenTheAppLocks() {
        showThenLock(DialogInsideTheGateScreen::class.java) {
            AppLockCheck.checkLockedNow(compose, DialogInsideTheGateScreen::class.java.name)
        }
    }

    @Test
    fun aDialogOutsideTheGateStaysAndFails() {
        showThenLock(DialogOutsideTheGateScreen::class.java) {
            val failure = assertThrows(AssertionError::class.java) {
                AppLockCheck.checkLockedNow(compose, DialogOutsideTheGateScreen::class.java.name)
            }.message.orEmpty()
            assertTrue(failure, failure.contains("${DialogOutsideTheGateScreen::class.java.name} shows \"A secret record\" beside the lock screen"))
        }
    }

    @Test
    fun theCheckRefusesToRunWhileTheAppIsOpen() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, DialogInsideTheGateScreen::class.java))
        ActivityScenario.launch<Activity>(Intent.makeMainActivity(ComponentName(app, DialogInsideTheGateScreen::class.java))).use {
            val failure = assertThrows(AssertionError::class.java) {
                AppLockCheck.checkLockedNow(compose, DialogInsideTheGateScreen::class.java.name)
            }.message.orEmpty()
            assertTrue(failure, failure.contains("The app must be locked now, but its gate is OPEN"))
        }
    }
}

/** The app class of a test with no recovery key gets its keys when the test says so (`giveTheAppARecoveryKey` of core/testing). */
@RunWith(RobolectricTestRunner::class)
@Config(application = NewSampleApp::class)
class NewAppForTestsTest {
    @Test
    fun theAppHasKeysOnlyOnceTheTestGivesThem() {
        val crypto = (RuntimeEnvironment.getApplication() as SecurityHost).crypto
        assertFalse(crypto.status().hasDerivedKeys)
        giveTheAppARecoveryKey()
        assertTrue(crypto.status().hasDerivedKeys)
    }
}

/** The app class of [NewAppForTestsTest]: it has no recovery key yet. */
class NewSampleApp : NewAppForTests(AppName.of("water"))

/** The app class of [AppLockCheckLockedNowTest]: its app lock is on, and the app is open at the start. */
class OpenSampleApp : AppLockOnForTests(AppName.of("water"))

/** A screen that shows a dialog from inside the gate, as every sheet and dialog of an app must be. */
class DialogInsideTheGateScreen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate {
                    ShkText("The rest")
                    ShkDialog(title = SECRET, confirmAction = ShkDialogAction("Close", {}), onDismissRequest = {})
                }
            }
        }
    }
}

/** The app class of [AppLockCheckTest]: its app lock is on and locked from the start. */
class LockedSampleApp : LockedAppForTests(AppName.of("water"))

/** A screen that puts all of its content in the gate, as every screen of an app must. */
class GatedScreen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ShkTheme { AppLockGate { ShkText(SECRET) } } }
    }
}

/** A screen that forgot the gate. */
class UngatedScreen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ShkTheme { ShkText(SECRET) } }
    }
}

/** A screen with part of its content beside the gate. */
class BesideTheGateScreen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                Column {
                    ShkText(SECRET)
                    AppLockGate { ShkText("The rest") }
                }
            }
        }
    }
}

/** A screen with a label on a box around the gate. */
class AroundTheGateScreen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                Box(Modifier.semantics { contentDescription = SECRET }) {
                    AppLockGate { ShkText("The rest") }
                }
            }
        }
    }
}

/** A screen that shows a dialog outside the gate. A dialog is a window of its own. */
class DialogOutsideTheGateScreen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShkTheme {
                AppLockGate { ShkText("The rest") }
                ShkDialog(title = SECRET, confirmAction = ShkDialogAction("Close", {}), onDismissRequest = {})
            }
        }
    }
}

/** A screen with a plain Android view beside its Compose content. */
class ViewBesideTheGateScreen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ShkTheme { AppLockGate { ShkText("The rest") } } }
        addContentView(
            TextView(this).apply { text = SECRET },
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
    }
}

private const val SECRET = "A secret record"
