package app.shkriuss.catalog

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.captureWholeScreen
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * The shared capture of a whole screen. Each image goes to Roborazzi,
 * which only the apps have.
 *
 * It scrolls the page itself: the outermost part that scrolls. Samples on
 * a page, such as a navigation rail or the panes of a list and detail, can
 * scroll inside it. A page with no such part, or with two, fails the
 * capture, so a page that no longer scrolls cannot pass with its first
 * image alone.
 */
fun ComposeTestRule.captureWholeScreen(name: String, config: ScreenshotConfig) =
    captureWholeScreen(name, config, scroller = hasScrollAction() and !hasAnyAncestor(hasScrollAction())) { path -> onRoot().captureRoboImage(path) }
