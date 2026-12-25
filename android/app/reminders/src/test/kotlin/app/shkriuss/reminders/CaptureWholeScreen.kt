package app.shkriuss.reminders

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.captureWholeScreen
import app.shkriuss.core.testing.captureWholeWindows
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage

/** The shared capture of a whole screen. Each image goes to Roborazzi, which only the apps have. */
fun ComposeTestRule.captureWholeScreen(name: String, config: ScreenshotConfig, scroller: SemanticsMatcher? = null) =
    captureWholeScreen(name, config, scroller) { path -> onRoot().captureRoboImage(path) }

/** The shared capture of every window, such as a form in its sheet. Each image goes to Roborazzi too. */
@OptIn(ExperimentalRoborazziApi::class)
fun ComposeTestRule.captureWholeWindows(name: String, config: ScreenshotConfig, scroller: SemanticsMatcher) =
    captureWholeWindows(name, config, scroller) { path -> captureScreenRoboImage(path) }
