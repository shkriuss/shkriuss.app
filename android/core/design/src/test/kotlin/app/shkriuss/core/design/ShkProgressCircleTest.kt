package app.shkriuss.core.design

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [ShkProgressCircle] at font scale 1.0 and 2.0:
 *
 * - TalkBack reads its label and "in progress" as one item, with no item
 *   of Material 3's own inside it,
 * - it is not a live region, so it never announces itself,
 * - it keeps Material 3's size, 40dp, at every font size.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShkProgressCircleTest(private val fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale)).around(compose)

    @Test
    fun talkBackReadsTheLabelAndInProgressAsOneItem() {
        show()

        val node = compose.onNode(IS_PROGRESS).fetchSemanticsNode()
        assertEquals(listOf(LABEL), node.config[SemanticsProperties.ContentDescription])
        assertEquals(ProgressBarRangeInfo.Indeterminate, node.config[SemanticsProperties.ProgressBarRangeInfo])
        assertTrue("Nothing inside it is an item of its own", node.children.isEmpty())
        assertEquals("One circle", 1, compose.onAllNodes(IS_PROGRESS).fetchSemanticsNodes().size)
    }

    @Test
    fun itIsNoLiveRegion() {
        show()

        val config = compose.onNode(IS_PROGRESS).fetchSemanticsNode().config
        assertFalse(config.contains(SemanticsProperties.LiveRegion))
    }

    @Test
    fun itKeepsItsSizeAtEveryFontSize() {
        show()

        compose.onNode(IS_PROGRESS)
            .assertWidthIsEqualTo(40.dp)
            .assertHeightIsEqualTo(40.dp)
    }

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShkTheme(darkTheme = false) { ShkProgressCircle(label = LABEL) }
        }
        compose.mainClock.advanceTimeByFrame()
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "font {0}")
        fun parameters(): List<Array<Any>> = listOf(1.0f, 2.0f).map { arrayOf(it) }

        private val IS_PROGRESS = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

        private const val LABEL = "Adding a photo"
    }
}
