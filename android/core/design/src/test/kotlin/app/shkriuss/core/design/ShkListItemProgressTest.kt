package app.shkriuss.core.design

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Checks the progress bar under the text of a [ShkListItem]
 * (docs/apps/budget/spec.md, "Changes to shared modules"), at font scale
 * 1.0 and 2.0:
 *
 * - TalkBack reads the row as one item, its text only: the bar is no
 *   item, and no part of the row is a progress bar to TalkBack,
 * - the bar takes 8dp under the text, and 8dp above it, and nothing else
 *   moves,
 * - it is drawn as wide as the text, filled in proportion from the start,
 *   and full past the end.
 *
 * Graphics run natively, so text is measured with the real font and the
 * pixels are real.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShkListItemProgressTest(private val fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale)).around(compose)

    @Test
    fun theRowIsOneItemAndTheBarIsNone() {
        show(progress = 0.25f)

        val row = compose.onNode(hasText(NAME)).fetchSemanticsNode()
        assertEquals(listOf(NAME, LINE), row.config[SemanticsProperties.Text].map { it.text })
        assertEquals("The row has no label of its own", null, row.config.getOrNull(SemanticsProperties.ContentDescription))
        val bars = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
        assertTrue("No part of the row is a progress bar", compose.onAllNodes(bars, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        val labels = SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)
        assertTrue("No part of the row has a label", compose.onAllNodes(labels, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theBarTakesSixteenDpUnderTheTextAndNothingElseMoves() {
        compose.setContent {
            ShkTheme(darkTheme = false) {
                Column {
                    ShkListItem(headline = NAME, supportingText = LINE, onClick = {}, progress = 0.25f)
                    ShkListItem(headline = OTHER, supportingText = LINE, onClick = {})
                }
            }
        }

        val withBar = compose.onNode(hasText(NAME)).fetchSemanticsNode()
        val without = compose.onNode(hasText(OTHER)).fetchSemanticsNode()
        val taller = with(compose.density) { (withBar.boundsInRoot.height - without.boundsInRoot.height).toDp() }
        assertEquals("The bar and the space above it", 16f, taller.value, 1f)
        val nameTop = compose.onNode(hasText(NAME), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top - withBar.boundsInRoot.top
        val otherTop = compose.onNode(hasText(OTHER), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top - without.boundsInRoot.top
        assertEquals("The headline stays where it was", otherTop, nameTop, 1f)
    }

    @Test
    fun theBarIsAsWideAsTheTextAndFilledInProportionFromTheStart() {
        show(progress = 0.25f)

        val (accent, outline) = barLine(capture())
        // The row's touch target reaches 8dp past its content, where the text and the bar start.
        val reach = with(compose.density) { 8.dp.toPx() }
        assertEquals("The bar starts where the text does", reach, accent.first.toFloat(), 2f)
        val width = (outline.last - accent.first + 1).toFloat()
        val share = (accent.last - accent.first + 1) / width
        assertEquals("A quarter is filled", 0.25f, share, 0.03f)
        assertEquals("The bar ends where the text can", capture().width - reach, outline.last + 1f, 2f)
    }

    @Test
    fun pastTheEndTheBarIsFull() {
        show(progress = 1.3f)

        val image = capture()
        val line = (0 until image.height).last { y -> (0 until image.width).any { x -> isColour(image[x, y], ACCENT) } }
        val outline = (0 until image.width).count { x -> isColour(image[x, line], OUTLINE) }
        assertEquals("No part of the bar is left empty", 0, outline)
    }

    private fun show(progress: Float) {
        compose.setContent {
            ShkTheme(darkTheme = false) { ShkListItem(headline = NAME, supportingText = LINE, onClick = {}, progress = progress) }
        }
    }

    /**
     * The row as its Compose view draws it in software, with its touch
     * target, which reaches past the edge of the view. Not captureToImage:
     * after other test classes in the same run, that sometimes gave the row
     * without what it draws on a canvas.
     */
    private fun capture(): PixelMap {
        compose.waitForIdle()
        val bounds = compose.onNode(hasText(NAME)).fetchSemanticsNode().boundsInRoot
        lateinit var row: Bitmap
        compose.runOnUiThread {
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            row = Bitmap.createBitmap(bounds.width.roundToInt(), bounds.height.roundToInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(row)
            canvas.translate(-bounds.left, -bounds.top)
            content.draw(canvas)
        }
        return row.asImageBitmap().toPixelMap()
    }

    /**
     * The middle line of the bar in [image], the lowest line with the
     * accent, and on it the pixels in the accent and those in the outline
     * colour.
     */
    private fun barLine(image: PixelMap): Pair<IntRange, IntRange> {
        val line = (0 until image.height).last { y -> (0 until image.width).any { x -> isColour(image[x, y], ACCENT) } } -
            with(compose.density) { 4.dp.roundToPx() } + 1
        val accent = (0 until image.width).filter { x -> isColour(image[x, line], ACCENT) }
        val outline = (0 until image.width).filter { x -> isColour(image[x, line], OUTLINE) }
        assertTrue("The bar has a part filled and a part empty", accent.isNotEmpty() && outline.isNotEmpty())
        return accent.first()..accent.last() to outline.first()..outline.last()
    }

    private fun isColour(actual: Color, expected: Color): Boolean = listOf(
        expected.red to actual.red,
        expected.green to actual.green,
        expected.blue to actual.blue,
    ).all { (e, a) -> abs(e - a) <= TOLERANCE }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "font {0}")
        fun parameters(): List<Array<Any>> = listOf(1.0f, 2.0f).map { arrayOf(it) }

        private const val NAME = "Food"
        private const val OTHER = "Rent"
        private const val LINE = "125.00 of 500.00 GEL · 375.00 left"

        /** How far a colour may be from the expected one, per channel. */
        private const val TOLERANCE = 2f / 255f

        private val ACCENT = LightShkColors.accent
        private val OUTLINE = LightShkColors.outline
    }
}
