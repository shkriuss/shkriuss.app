package app.shkriuss.shelf

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.captureWholeScreen
import app.shkriuss.core.testing.captureWholeWindows
import app.shkriuss.core.testing.waitUntilDrawn
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage

/**
 * The shared capture of a whole screen. Each image goes to Roborazzi,
 * which only the apps have. A list decodes the photo of a row once it is
 * scrolled into view, so each image waits for that.
 */
fun ComposeTestRule.captureWholeScreen(name: String, config: ScreenshotConfig, scroller: SemanticsMatcher? = null) =
    captureWholeScreen(name, config, scroller) { path ->
        waitForTheWork()
        waitUntilDrawn()
        onRoot().captureRoboImage(path)
    }

/**
 * The shared capture of every window, such as a form in its sheet. Each
 * image goes to Roborazzi too. It waits for the work first, such as what
 * turns **Take a photo** on again: [workEnds] is false for a test that
 * holds the work on purpose.
 */
@OptIn(ExperimentalRoborazziApi::class)
fun ComposeTestRule.captureWholeWindows(name: String, config: ScreenshotConfig, scroller: SemanticsMatcher, workEnds: Boolean = true) {
    if (workEnds) waitForTheWork()
    captureWholeWindows(name, config, scroller) { path -> captureScreenRoboImage(path) }
}
