package app.shkriuss.core.photos

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** How a picture zooms and moves under the fingers and with TalkBack (docs/apps/meals/spec.md, "The photo view", point 2). */
@RunWith(RobolectricTestRunner::class)
class ZoomableImageTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The test activity is not in the manifest of the module. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(compose)

    private class Picture(override val intrinsicSize: Size) : Painter() {
        override fun DrawScope.onDraw() = Unit
    }

    private val zoom = ZoomState()
    private var picture: Picture? by mutableStateOf(Picture(Size(200f, 100f)))
    private var side by mutableStateOf(200.dp)

    /** One pixel is one dp here. */
    private fun show() = compose.setContent {
        Box(Modifier.size(side)) { picture?.let { ZoomableImage(it, "trip.jpg", "Zoom in", "Zoom out", zoom = zoom) } }
    }

    private val image get() = compose.onNodeWithContentDescription("trip.jpg")

    private fun talkBack(action: String) {
        compose.runOnUiThread { assertTrue(image.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == action }.action()) }
        compose.waitForIdle()
    }

    @Test
    fun aDoubleTapSwitchesBetweenOnceAndTwoAndAHalfTimes() {
        show()
        image.performTouchInput { doubleClick(Offset(50f, 100f)) }
        compose.waitForIdle()
        assertEquals(2.5f, zoom.scale)
        assertEquals("What was tapped stays under the finger", Offset(75f, 0f), zoom.offset)
        image.performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        assertEquals(1f, zoom.scale)
        assertEquals(Offset.Zero, zoom.offset)
    }

    @Test
    fun aPinchZoomsToFiveTimesAndADragStopsAtTheEdge() {
        show()
        repeat(4) { image.performTouchInput { pinch(Offset(90f, 100f), Offset(5f, 100f), Offset(110f, 100f), Offset(195f, 100f)) } }
        compose.waitForIdle()
        assertEquals(5f, zoom.scale)
        repeat(8) { image.performTouchInput { swipe(Offset(10f, 10f), Offset(190f, 190f)) } }
        compose.waitForIdle()
        // Five times it is 1,000 by 500 in a place of 200 by 200.
        assertEquals(Offset(400f, 150f), zoom.offset)
        repeat(4) { image.performTouchInput { pinch(Offset(5f, 100f), Offset(90f, 100f), Offset(195f, 100f), Offset(110f, 100f)) } }
        compose.waitForIdle()
        assertEquals(1f, zoom.scale)
        assertEquals(Offset.Zero, zoom.offset)
    }

    @Test
    fun talkBackZoomsInSteps() {
        show()
        talkBack("Zoom in")
        assertEquals(1.5f, zoom.scale)
        repeat(9) { talkBack("Zoom in") }
        assertEquals(5f, zoom.scale)
        talkBack("Zoom out")
        assertEquals(5f / 1.5f, zoom.scale)
        repeat(9) { talkBack("Zoom out") }
        assertEquals(1f, zoom.scale)
    }

    /** A swipe over the whole picture is for what is around it, such as the next photo. One over a zoomed picture is not. */
    @Test
    fun aDragOfAPictureThatIsNotZoomedIsLeftToWhatIsAroundIt() {
        var scrolled = 0f
        compose.setContent {
            Box(Modifier.size(side).scrollable(rememberScrollableState { scrolled += it; it }, Orientation.Horizontal)) {
                ZoomableImage(Picture(Size(200f, 100f)), "trip.jpg", "Zoom in", "Zoom out", zoom = zoom)
            }
        }
        fun swipe() = image.performTouchInput { swipe(Offset(150f, 100f), Offset(50f, 100f)) }
        fun scrolledBy(action: () -> Unit): Float {
            scrolled = 0f
            action()
            compose.waitForIdle()
            return scrolled
        }
        assertTrue(scrolledBy { swipe() } < -50f)
        assertEquals(Offset.Zero, zoom.offset)
        assertEquals("Two fingers zoom", 0f, scrolledBy { image.performTouchInput { pinch(Offset(90f, 100f), Offset(50f, 100f), Offset(110f, 100f), Offset(150f, 100f)) } })
        assertTrue(zoom.isZoomed)
        assertEquals(0f, scrolledBy { swipe() })
        assertTrue(zoom.offset.x < 0f)
        // Also if the finger stops for a moment just where a drag begins.
        assertEquals(0f, scrolledBy { image.performTouchInput { down(center); moveBy(Offset(-viewConfiguration.touchSlop, 0f)); repeat(5) { moveBy(Offset(-10f, 0f)) }; up() } })
        // At its edge too.
        assertEquals(0f, scrolledBy { repeat(5) { swipe() } })
        compose.runOnUiThread { zoom.reset() }
        assertEquals(1f to 0f, zoom.scale to zoom.offset.getDistance())
        compose.runOnUiThread { zoom.zoomTo(1.04f) }
        assertTrue("Nobody sees that it is zoomed", scrolledBy { swipe() } < -50f)
        image.performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        assertEquals(2.5f, zoom.scale)
    }

    /** As when the user looks for the next photo in a view that shows only one. */
    @Test
    fun twoQuickSwipesAreNoDoubleTap() {
        show()
        image.performTouchInput {
            repeat(2) {
                swipe(Offset(150f, 100f), Offset(50f, 100f), 100)
                advanceEventTime(120)
            }
        }
        compose.waitForIdle()
        assertEquals(1f, zoom.scale)
    }

    @Test
    fun talkBackOffersWhatTheAppAdds() {
        var turned = 0
        compose.setContent {
            ZoomableImage(Picture(Size(200f, 100f)), "trip.jpg", "Zoom in", "Zoom out", actions = listOf(CustomAccessibilityAction("Next") { turned++ >= 0 }))
        }
        assertEquals(listOf("Next", "Zoom in", "Zoom out"), image.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label })
        talkBack("Next")
        assertEquals(1, turned)
    }

    /** The app drops the picture when it leaves the screen, and decodes it again when it is back. */
    @Test
    fun aPictureThatComesAgainIsZoomedAsItWas() {
        show()
        image.performTouchInput { doubleClick(Offset(50f, 100f)) }
        compose.waitForIdle()
        picture = null
        compose.waitForIdle()
        picture = Picture(Size(200f, 100f))
        compose.waitForIdle()
        assertEquals(2.5f, zoom.scale)
        assertEquals(Offset(75f, 0f), zoom.offset)
    }

    /** A window that is made larger beside another app shows more of it. */
    @Test
    fun aPlaceOfAnotherSizeKeepsThePictureInIt() {
        show()
        image.performTouchInput { doubleClick(Offset(0f, 100f)) }
        compose.waitForIdle()
        assertEquals(Offset(150f, 0f), zoom.offset)
        side = 100.dp
        compose.waitForIdle()
        assertEquals(Offset(75f, 0f), zoom.offset)
        // A taller one takes its place: 50 by 100 in the place of 100, and 2.5 times as large.
        picture = Picture(Size(100f, 200f))
        compose.waitForIdle()
        assertEquals(Offset(12.5f, 0f), zoom.offset)
    }
}
