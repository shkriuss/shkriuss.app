package app.shkriuss.core.security

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.captureWholeScreen
import app.shkriuss.core.testing.captureWholeWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * The capture of a whole screen of `core/testing`, on which the
 * screenshots of every app rely, on sample screens. It is here because
 * `core/testing` itself has no Compose.
 *
 * The capture asks the test for each image. This test makes none: for each
 * it keeps the path, and how far the list and the form were scrolled then.
 * Both are 448 dp high, so with the overlap of 48 dp a step is 400 dp. The
 * committed images are empty files in a folder of the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CaptureWholeScreenTest {
    private val config = ScreenshotConfig.all().first()
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The plain activity is in no manifest, so it is added to Robolectric's package manager first. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(plainActivity).around(compose)

    @get:Rule
    val committed = TemporaryFolder()

    private val list = ScrollState(0)
    private val form = ScrollState(0)

    /** The path of each image, and how far the list and the form were scrolled then, in dp. */
    private val paths = mutableListOf<String>()
    private val scrolled = mutableListOf<Pair<Dp, Dp>>()

    private fun take(path: String) {
        paths += path
        scrolled += with(compose.density) { list.value.toDp() to form.value.toDp() }
    }

    private fun captureScreen(scroller: SemanticsMatcher? = null) = compose.captureWholeScreen("Sample", config, scroller, capture = ::take)

    private fun captureWindows(scroller: SemanticsMatcher = hasTestTag("form")) =
        compose.captureWholeWindows("Sample", config, scroller, capture = ::take)

    /** Commits the first image of the sample screen, and its [parts] after that. */
    private fun commit(vararg parts: Int) {
        committed.newFile("$SAMPLE.png")
        parts.forEach { committed.newFile("${SAMPLE}_part$it.png") }
    }

    /** A part 448 dp high that scrolls down, with [content] of that height. */
    @Composable
    private fun Part(name: String, state: ScrollState, content: Dp) {
        Column(Modifier.width(120.dp).height(448.dp).testTag(name).verticalScroll(state)) { Box(Modifier.height(content)) }
    }

    /** A list of three windows and a form of two, side by side as on a tablet. */
    @Composable
    private fun ListAndForm() = Row {
        Part("list", list, content = 1240.dp)
        Part("form", form, content = 840.dp)
    }

    private fun assertFails(words: String, capture: () -> Unit) {
        val failure = assertThrows(IllegalStateException::class.java) { capture() }
        assertTrue(failure.message, failure.message.orEmpty().contains(words))
    }

    // The whole screen.

    @Test
    fun aLongScreenIsCapturedToItsEndAndEachImageRepeatsTheLast48Dp() {
        compose.setContent { Part("list", list, content = 1240.dp) }
        captureScreen()
        assertEquals(
            listOf(
                "src/test/screenshots/Sample_phone_light_font1.0.png",
                "src/test/screenshots/Sample_phone_light_font1.0_part2.png",
                "src/test/screenshots/Sample_phone_light_font1.0_part3.png",
            ),
            paths,
        )
        assertEquals(listOf(0.dp to 0.dp, 400.dp to 0.dp, 792.dp to 0.dp), scrolled)
    }

    @Test
    fun partsSideBySideGoToTheirEndsInTurn() {
        compose.setContent { ListAndForm() }
        captureScreen()
        assertEquals(listOf(0.dp to 0.dp, 400.dp to 0.dp, 792.dp to 0.dp, 792.dp to 392.dp), scrolled)
    }

    @Test
    fun aPartInsideAnotherStaysAsItIs() {
        compose.setContent {
            Column(Modifier.height(448.dp).verticalScroll(list)) {
                Part("form", form, content = 840.dp)
                Box(Modifier.height(400.dp))
            }
        }
        captureScreen()
        assertEquals(listOf(0.dp to 0.dp, 400.dp to 0.dp), scrolled)
    }

    @Test
    fun aScreenThatScrollsOnlySidewaysIsCapturedOnce() {
        compose.setContent { Row(Modifier.width(120.dp).horizontalScroll(list)) { Box(Modifier.width(840.dp)) } }
        captureScreen()
        assertEquals(listOf(0.dp to 0.dp), scrolled)
    }

    @Test
    fun aNamedPartGoesDownAlone() {
        compose.setContent { ListAndForm() }
        captureScreen(hasTestTag("form"))
        assertEquals(listOf(0.dp to 0.dp, 0.dp to 392.dp), scrolled)
    }

    @Test
    fun aNamedPartThatDoesNotScrollDownFails() {
        compose.setContent {
            Box(Modifier.testTag("plain"))
            Row(Modifier.width(120.dp).testTag("sideways").horizontalScroll(form)) { Box(Modifier.width(840.dp)) }
        }
        assertFails("VerticalScrollAxisRange") { captureScreen(hasTestTag("plain")) }
        assertFails("VerticalScrollAxisRange") { captureScreen(hasTestTag("sideways")) }
    }

    /** So a page of the Catalog, which names the one part that scrolls, fails when it no longer scrolls. */
    @Test
    fun aNamedPartThatIsNotThereOrThereTwiceFails() {
        compose.setContent { ListAndForm() }
        assertThrows(AssertionError::class.java) { captureScreen(hasTestTag("menu")) }
        assertThrows(AssertionError::class.java) { captureScreen(hasScrollAction()) }
    }

    @Test
    fun aScreenOfTwelveWindowsPasses() {
        compose.setContent { Part("list", list, content = 4840.dp) }
        captureScreen()
        assertEquals("src/test/screenshots/Sample_phone_light_font1.0_part12.png", paths.last())
        assertEquals(list.maxValue, list.value)
    }

    @Test
    fun aScreenOfMoreThanTwelveWindowsFails() {
        compose.setContent { Part("list", list, content = 4880.dp) }
        assertFails("Sample in phone_light_font1.0 is more than 12 windows long") { captureScreen() }
    }

    // Every window.

    @Test
    fun aFormInAPaneAndTheListBesideItGoToTheirEndsInTurn() {
        compose.setContent { ListAndForm() }
        captureWindows()
        assertEquals(listOf(0.dp to 0.dp, 400.dp to 0.dp, 792.dp to 0.dp, 792.dp to 392.dp), scrolled)
        assertEquals("src/test/screenshots/Sample_phone_light_font1.0_part4.png", paths.last())
    }

    @Test
    fun aFormInAWindowOfItsOwnGoesDownAloneAndTheListBehindStaysAsItIs() {
        compose.setContent {
            Part("list", list, content = 1240.dp)
            Dialog(onDismissRequest = {}) { Part("form", form, content = 840.dp) }
        }
        captureWindows()
        assertEquals(listOf(0.dp to 0.dp, 0.dp to 392.dp), scrolled)
    }

    @Test
    fun aFormThatDoesNotScrollDownFails() {
        compose.setContent {
            ListAndForm()
            Box(Modifier.testTag("plain"))
        }
        assertFails("not a part that scrolls down on its own") { captureWindows(hasTestTag("plain")) }
    }

    @Test
    fun aFormInsideAnotherPartFails() {
        compose.setContent { Column(Modifier.height(448.dp).verticalScroll(list)) { Part("form", form, content = 840.dp) } }
        assertFails("not a part that scrolls down on its own") { captureWindows() }
    }

    @Test
    fun aFormThatIsNotThereOrThereTwiceFails() {
        compose.setContent { ListAndForm() }
        assertThrows(AssertionError::class.java) { captureWindows(hasTestTag("menu")) }
        assertThrows(AssertionError::class.java) { captureWindows(hasScrollAction()) }
    }

    // The committed images.

    @Test
    fun aScreenThatNoLongerScrollsFailsWhileItsOtherImagesAreThere() {
        commit(2, 3)
        compose.setContent { Box(Modifier.height(1240.dp)) }
        val left = "${committed.root}/${SAMPLE}_part2.png, ${committed.root}/${SAMPLE}_part3.png"
        assertFails("Sample in phone_light_font1.0 ends at image 1, so nothing compares $left.") {
            compose.captureWholeScreen("Sample", config, folder = committed.root, capture = ::take)
        }
    }

    /** Also when the image right after the end is gone, and only a later one is left. */
    @Test
    fun aScreenThatEndsBeforeItsLastImageFails() {
        commit(2, 3, 12)
        compose.setContent { Part("list", list, content = 1240.dp) }
        assertFails("ends at image 3, so nothing compares ${committed.root}/${SAMPLE}_part12.png.") {
            compose.captureWholeScreen("Sample", config, folder = committed.root, capture = ::take)
        }
    }

    @Test
    fun aFormThatEndsBeforeItsLastImageFails() {
        commit(2, 3)
        compose.setContent { Part("form", form, content = 840.dp) }
        assertFails("ends at image 2, so nothing compares ${committed.root}/${SAMPLE}_part3.png.") {
            compose.captureWholeWindows("Sample", config, hasTestTag("form"), committed.root, ::take)
        }
    }

    /** Another screen, or the same one in another configuration, may have more images. */
    @Test
    fun aScreenWithAllItsImagesPassesBesideOnesThatHaveMore() {
        commit(2)
        committed.newFile("Sample_phone_dark_font2.0_part3.png")
        committed.newFile("SampleOpen_phone_light_font1.0_part3.png")
        compose.setContent { Part("form", form, content = 840.dp) }
        compose.captureWholeScreen("Sample", config, folder = committed.root, capture = ::take)
        assertEquals(listOf("${committed.root}/$SAMPLE.png", "${committed.root}/${SAMPLE}_part2.png"), paths)
    }

    private companion object {
        /** The name of the first image, without its ending. */
        const val SAMPLE = "Sample_phone_light_font1.0"
    }
}
