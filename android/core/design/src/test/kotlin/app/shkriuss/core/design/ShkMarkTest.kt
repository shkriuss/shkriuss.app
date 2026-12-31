package app.shkriuss.core.design

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the mark at the start of a [ShkListItem] and in a
 * [ShkRadioButton] (docs/apps/calendar/spec.md, "Changes to shared
 * modules"), at font scale 1.0 and 2.0: its colour, its size and its
 * place, that TalkBack hears nothing of it, and that a row without one is
 * as before.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShkMarkTest(private val fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale)).around(compose)

    @Test
    fun everyMarkIsDrawnInItsColourAtTheStartOfItsRow() {
        compose.setContent {
            ShkTheme(darkTheme = false) {
                Column { ShkMark.entries.forEach { ShkListItem(headline = it.name, onClick = {}, mark = it) } }
            }
        }
        ShkMark.entries.forEach { mark ->
            val row = compose.onNode(hasText(mark.name)).fetchSemanticsNode()
            val dot = compose.drawnIn(row.boundsInRoot).boxOf(LightShkColors.mark(mark))
            assertNotNull("The mark of ${mark.name} is not drawn", dot)
            // The touch target reaches 8dp past the content, where the mark starts.
            assertEquals("${mark.name}: at the start of the content", dp(8f), dot!!.left, 2f)
            assertEquals("${mark.name}: as large as the font asks", dp(markSize()), dot.width, 2.5f)
            assertEquals("${mark.name}: round", dot.width, dot.height, 1.5f)
            assertEquals("${mark.name}: in the middle of the row", row.boundsInRoot.height / 2, dot.center.y, 1.5f)
        }
    }

    @Test
    fun aRadioButtonHasItsMarkBetweenTheButtonAndTheText() {
        compose.setContent {
            ShkTheme(darkTheme = false) { ShkRadioButton(text = NAME, selected = false, onClick = {}, mark = ShkMark.Pink) }
        }
        val row = compose.onNode(hasText(NAME)).fetchSemanticsNode()
        val dot = compose.drawnIn(row.boundsInRoot).boxOf(LightShkColors.markPink)
        assertNotNull("The mark is not drawn", dot)
        val button = dp(8f) + dp(controlSize())
        val text = compose.onNode(hasText(NAME), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left - row.boundsInRoot.left
        assertTrue("The mark ${dot!!.left} is after the button, which ends at $button", dot.left > button)
        assertTrue("The mark ${dot.right} is before the text, which starts at $text", dot.right < text)
    }

    @Test
    fun aMarkAfterATickBoxLeavesTheBoxItsTouchTarget() {
        compose.setContent {
            ShkTheme(darkTheme = false) {
                ShkListItem(headline = NAME, onClick = {}, checked = true, onCheckedChange = {}, mark = ShkMark.Red)
            }
        }
        val row = compose.onNode(hasText(NAME)).fetchSemanticsNode()
        val dot = compose.drawnIn(row.boundsInRoot).boxOf(LightShkColors.markRed)
        assertTrue("The mark $dot is after the 48dp of the box", dot!!.left >= dp(48f) - 1.5f)
    }

    @Test
    fun talkBackReadsTheRowsWordsAndNothingOfTheMark() {
        compose.setContent {
            ShkTheme(darkTheme = false) {
                Column {
                    ShkListItem(headline = NAME, supportingText = LINE, onClick = {}, mark = ShkMark.Blue)
                    ShkRadioButton(text = OTHER, selected = true, onClick = {}, mark = ShkMark.Blue)
                }
            }
        }
        val row = compose.onNode(hasText(NAME)).fetchSemanticsNode()
        assertEquals(listOf(NAME, LINE), row.config[SemanticsProperties.Text].map { it.text })
        assertNull(row.config.getOrNull(SemanticsProperties.ContentDescription))
        val choice = compose.onNode(hasText(OTHER)).fetchSemanticsNode()
        assertEquals(listOf(OTHER), choice.config[SemanticsProperties.Text].map { it.text })
        assertNull(choice.config.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun aRowThatIsTurnedOffDimsItsMark() {
        compose.setContent {
            ShkTheme(darkTheme = false) {
                Column {
                    ShkListItem(headline = NAME, onClick = {}, enabled = false, mark = ShkMark.Blue)
                    ShkRadioButton(text = OTHER, selected = false, onClick = {}, enabled = false, mark = ShkMark.Blue)
                }
            }
        }
        val dimmed = LightShkColors.markBlue.copy(alpha = DisabledContentAlpha).compositeOver(LightShkColors.background)
        listOf(NAME, OTHER).forEach { name ->
            val drawn = compose.drawnIn(compose.onNode(hasText(name)).fetchSemanticsNode().boundsInRoot)
            assertNull("The mark of $name is at full strength", drawn.boxOf(LightShkColors.markBlue))
            assertNotNull("$name shows no mark", drawn.boxOf(dimmed))
        }
    }

    @Test
    fun withoutAMarkTheTextStartsWhereItDid() {
        compose.setContent {
            ShkTheme(darkTheme = false) {
                Column {
                    ShkListItem(headline = NAME)
                    ShkText(OTHER)
                }
            }
        }
        val row = compose.onNode(hasText(NAME), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val text = compose.onNode(hasText(OTHER)).fetchSemanticsNode().boundsInRoot
        assertEquals("The text of the row lines up with other text", text.left, row.left, 0.5f)
    }

    private fun dp(value: Float): Float = value * compose.density.density

    /** 12dp, and as large as 12sp text at a larger font size. */
    private fun markSize(): Float = if (fontScale == 1f) 12f else 24f

    /** 20dp, and as large as 20sp text at a larger font size. */
    private fun controlSize(): Float = if (fontScale == 1f) 20f else 34f

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "font {0}")
        fun parameters(): List<Array<Any>> = listOf(1.0f, 2.0f).map { arrayOf(it) }

        private const val NAME = "Standup"
        private const val OTHER = "Dentist"
        private const val LINE = "14:00 – 15:00 · Work"
    }
}
