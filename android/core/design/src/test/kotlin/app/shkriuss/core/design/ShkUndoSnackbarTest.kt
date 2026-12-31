package app.shkriuss.core.design

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Checks [ShkUndoSnackbar], which decides what an app hears of its
 * snackbar, and so when a deletion is taken back or over:
 *
 * - **Undo** is there exactly when the app offers it, and a tap on it is
 *   told once, with the snackbar that showed.
 * - A snackbar that went away by itself is told once, and later with
 *   **Undo** than without.
 * - Another snackbar, or none, takes its place at once, and nothing is
 *   told of the first.
 * - A snackbar shows once, also when its words change under it, and the
 *   same words show again with a new one.
 *
 * How a snackbar looks and is read is checked by [ShkSnackbarTest]. The
 * clock moves only when a test moves it.
 */
@RunWith(RobolectricTestRunner::class)
class ShkUndoSnackbarTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale = 1f)).around(compose)

    /** What an app holds of a snackbar: equal to another only if both are the same showing. */
    private data class Showing(val words: String, val offersUndo: Boolean, val number: Int)

    /**
     * The snackbar that the app shows now. An equal one that is put here
     * reaches the screen too: a plain state would drop it, and the step
     * with it could not fail.
     */
    private var current by mutableStateOf<Showing?>(null, referentialEqualityPolicy())

    /** Words after those of every snackbar, which change with something else on the screen. */
    private var ending by mutableStateOf("")

    /** What the app heard, in order. */
    private val heard = mutableListOf<Pair<String, Showing>>()

    @Test
    fun aTapOnUndoIsToldOnceWithItsSnackbar() {
        start(DELETED)
        compose.onNode(UNDO).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        advance(LONGER_THAN_ANY)

        assertEquals(listOf("undo" to DELETED), heard)
        assertShown()
    }

    @Test
    fun aSnackbarWithUndoIsToldGoneOnceItsTimeIsOver() {
        start(DELETED)
        // Without an Undo it would have gone by now.
        advance(LONGER_THAN_WITHOUT_UNDO)
        assertShown(DELETED)
        assertEquals(emptyList<Any>(), heard)

        advance(LONGER_THAN_ANY)
        assertEquals(listOf("gone" to DELETED), heard)
        assertShown()
    }

    @Test
    fun aSnackbarWithoutUndoHasNoButtonAndIsToldGoneSooner() {
        start(REFUSED)
        compose.onAllNodes(UNDO).assertCountEquals(0)
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)

        advance(LONGER_THAN_WITHOUT_UNDO)
        assertEquals(listOf("gone" to REFUSED), heard)
        assertShown()
    }

    @Test
    fun aSnackbarIsAnnounced() {
        start(DELETED)
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.onNode(polite and hasAnyDescendant(hasText(DELETED.words)) and hasAnyDescendant(UNDO)).assertExists()
    }

    @Test
    fun anotherSnackbarTakesThePlaceOfTheFirstAndNothingIsToldOfIt() {
        start(DELETED)
        change { current = REFUSED }
        assertShown(REFUSED)
        assertEquals(emptyList<Any>(), heard)

        advance(LONGER_THAN_ANY)
        assertEquals(listOf("gone" to REFUSED), heard)
    }

    @Test
    fun aSnackbarThatTheAppEndsGoesAtOnceAndNothingIsToldOfIt() {
        start(DELETED)
        change { current = null }
        assertShown()

        advance(LONGER_THAN_ANY)
        assertEquals(emptyList<Any>(), heard)
    }

    @Test
    fun theSameWordsShownAgainHaveTheirOwnTimeAndTheirOwnUndo() {
        val again = DELETED.copy(number = DELETED.number + 1)
        start(DELETED)
        advance(LONGER_THAN_WITHOUT_UNDO)
        change { current = again }
        // The time of the first is over, that of the second is not.
        advance(LONGER_THAN_WITHOUT_UNDO)
        assertShown(again)
        assertEquals(emptyList<Any>(), heard)

        compose.onNode(UNDO).performClick()
        advance(LONGER_THAN_ANY)
        assertEquals(listOf("undo" to again), heard)
    }

    @Test
    fun aSnackbarShowsOnceAlsoWhenItsWordsChange() {
        start(DELETED)
        advance(LONGER_THAN_WITHOUT_UNDO)
        change { ending = ", a minute ago" }
        assertShown(DELETED)
        // An equal one, as a state that was built again holds it, is the one that shows already.
        change { current = DELETED.copy() }
        advance(LONGER_THAN_WITHOUT_UNDO)

        assertEquals("its time should not start again", listOf("gone" to DELETED), heard)
        assertShown()
    }

    /** Draws a screen that shows [current], with [first] on it. */
    private fun start(first: Showing) {
        compose.mainClock.autoAdvance = false
        current = first
        compose.setContent {
            ShkTheme {
                val host = rememberShkSnackbarHostState()
                ShkUndoSnackbar(
                    host = host,
                    snackbar = current,
                    message = { it.words + ending },
                    offersUndo = { it.offersUndo },
                    onUndo = { hear("undo", it) },
                    onGone = { hear("gone", it) },
                )
                ShkScreen(snackbarHostState = host) { ShkText("Notes") }
            }
        }
        advance(APPEARS_MILLIS)
        assertShown(first)
    }

    /** The app hears how [showing] went, and shows none, as a ViewModel does. */
    private fun hear(what: String, showing: Showing) {
        heard += what to showing
        if (current == showing) current = null
    }

    private fun change(action: () -> Unit) {
        compose.runOnUiThread(action)
        advance(APPEARS_MILLIS)
    }

    private fun advance(millis: Long) {
        // First the screen learns of a change made since, then the time passes.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    /** Exactly [showing] is on the screen, or no snackbar without one. */
    private fun assertShown(showing: Showing? = null) {
        listOf(DELETED, REFUSED).forEach { each ->
            compose.onAllNodes(hasText(each.words)).assertCountEquals(if (each.words == showing?.words) 1 else 0)
        }
    }

    private companion object {
        private val DELETED = Showing("Note deleted", offersUndo = true, number = 1)
        private val REFUSED = Showing("Could not change your notes. Try again.", offersUndo = false, number = 2)
        private val UNDO = hasText("Undo") and hasClickAction()

        /** Long enough for a snackbar to fade in or out. */
        private const val APPEARS_MILLIS = 1_000L

        /** Longer than the 4 seconds without Undo, and shorter than half of the 10 seconds with it. */
        private const val LONGER_THAN_WITHOUT_UNDO = 4_500L

        /** Longer than the 10 seconds with Undo. */
        private const val LONGER_THAN_ANY = 11_000L
    }
}
