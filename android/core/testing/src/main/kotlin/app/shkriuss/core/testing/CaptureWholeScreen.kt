package app.shkriuss.core.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp

/**
 * Captures the whole of a scrolling screen, one window at a time, so a
 * long screen is checked to its end, at font scale 2.0 too. Each part that
 * scrolls and sits in no other part that scrolls, such as the navigation
 * rail of a tablet and the panes beside it, is scrolled to its end in
 * turn. A screen with no part that scrolls is captured once. Only a part
 * that scrolls down counts: a one-line field that scrolls sideways, as
 * with a long search, does not.
 *
 * [scroller], when given, picks the one part to go down instead, such as
 * Settings and not the navigation rail beside it. It must be there once
 * and scroll down, or the capture fails.
 *
 * [capture] writes the image at the path it gets, or compares it with the
 * one there. The test gives it, because only the apps have Roborazzi. The
 * first image is `<name>_<config>.png`. If the screen scrolls, it scrolls
 * down by one window less an overlap and captures
 * `<name>_<config>_part2.png`, and so on to the end. The overlap shows the
 * lines cut at the edge of one image whole in the next.
 */
fun ComposeTestRule.captureWholeScreen(
    name: String,
    config: ScreenshotConfig,
    scroller: SemanticsMatcher? = null,
    capture: (path: String) -> Unit,
) {
    capture(path(name, config, part = 1))
    val targets = if (scroller == null) partsThatScrollDown() else listOf(onNode(scroller))
    captureDownToTheEnd(targets, name, config, capture)
}

/**
 * Captures every window, such as a sheet or a dialog over the screen, and
 * goes on down each part that scrolls in the window that holds [scroller],
 * and sits in no other part that scrolls, to its end in turn. For a form in
 * a sheet that is the form alone: a part in a window behind, such as the
 * list under the sheet, stays as it is. For a form in a pane it is the
 * navigation rail, the list and the form beside it.
 *
 * [scroller] must be there once and be one of those parts, or the capture
 * fails. The images are named as those of [captureWholeScreen], and
 * [capture] makes them in the same way.
 */
fun ComposeTestRule.captureWholeWindows(
    name: String,
    config: ScreenshotConfig,
    scroller: SemanticsMatcher,
    capture: (path: String) -> Unit,
) {
    waitForIdle()
    capture(path(name, config, part = 1))
    val chosen = onNode(scroller).fetchSemanticsNode()
    val targets = partsThatScrollDown().filter { windowOf(it.fetchSemanticsNode()) == windowOf(chosen) }
    check(targets.any { it.fetchSemanticsNode().id == chosen.id }) {
        "The scroller of $name is not a part that scrolls down on its own: " +
            "it has no VerticalScrollAxisRange, or it sits in another part that scrolls down"
    }
    captureDownToTheEnd(targets, name, config, capture)
}

/** The parts that scroll down and sit in no other part that scrolls down, in every window. */
private fun ComposeTestRule.partsThatScrollDown(): List<SemanticsNodeInteraction> {
    val scrollsDown = hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    val outermost = onAllNodes(scrollsDown and !hasAnyAncestor(scrollsDown))
    return List(outermost.fetchSemanticsNodes().size) { outermost[it] }
}

/** The root of the window that holds [node]: the same for every part of one window. */
private fun windowOf(node: SemanticsNode): Int = generateSequence(node) { it.parent }.last().id

/**
 * Scrolls each of [targets] down one window at a time to its end, in turn,
 * and captures after each step.
 */
private fun ComposeTestRule.captureDownToTheEnd(
    targets: List<SemanticsNodeInteraction>,
    name: String,
    config: ScreenshotConfig,
    capture: (path: String) -> Unit,
) {
    var part = 1
    for (target in targets) {
        while (true) {
            val node = target.fetchSemanticsNode()
            val range = node.config[SemanticsProperties.VerticalScrollAxisRange]
            if (range.value() >= range.maxValue()) break
            val step = node.size.height - with(density) { OVERLAP.toPx() }
            target.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, step) }
            waitForIdle()
            part++
            check(part <= MAX_PARTS) { "$name is more than $MAX_PARTS windows long in ${config.name}" }
            capture(path(name, config, part))
        }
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
