package app.shkriuss.core.design

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the long press of a [ShkListItem] and the bold ranges of its
 * headline (docs/apps/drive/spec.md, "Files" and "Search"), at font scale
 * 1.0 and 2.0:
 *
 * - a long press calls `onLongClick` and not `onClick`, a tap the other way
 *   round, and a press on the tick box is no long press of the row,
 * - TalkBack reads the row as a button, as before, and offers the long
 *   press by its label,
 * - a row that is turned off ignores both,
 * - without `onLongClick` a row offers no long press,
 * - the ranges are bold, and TalkBack reads the headline as it is.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShkListItemLongPressTest(private val fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale)).around(compose)

    private val row: SemanticsNodeInteraction
        get() = compose.onNode(hasText(HEADLINE) and hasClickAction())

    private val done = mutableListOf<String>()

    private fun show(enabled: Boolean = true, onLongClick: (() -> Unit)? = { done += LONG_PRESS }, onCheckedChange: ((Boolean) -> Unit)? = null) =
        compose.setContent {
            ShkTheme {
                ShkListItem(
                    headline = HEADLINE,
                    onClick = { done += TAP },
                    enabled = enabled,
                    onCheckedChange = onCheckedChange,
                    onLongClick = onLongClick,
                    longClickLabel = LABEL,
                )
            }
        }

    @Test
    fun aLongPressAndATapEachDoTheirOwn() {
        show()

        row.performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(listOf(LONG_PRESS), done) }
        row.performClick()
        compose.runOnIdle { assertEquals(listOf(LONG_PRESS, TAP), done) }
    }

    @Test
    fun aPressOnTheTickBoxIsNoneOfTheRow() {
        show(onCheckedChange = { done += TICK })

        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).performTouchInput { longClick() }
        compose.runOnIdle { assertFalse("the row took $done", LONG_PRESS in done || TAP in done) }
    }

    @Test
    fun talkBackHearsAButtonAndTheWordsOfTheLongPress() {
        show()

        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val action = row.fetchSemanticsNode().config[SemanticsActions.OnLongClick]
        assertEquals(LABEL, action.label)
        compose.runOnUiThread { action.action?.invoke() }
        compose.runOnIdle { assertEquals(listOf(LONG_PRESS), done) }
    }

    @Test
    fun aRowThatIsTurnedOffIgnoresBoth() {
        show(enabled = false)

        row.performTouchInput { longClick() }
        row.performClick()
        compose.runOnIdle { assertEquals(emptyList<String>(), done) }
    }

    @Test
    fun withoutOneThereIsNoLongPress() {
        show(onLongClick = null)

        assertFalse(SemanticsActions.OnLongClick in row.fetchSemanticsNode().config)
        row.performTouchInput { longClick() }
        compose.runOnIdle { assertFalse(LONG_PRESS in done) }
    }

    @Test
    fun theRangesOfTheHeadlineAreBold() {
        compose.setContent { ShkTheme { ShkListItem(headline = HEADLINE, onClick = {}, bold = listOf(0..5)) } }

        assertEquals(HEADLINE, row.fetchSemanticsNode().config[SemanticsProperties.Text].single().text)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.runOnIdle {
            compose.onNode(hasText(HEADLINE), useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        }
        val span = layouts.single().layoutInput.text.spanStyles.single()
        assertEquals(0 to 6, span.start to span.end)
        assertEquals(FontWeight.Bold, span.item.fontWeight)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "font {0}")
        fun parameters(): List<Array<Any>> = listOf(1.0f, 2.0f).map { arrayOf(it) }

        private const val HEADLINE = "ticket.jpg"
        private const val LABEL = "Choose"
        private const val TAP = "tap"
        private const val LONG_PRESS = "long press"
        private const val TICK = "tick"
    }
}
