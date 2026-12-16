package app.shkriuss.budget

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage

/**
 * Captures the whole of a scrolling screen, one window at a time, so a
 * long screen is checked to its end, at font scale 2.0 too. A copy of
 * Water's: each part that scrolls and sits in no other part that
 * scrolls, such as the navigation rail of a tablet and the panes beside
 * it, is scrolled to its end in turn. A screen with no part that scrolls
 * is captured once. Only a part that scrolls
 * down counts: a one-line field that scrolls sideways, as with a long
 * search, does not.
 *
 * [scroller], when given, picks the one part to go down instead, such as
 * the notice of a part of Licences and not the list beside it.
 *
 * The first image is `<name>_<config>.png`. If the screen scrolls, it
 * scrolls down by one window less an overlap and captures
 * `<name>_<config>_part2.png`, and so on to the end.
 */
fun ComposeTestRule.captureWholeScreen(name: String, config: ScreenshotConfig, scroller: SemanticsMatcher? = null) {
    var part = 1
    onRoot().captureRoboImage(path(name, config, part))
    val scrollsDown = hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    val outermost = onAllNodes(scrollsDown and !hasAnyAncestor(scrollsDown))
    val targets = if (scroller == null) List(outermost.fetchSemanticsNodes().size) { outermost[it] } else listOf(onNode(scroller))
    for (target in targets) part = captureDownToTheEnd(target, name, config, part)
}

/**
 * Scrolls [target] down one window at a time to its end and captures the
 * screen after each step. Returns the number of the last part captured.
 */
private fun ComposeTestRule.captureDownToTheEnd(target: SemanticsNodeInteraction, name: String, config: ScreenshotConfig, from: Int): Int {
    var part = from
    while (true) {
        val node = target.fetchSemanticsNode()
        val range = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: return part
        if (range.value() >= range.maxValue()) return part
        val step = node.size.height - with(density) { OVERLAP.toPx() }
        target.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, step) }
        waitForIdle()
        part++
        check(part <= MAX_PARTS) { "$name is more than $MAX_PARTS windows long in ${config.name}" }
        onRoot().captureRoboImage(path(name, config, part))
    }
}

private fun path(name: String, config: ScreenshotConfig, part: Int): String {
    val suffix = if (part == 1) "" else "_part$part"
    return "src/test/screenshots/${name}_${config.name}$suffix.png"
}

/** How much of the last window shows again at the top of the next. */
private val OVERLAP = 48.dp

/** A guard against a screen that never reaches its end. */
private const val MAX_PARTS = 12

/**
 * Captures every window, a sheet or a dialog over the screen, and goes on
 * down the one part that [scroller] matches, such as the form in its
 * sheet, one window at a time, to its end. The images are named as those
 * of [captureWholeScreen].
 */
@OptIn(ExperimentalRoborazziApi::class)
fun ComposeTestRule.captureWholeWindows(name: String, config: ScreenshotConfig, scroller: SemanticsMatcher) {
    var part = 1
    waitForIdle()
    captureScreenRoboImage(path(name, config, part))
    val node = onNode(scroller)
    while (true) {
        val fetched = node.fetchSemanticsNode()
        val range = fetched.config[SemanticsProperties.VerticalScrollAxisRange]
        if (range.value() >= range.maxValue()) return
        val step = fetched.size.height - with(density) { OVERLAP.toPx() }
        node.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, step) }
        waitForIdle()
        part++
        check(part <= MAX_PARTS) { "$name is more than $MAX_PARTS windows long in ${config.name}" }
        captureScreenRoboImage(path(name, config, part))
    }
}
