package app.shkriuss.water

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.captureWholeScreen
import com.github.takahirom.roborazzi.captureRoboImage

/** The shared capture of a whole screen. Each image goes to Roborazzi, which only the apps have. */
fun ComposeTestRule.captureWholeScreen(name: String, config: ScreenshotConfig, scroller: SemanticsMatcher? = null) =
    captureWholeScreen(name, config, scroller) { path -> onRoot().captureRoboImage(path) }
