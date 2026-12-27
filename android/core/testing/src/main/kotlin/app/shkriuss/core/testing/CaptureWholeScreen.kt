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
import java.io.File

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
 *
 * [folder] holds the committed images. If it has more of them than the
 * capture reached, the capture fails. Nothing would compare those any more,
 * so a screen that no longer scrolls would pass with its first image alone.
 */
fun ComposeTestRule.captureWholeScreen(
    name: String,
    config: ScreenshotConfig,
    scroller: SemanticsMatcher? = null,
    folder: File = SCREENSHOTS,
    capture: (path: String) -> Unit,
) {
    waitUntilDrawn()
    val image = { part: Int -> folder.resolve(imageName(name, config, part)) }
    capture(image(1).path)
    val targets = if (scroller == null) partsThatScrollDown() else listOf(onNode(scroller))
    captureDownToTheEnd(targets, "$name in ${config.name}", image, capture)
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
 * fails. The images are named as those of [captureWholeScreen], [capture]
 * makes them in the same way, and [folder] may have none that is left over.
 */
fun ComposeTestRule.captureWholeWindows(
    name: String,
    config: ScreenshotConfig,
    scroller: SemanticsMatcher,
    folder: File = SCREENSHOTS,
    capture: (path: String) -> Unit,
) {
    waitUntilDrawn()
    val image = { part: Int -> folder.resolve(imageName(name, config, part)) }
    capture(image(1).path)
    val chosen = onNode(scroller).fetchSemanticsNode()
    val targets = partsThatScrollDown().filter { windowOf(it.fetchSemanticsNode()) == windowOf(chosen) }
    check(targets.any { it.fetchSemanticsNode().id == chosen.id }) {
        "The scroller of $name is not a part that scrolls down on its own: " +
            "it has no VerticalScrollAxisRange, or it sits in another part that scrolls down"
    }
    captureDownToTheEnd(targets, "$name in ${config.name}", image, capture)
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
 * and captures after each step. [what] names the screen when it fails.
 */
private fun ComposeTestRule.captureDownToTheEnd(
    targets: List<SemanticsNodeInteraction>,
    what: String,
    image: (part: Int) -> File,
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
            waitUntilDrawn()
            part++
            check(part <= MAX_PARTS) { "$what is more than $MAX_PARTS windows long" }
            capture(image(part).path)
        }
    }
    val leftOver = (part + 1..MAX_PARTS).map(image).filter { it.exists() }
    check(leftOver.isEmpty()) {
        "$what ends at image $part, so nothing compares ${leftOver.joinToString()}. " +
            "Does the screen still scroll to its end? " +
            "If it is meant to be shorter, delete every image that is left over, then record again"
    }
}

private fun imageName(name: String, config: ScreenshotConfig, part: Int): String {
    val suffix = if (part == 1) "" else "_part$part"
    return "${name}_${config.name}$suffix.png"
}

/** Where the images of an app are committed, from the folder of its module, in which Gradle runs its tests. */
private val SCREENSHOTS = File("src/test/screenshots")

/** How much of the last window shows again at the top of the next. */
private val OVERLAP = 48.dp

/** A guard against a screen that never reaches its end. */
private const val MAX_PARTS = 12
