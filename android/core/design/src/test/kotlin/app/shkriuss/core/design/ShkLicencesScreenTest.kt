package app.shkriuss.core.design

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks [ShkLicencesScreen]:
 *
 * - The list names the app, and has one item for each part, in the order
 *   given: its name with the name of its licence.
 * - A tap opens the notice of that part with the full text of its licence,
 *   each under a heading: below 840dp in place of the list, and from 840dp
 *   beside it, where the part is marked in the list and each part opens at
 *   its top.
 * - Back closes a notice that covers the list first, then the screen.
 * - An open part stays open when Android makes the screen again. One that
 *   an update took out of the list does not.
 *
 * The screen is the tablet of the screenshot tests, wide enough for two
 * panes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp")
class ShkLicencesScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale = 1f)).around(compose)

    private val samples by lazy { SampleLicences() }
    private val screen = StateRestorationTester(compose)
    private var parts by mutableStateOf(emptyList<ShkLicensedPart>())
    private var closed = 0

    /** The screen of the app "Water" with two parts, not sorted, and with a licence too long for the window. */
    private fun show(windowWidth: ShkWindowWidth) {
        parts = listOf(
            samples.part("zoom", name = "Zoom", licence = "Long License", notice = "Zoom's notice.\n\n", text = LONG_TEXT),
            samples.part("arch", name = "Arch", licence = "Short License", notice = "Arch's notice.", text = LONG_TEXT.replace("Line", "Row")),
        )
        screen.setContent {
            CompositionLocalProvider(LocalResources provides samples.resources) {
                ShkTheme { ShkLicencesScreen("Water", parts, onBack = { closed++ }, windowWidth = windowWidth) }
            }
        }
    }

    private fun row(name: String) = compose.onNode(hasText(name) and hasClickAction())

    private fun assertListShows() = compose.onNodeWithText(INTRO).assertIsDisplayed()

    private fun assertHeading(text: String) = compose.onNode(hasText(text) and isHeading()).assertExists()

    /** Only the rows of [names] are marked as open. */
    private fun assertMarked(vararg names: String) {
        val marked = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).fetchSemanticsNodes()
        assertEquals(names.toList(), marked.map { it.config[SemanticsProperties.Text].first().text })
    }

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun theListNamesTheAppAndEachPartWithItsLicenceInTheOrderGiven() {
        show(ShkWindowWidth.Compact)

        assertHeading("Licences")
        assertListShows()
        val rows = compose.onAllNodes(hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
        assertEquals(
            listOf(listOf("Zoom", "Long License"), listOf("Arch", "Short License")),
            rows.map { node -> node.config[SemanticsProperties.Text].map { it.text } },
        )
    }

    @Test
    fun inOnePaneATapOpensTheNoticeAndTheLicenceInPlaceOfTheList() {
        show(ShkWindowWidth.Compact)
        row("Zoom").performClick()

        compose.onAllNodes(hasText(INTRO)).assertCountEquals(0)
        assertHeading("Zoom")
        assertHeading("Notice")
        assertHeading("Long License")
        // As the files have them, but for the empty lines at the end of a notice.
        compose.onNodeWithText("Zoom's notice.").assertIsDisplayed()
        compose.onNodeWithText(LONG_TEXT.trimEnd()).performScrollTo().assertExists()
    }

    @Test
    fun backClosesANoticeThatCoversTheListFirstAndThenTheScreen() {
        show(ShkWindowWidth.Medium)

        // The back gesture, and Back in the top bar.
        listOf({ back() }, { compose.onNode(hasContentDescription("Back")).performClick() }).forEachIndexed { times, goBack ->
            row("Arch").performClick()
            goBack()
            assertListShows()
            assertEquals("Back closed the screen with the notice", times, closed)
            goBack()
            compose.runOnIdle { assertEquals(times + 1, closed) }
        }
    }

    @Test
    fun inTwoPanesTheNoticeOpensBesideTheListAtItsTopAndBackLeavesTheScreen() {
        show(ShkWindowWidth.Expanded)
        compose.onNodeWithText("Choose a part.").assertIsDisplayed()
        assertMarked()

        row("Zoom").performClick()
        compose.onAllNodes(hasText("Choose a part.")).assertCountEquals(0)
        assertListShows()
        assertMarked("Zoom")
        compose.onNodeWithText("Zoom's notice.").assertIsDisplayed()
        // Down into the licence, and then the other part.
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("Zoom's notice."))).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000f) }
        compose.onNodeWithText("Zoom's notice.").assertIsNotDisplayed()
        row("Arch").performClick()
        assertMarked("Arch")
        compose.onNodeWithText("Arch's notice.").assertIsDisplayed()
        assertHeading("Short License")

        back()
        compose.runOnIdle { assertEquals("Back leaves the screen, and closes no notice", 1, closed) }
        compose.onNodeWithText("Arch's notice.").assertIsDisplayed()
    }

    @Test
    fun anOpenPartStaysOpenWhenAndroidMakesTheScreenAgainUnlessItIsGone() {
        show(ShkWindowWidth.Compact)
        row("Arch").performClick()

        screen.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Arch's notice.").assertIsDisplayed()

        // After an update of the app that no longer has the part.
        compose.runOnIdle { parts = parts.filter { it.id != "arch" } }
        screen.emulateSavedInstanceStateRestore()
        assertListShows()
        back()
        compose.runOnIdle { assertEquals("Nothing is open that Back would close first", 1, closed) }
    }

    private companion object {
        const val INTRO = "Water contains these parts made by others. Tap one to read its notice and its licence."

        /** Longer than the window is tall. */
        val LONG_TEXT = (1..80).joinToString("\n") { "Line $it." }
    }
}
