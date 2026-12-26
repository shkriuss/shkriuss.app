package app.shkriuss.sync

import androidx.annotation.StringRes
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performTextReplacement
import app.shkriuss.core.testing.tap as tapMatch
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.words

/** Waits until something shows [text]. */
fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) = waitFor(hasText(text, substring = substring))

/** Waits until something shows the words of string [id]. */
fun ComposeTestRule.waitForText(@StringRes id: Int, vararg args: Any) = waitForText(words(id, *args))

/**
 * Taps the one thing that shows [text], as `tap` of core/testing does. In
 * Sync's tests a label for TalkBack does not count: [tapDescribed] taps by it.
 */
fun ComposeTestRule.tap(text: String, substring: Boolean = false) = tapMatch(hasText(text, substring = substring))

/** Taps the one thing that can be tapped with the words of string [id]. */
fun ComposeTestRule.tap(@StringRes id: Int, vararg args: Any) = tap(words(id, *args))

/** Taps the one thing that can be tapped and that TalkBack reads as [description], such as a floating button. */
fun ComposeTestRule.tapDescribed(description: String) = tapMatch(hasContentDescription(description))

/** Types [text] into the one field. */
fun ComposeTestRule.type(text: String) {
    waitFor(hasSetTextAction())
    onNode(hasSetTextAction()).performTextReplacement(text)
    waitForIdle()
}
