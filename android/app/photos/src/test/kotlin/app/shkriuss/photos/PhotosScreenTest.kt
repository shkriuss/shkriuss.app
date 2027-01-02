package app.shkriuss.photos

import androidx.activity.ComponentDialog
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.robolectric.shadows.ShadowDialog

/**
 * The start and the end of every test that uses Photos' screens as a user
 * does, with TalkBack's words (docs/apps/photos/spec.md, "TalkBack").
 */
abstract class PhotosScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** Holds a file that is being read or written, until the test lets it go on. */
    protected val held = CountDownLatch(1)

    /** Photos, once [start] showed it. */
    protected lateinit var scenario: ActivityScenario<PhotosActivity>

    @Before
    fun aPhoneWithAStorageApp() {
        StorageApp.start()
        use24HourClock()
    }

    @After
    fun letTheWorkEnd() {
        held.countDown()
        StorageApp.onOpen = {}
        testApp.test.databaseWork.open()
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Photos, and waits until it shows what is stored. */
    protected fun start() {
        scenario = ActivityScenario.launch(PhotosActivity::class.java)
        compose.waitForTheWork()
    }

    /** Back, as the gesture or the button of the phone gives it to Photos. False if Photos has nothing to do then, so that it leaves the screen. */
    protected fun pressBack(): Boolean {
        var isHandled = false
        scenario.onActivity {
            isHandled = it.onBackPressedDispatcher.hasEnabledCallbacks()
            if (isHandled) it.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        return isHandled
    }

    /** Back while a dialog or a sheet is in front: Android gives it to that window. */
    protected fun pressBackInTheWindowInFront() {
        compose.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** The ViewModel [T] of the screen that shows. */
    protected inline fun <reified T : ViewModel> model(): T {
        lateinit var model: T
        scenario.onActivity { model = ViewModelProvider(it)[T::class.java] }
        return model
    }

    /** Waits until something shows [text], whole words, and says that it is in sight. */
    protected fun shows(text: String) {
        compose.waitFor(hasText(text))
        compose.onNode(hasText(text)).assertIsDisplayed()
    }

    /** Waits until nothing matches [matcher]. */
    protected fun isGone(matcher: SemanticsMatcher) = compose.waitForGone(matcher)
}
