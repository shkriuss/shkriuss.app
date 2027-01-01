package app.shkriuss.drive

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.captureWholeScreen
import app.shkriuss.core.testing.waitUntilDrawn
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * The shared capture of a whole screen. Each image goes to Roborazzi,
 * which only the apps have. A list looks up the state of a file once its
 * row is scrolled into view, so each image waits for that. [workEnds] is
 * false for a test that holds the work on purpose.
 */
fun ComposeTestRule.captureWholeScreen(name: String, config: ScreenshotConfig, workEnds: Boolean = true) =
    captureWholeScreen(name, config, scroller = null) { path ->
        if (workEnds) waitForTheWork()
        waitUntilDrawn()
        onRoot().captureRoboImage(path)
    }
