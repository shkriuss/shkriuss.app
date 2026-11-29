package app.shkriuss.sync

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement

/** Waits up to five seconds, for the work off the main thread, until something matches [matcher]. */
fun ComposeTestRule.waitFor(matcher: SemanticsMatcher) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
}

/** A field whose error, which TalkBack announces, is [text]. */
fun hasError(text: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Error, text)

/** Waits until something shows [text]. */
fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) = waitFor(hasText(text, substring = substring))

/** Waits until something shows the words of string [id]. */
fun ComposeTestRule.waitForText(@StringRes id: Int, vararg args: Any) = waitForText(words(id, *args))

/**
 * Taps the one thing that can be tapped and shows [text], as TalkBack
 * does: also below the edge of the window, and without a ripple, which
 * would differ from one run to the next in a screenshot.
 */
fun ComposeTestRule.tap(text: String, substring: Boolean = false) {
    val target = hasText(text, substring = substring) and hasClickAction()
    waitFor(target)
    onNode(target).tapAsTalkBack()
    waitForIdle()
}

/** Taps the one thing that can be tapped with the words of string [id]. */
fun ComposeTestRule.tap(@StringRes id: Int, vararg args: Any) = tap(words(id, *args))

/** Taps the one thing that can be tapped and that TalkBack reads as [description], such as a floating button. */
fun ComposeTestRule.tapDescribed(description: String) {
    val target = hasContentDescription(description) and hasClickAction()
    waitFor(target)
    onNode(target).tapAsTalkBack()
    waitForIdle()
}

/** Types [text] into the one field. */
fun ComposeTestRule.type(text: String) {
    waitFor(hasSetTextAction())
    onNode(hasSetTextAction()).performTextReplacement(text)
    waitForIdle()
}

/** A tap as TalkBack makes it. */
fun SemanticsNodeInteraction.tapAsTalkBack(): SemanticsNodeInteraction = performSemanticsAction(SemanticsActions.OnClick)

private const val WAIT_MILLIS = 5_000L
