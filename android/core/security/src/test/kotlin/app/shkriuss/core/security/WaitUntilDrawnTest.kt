package app.shkriuss.core.security

import android.content.ComponentName
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.captureWholeScreen
import app.shkriuss.core.testing.captureWholeWindows
import app.shkriuss.core.testing.waitUntilDrawn
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/**
 * The wait of `core/testing` before a screenshot, on which the
 * screenshots of every app rely, alone and in the capture of a whole
 * screen, on a page of two colours. It is here because `core/testing`
 * itself has no Compose.
 *
 * Android skips a frame that comes right after the one before it. The test
 * makes it do so: while the frame is being made, the clock of Android goes
 * on by an hour, so the frame counts as one of an hour ago.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaitUntilDrawnTest {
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

    /** Holds no committed images: the captures only look for them there. */
    @get:Rule
    val folder = TemporaryFolder()

    private val config = ScreenshotConfig.all().first()

    private val window: View
        get() = compose.activity.window.decorView

    /** The colour of the top of the page. */
    private var color by mutableStateOf(Color.Blue)

    /** How many of the next frames Android skips. */
    private var skips = 0

    /** Shows a page that scrolls. The middle of its first image shows the top, the middle of the next ones the green end. */
    @Before
    fun showBlue() {
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().height(500.dp).background(color))
                Box(Modifier.fillMaxWidth().height(600.dp).background(Color.Green))
            }
        }
        compose.runOnUiThread {
            window.viewTreeObserver.addOnPreDrawListener {
                if (skips > 0) {
                    skips--
                    ShadowSystemClock.advanceBy(Duration.ofHours(1))
                }
                true
            }
        }
        compose.waitUntilDrawn()
        assertEquals(Color.Blue, colorOfAScreenshot())
    }

    private fun colorOfAScreenshot(): Color {
        val picture = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { PixelCopy.request(compose.activity.window, picture, {}, Handler(Looper.getMainLooper())) }
        return Color(picture.getPixel(window.width / 2, window.height / 2))
    }

    /** The reason for the wait. If this fails after an update of Robolectric or Compose, it may be needed no more. */
    @Test
    fun aScreenshotAfterASkippedFrameShowsTheOneBefore() {
        skips = 1
        color = Color.Red
        compose.waitForIdle()
        assertEquals(0, skips)
        assertEquals(Color.Blue, colorOfAScreenshot())
    }

    /** Also when Android skips the first frames of the wait itself. */
    @Test
    fun afterTheWaitAScreenshotShowsTheNewestFrame() {
        skips = 3
        color = Color.Red
        compose.waitUntilDrawn()
        assertEquals(0, skips)
        assertEquals(Color.Red, colorOfAScreenshot())
    }

    @Test
    fun eachImageOfAWholeScreenShowsTheNewestFrame() {
        val seen = mutableListOf<Color>()
        skips = 1
        color = Color.Red
        compose.captureWholeScreen("Page", config, folder = folder.root) {
            seen += colorOfAScreenshot()
            // The next frame is the one that shows the page scrolled down.
            skips = 1
        }
        assertEquals(listOf(Color.Red, Color.Green, Color.Green), seen)
    }

    @Test
    fun eachImageOfWholeWindowsShowsTheNewestFrame() {
        val seen = mutableListOf<Color>()
        skips = 1
        color = Color.Red
        compose.captureWholeWindows("Page", config, hasScrollAction(), folder = folder.root) {
            seen += colorOfAScreenshot()
            skips = 1
        }
        assertEquals(listOf(Color.Red, Color.Green, Color.Green), seen)
    }

    @Test
    fun aWindowThatDoesNotDrawFailsAfterTheLimit() {
        compose.runOnUiThread { window.visibility = View.GONE }
        val failure = assertThrows(IllegalStateException::class.java) { compose.waitUntilDrawn(limitMillis = 50) }
        assertTrue(failure.message, failure.message.orEmpty().startsWith("1 of the windows did not draw within 50 ms."))
    }
}
