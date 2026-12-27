package app.shkriuss.core.testing

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider

/*
 * How the tests of an app's screens wait and tap. A screen draws what it
 * reads from the database only once Room's thread has answered, and
 * Compose does not wait for that thread by itself. So a test waits for
 * what it looks for, and every tap waits first.
 */

/** The words of string [id] of the app, with [args]. */
fun words(@StringRes id: Int, vararg args: Any): String =
    ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

/** Waits up to five seconds, for the work off the main thread, until something matches [matcher]. */
fun ComposeTestRule.waitFor(matcher: SemanticsMatcher, useUnmergedTree: Boolean = false) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher, useUnmergedTree).fetchSemanticsNodes().isNotEmpty() }
}

/** Waits up to five seconds until nothing matches [matcher] any more, as a sheet that slides down. */
fun ComposeTestRule.waitForGone(matcher: SemanticsMatcher) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }
}

/** Waits until something shows [text]. */
fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) = waitFor(hasText(text, substring = substring))

/** A field whose error, which TalkBack announces, is [text]. The text under the field is not read as well. */
fun hasError(text: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Error, text)

/** What can be typed in: a text field or a text editor. */
val IS_EDITABLE: SemanticsMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)

/** An item that TalkBack reads as exactly [words]. */
fun readsAs(words: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(words))

/** An item that can be tapped and that TalkBack reads as words that start with [start]. */
fun rowMatcher(start: String): SemanticsMatcher =
    SemanticsMatcher("TalkBack reads \"$start…\"") { node ->
        node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith(start) }
    } and hasClickAction()

/** The one item that [rowMatcher] finds. It waits for it first. */
fun ComposeTestRule.row(start: String): SemanticsNodeInteraction {
    waitFor(rowMatcher(start))
    return onNode(rowMatcher(start))
}

/**
 * Taps the one thing that can be tapped and matches [matcher], once it
 * shows and is enabled, as TalkBack does ([tapAsTalkBack]). A button can
 * show before it is enabled, as while its screen still loads. No user can
 * tap it then, but Compose would run its action for a test, and the screen
 * may drop it. What can be typed in does not count. The tap fails if
 * nothing matches after five seconds, or if more than one thing does.
 */
fun ComposeTestRule.tap(matcher: SemanticsMatcher) {
    val target = matcher and hasClickAction() and isEnabled() and !IS_EDITABLE
    waitFor(target)
    onNode(target).tapAsTalkBack()
    waitForIdle()
}

/** Taps the one thing that shows [text], or is labelled [text] for TalkBack, as an icon button is. */
fun ComposeTestRule.tap(text: String, substring: Boolean = false) =
    tap(hasText(text, substring = substring) or hasContentDescription(text, substring = substring))

/** Taps the one thing that shows the words of string [id], or is labelled with them. */
fun ComposeTestRule.tap(@StringRes id: Int) = tap(words(id))

/**
 * A tap as TalkBack makes it: also below the edge of the window, and
 * without a ripple. The ripple of a touch would differ from one run to the
 * next in a screenshot, and Robolectric paints each of its steps, 13 whole
 * windows for one tap. A test that checks the touch itself touches the
 * screen.
 */
fun SemanticsNodeInteraction.tapAsTalkBack(): SemanticsNodeInteraction = performSemanticsAction(SemanticsActions.OnClick)

private const val WAIT_MILLIS = 5_000L
