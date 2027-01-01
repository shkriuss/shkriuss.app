package app.shkriuss.core.design

import android.graphics.Insets
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * Checks [ShkBottomSheet] at font scale 1.0 and 2.0, for the rules in
 * CLAUDE.md, "UI and accessibility":
 *
 * - Its title is a heading. Its handle is read as "Drag handle", at
 *   least 48dp tall, and TalkBack's "Dismiss" on it closes the sheet.
 * - The title and the rows in it line up at the screen margin, as on a
 *   screen.
 * - A row in it is tapped as anywhere else.
 * - Content taller than the window scrolls, so the last row can be
 *   reached at font scale 2.0.
 * - When a row sets it not visible, it slides down before it goes, as for
 *   a swipe (owner decision). Shown again on the way
 *   down, it comes back up. Closed just after it opened, with a double
 *   tap, or while a finger holds it, it goes all the same.
 * - After a swipe, a tap above it, Back or TalkBack's "Dismiss", it comes
 *   back up if its screen keeps it visible, or shows it again in the
 *   frame in which it has slid away, but not before a screen that answers
 *   a frame late. Each of them calls the newest function that the screen
 *   gave it. A swipe that catches it on its way up closes it.
 * - It stays open when its content changes its height in the very frame
 *   in which it stops, and comes back up when the keyboard goes in the
 *   last frame of a swipe.
 * - With a snackbar state, a snackbar shows at the bottom of the part of
 *   the sheet that shows, inside the margins, over content taller than the
 *   window, and TalkBack announces it.
 * - With room for the snackbar, it shows under the content and covers
 *   none of it, also in a sheet that fills the window, over a navigation
 *   bar, and while a field is typed in. The sheet is as before once it is
 *   gone.
 *
 * The screen is the screenshot phone. Graphics run natively, so text is
 * measured with the real font.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp")
class ShkBottomSheetTest(private val fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale)).around(compose)

    @Test
    fun theTitleIsAHeadingAndTheHandleOffersDismiss() {
        var dismissed = 0
        show {
            ShkBottomSheet(visible = true, title = TITLE, onDismissRequest = { dismissed++ }) {
                ShkListItem(headline = DUPLICATE, onClick = {})
            }
        }

        compose.onNode(hasText(TITLE)).assert(isHeading())
        compose.onAllNodes(hasContentDescription(HANDLE)).assertCountEquals(1)
        compose.onNode(hasContentDescription(HANDLE))
            .assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.runOnIdle { assertEquals("Dismiss on the handle closes the sheet", 1, dismissed) }
    }

    @Test
    fun theTitleAndTheRowsLineUpAtTheScreenMargin() {
        var taps = 0
        show {
            ShkBottomSheet(visible = true, title = TITLE, onDismissRequest = {}) {
                ShkListItem(headline = DUPLICATE, onClick = { taps++ })
            }
        }

        // The handle fills the width of the sheet.
        val sheet = compose.onNode(hasContentDescription(HANDLE)).fetchSemanticsNode().boundsInRoot
        val title = compose.onNode(hasText(TITLE), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val row = compose.onNode(hasText(DUPLICATE), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("The title should start at the margin", sheet.left + px(ShkSpacing.ScreenMargin), title.left, 1f)
        assertEquals("The row's text should start at the margin", sheet.left + px(ShkSpacing.ScreenMargin), row.left, 1f)

        compose.onNode(hasText(DUPLICATE)).performClick()
        compose.runOnIdle { assertEquals("A row in a sheet is tapped as anywhere else", 1, taps) }
    }

    @Test
    fun contentTallerThanTheWindowScrolls() {
        show {
            ShkBottomSheet(visible = true, title = TITLE, onDismissRequest = {}) {
                repeat(ROWS) { index -> ShkListItem(headline = "$ROW ${index + 1}", supportingText = DUPLICATE, onClick = {}) }
            }
        }

        compose.onNode(hasScrollAction()).assertExists()
        compose.onNode(hasText("$ROW $ROWS")).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aRowThatClosesTheSheetSlidesItDown() {
        var visible by mutableStateOf(true)
        var dismissed = 0
        show {
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = { dismissed++ }) {
                ShkListItem(headline = DUPLICATE, onClick = { visible = false })
            }
        }
        val open = handleTop()

        // The clock stands still, so the slide can be seen part of the way.
        compose.mainClock.autoAdvance = false
        compose.onNode(hasText(DUPLICATE)).performSemanticsAction(SemanticsActions.OnClick)
        // Where the handle is, frame by frame, for as long as it is there.
        val tops = mutableListOf<Float>()
        repeat(SLIDE_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(hasContentDescription(HANDLE)).fetchSemanticsNodes().forEach { tops += it.boundsInRoot.top }
        }
        assertTrue("The sheet should be seen part of the way down, not just gone: $tops", tops.any { it > open + 1f })

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onAllNodes(hasContentDescription(HANDLE)).assertCountEquals(0)
        assertEquals("Closing it from its state is not a dismiss request", 0, dismissed)
    }

    @Test
    fun aSheetShownAgainWhileItSlidesDownComesBack() {
        var visible by mutableStateOf(true)
        show {
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = {}) {
                ShkListItem(headline = DUPLICATE, onClick = {})
            }
        }
        val open = handleTop()

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { visible = false }
        compose.mainClock.advanceTimeBy(PART_OF_THE_SLIDE_MILLIS)
        compose.runOnIdle { visible = true }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("The sheet should be open again", open, handleTop(), 1f)
    }

    @Test
    fun aSnackbarShowsAtTheBottomOfTheSheetOverItsContent() {
        val snackbars = ShkSnackbarHostState()
        lateinit var scope: CoroutineScope
        show {
            scope = rememberCoroutineScope()
            ShkBottomSheet(visible = true, title = TITLE, onDismissRequest = {}, snackbarHostState = snackbars) {
                repeat(ROWS) { index -> ShkListItem(headline = "$ROW ${index + 1}", supportingText = DUPLICATE, onClick = {}) }
            }
        }

        compose.runOnIdle { scope.launch { snackbars.show(MESSAGE) } }
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val snackbar = compose.onNode(polite and hasAnyDescendant(hasText(MESSAGE)))
        snackbar.assertIsDisplayed()

        val sheet = compose.onNode(hasContentDescription(HANDLE)).fetchSemanticsNode().boundsInRoot
        val shown = compose.onNode(hasScrollAction()).fetchSemanticsNode().boundsInRoot
        val panel = snackbar.fetchSemanticsNode().boundsInRoot
        val margin = px(ShkSpacing.ScreenMargin)
        assertEquals("The snackbar should start at the margin", sheet.left + margin, panel.left, 1f)
        assertEquals("The snackbar should end at the margin", sheet.right - margin, panel.right, 1f)
        assertEquals("The snackbar should sit at the bottom of what shows, on the margin", shown.bottom - margin, panel.bottom, 1f)
    }

    @Test
    fun aSnackbarWithRoomShowsUnderTheContentAndLeavesTheSheetAsItWas() {
        val sheet = openSheetWithRoom { SaveButton() }
        val open = handleTop()
        val save = bounds(hasText(SAVE))

        sheet.showSnackbar(UNDO)
        val margin = px(ShkSpacing.ScreenMargin)
        val panel = bounds(SNACKBAR)
        assertEquals("The snackbar should sit on the margin at the bottom of the sheet", windowBottom() - margin, panel.bottom, 1f)
        assertEquals("The snackbar should start at the margin", margin, panel.left, 1f)
        assertEquals("The snackbar should end at the margin", windowWidth() - margin, panel.right, 1f)
        assertEquals("The sheet should grow by the snackbar and the margin under it", panel.height + margin, open - handleTop(), 1f)
        assertEquals("The button keeps its place on the sheet", save.top - open, bounds(hasText(SAVE)).top - handleTop(), 1f)
        assertCoveredByNothing(hasText(SAVE))

        compose.onNode(hasText(UNDO)).performClick()
        compose.runOnIdle { assertEquals(listOf(ShkSnackbarResult.ActionPerformed), sheet.results) }
        compose.onNode(hasText(SAVE)).performClick()
        compose.runOnIdle { assertEquals("Save is tapped as anywhere else", 1, saves) }
        assertEquals("The sheet should be as before", open, handleTop(), 1f)
        assertEquals("The button should be back in its place", save, bounds(hasText(SAVE)))
    }

    @Test
    fun aSnackbarWithRoomGoesByItselfAndTakesTheRoomWithIt() {
        val sheet = openSheetWithRoom { SaveButton() }
        val open = handleTop()

        sheet.showSnackbar(action = null)
        assertTrue("There should be room for the snackbar", handleTop() < open - 1f)
        compose.mainClock.advanceTimeBy(LONGER_THAN_A_SNACKBAR_MILLIS)
        compose.runOnIdle { assertEquals(listOf(ShkSnackbarResult.Dismissed), sheet.results) }
        assertEquals("The sheet should be as before", open, handleTop(), 1f)
    }

    @Test
    fun aSnackbarWithRoomCoversNothingOfASheetThatFillsTheWindow() {
        val sheet = openSheetWithRoom {
            repeat(ROWS) { index -> ShkListItem(headline = "$ROW ${index + 1}", supportingText = DUPLICATE, onClick = {}) }
            SaveButton()
        }
        val open = handleTop()
        val shown = bounds(hasScrollAction())

        sheet.showSnackbar(UNDO)
        assertEquals("The sheet filled the window already", open, handleTop(), 1f)
        assertEquals("The content should end where the snackbar starts", bounds(SNACKBAR).top, bounds(hasScrollAction()).bottom, 1f)
        compose.onNode(hasText(SAVE)).performScrollTo().assertIsDisplayed()
        assertCoveredByNothing(hasText(SAVE))

        compose.onNode(hasText(UNDO)).performClick()
        compose.waitForIdle()
        assertEquals("The content should have the whole sheet again", shown, bounds(hasScrollAction()))
    }

    @Test
    fun aFieldThatIsTypedInStaysInSightWhenASnackbarTakesRoom() {
        val sheet = openSheetWithRoom {
            repeat(ROWS) { index -> ShkListItem(headline = "$ROW ${index + 1}", onClick = {}) }
            ShkTextField(value = "", onValueChange = {}, label = FIELD)
        }
        val field = hasSetTextAction()
        // At the end of what shows, where the snackbar comes.
        compose.onNode(field).performScrollTo().performClick()
        assertTrue("The field should be where the snackbar comes", bounds(field).bottom > windowBottom() - px(SNACKBAR_AND_MARGIN))

        sheet.showSnackbar(UNDO)
        compose.onNode(field).assertIsFocused().assertIsDisplayed()
        assertCoveredByNothing(field)
    }

    @Test
    fun theSnackbarKeepsClearOfTheNavigationBarInPlaceOfTheContent() {
        val sheet = openSheetWithRoom { SaveButton() }
        val without = bounds(hasText(SAVE))
        // From the button to the end of the content.
        val end = windowBottom() - without.bottom
        showNavigationBar()
        val bar = px(NAVIGATION_BAR)
        val open = handleTop()
        val save = bounds(hasText(SAVE))
        assertEquals("The content should keep clear of the bar", without.bottom - bar, save.bottom, 1f)

        sheet.showSnackbar(UNDO)
        val panel = bounds(SNACKBAR)
        assertEquals("The snackbar should keep clear of the bar", windowBottom() - bar - px(ShkSpacing.ScreenMargin), panel.bottom, 1f)
        assertEquals("The content should not keep clear of it a second time", panel.top - end, bounds(hasText(SAVE)).bottom, 1f)

        // The screen has the snackbars again, as from the press on Save.
        compose.runOnIdle { sheet.hasSnackbars = false }
        compose.waitForIdle()
        assertEquals("The sheet should be as before", open, handleTop(), 1f)
        assertEquals("The content should keep clear of the bar again", save, bounds(hasText(SAVE)))
    }

    @Test
    fun theRoomComesInOneStep() {
        val sheet = openSheetWithRoom { SaveButton() }
        showNavigationBar()
        val open = handleTop()

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { sheet.snackbar = MESSAGE }
        val tops = topsOfTheNextFrames()
        assertTrue("There should be room for the snackbar: $tops, from $open", tops.last() < open - 1f)
        assertTrue("The sheet should be in no other place on the way: $tops", tops.all { it == open || it == tops.last() })
    }

    @Test
    fun theRoomStaysWhileOneSnackbarTakesThePlaceOfAnother() {
        val sheet = openSheetWithRoom { SaveButton() }
        val open = handleTop()
        sheet.showSnackbar(UNDO)

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { sheet.snackbar = SECOND_MESSAGE }
        val tops = topsOfTheNextFrames()
        compose.onNode(hasText(SECOND_MESSAGE)).assertExists()
        val withRoom = tops.last()
        assertTrue("There should be room for the second one: $tops, from $open", withRoom < open - 1f)
        // At font scale 2.0 the first one has two lines. Its room goes with it, and never more than that.
        assertTrue("There should be room all the time: $tops", tops.all { it <= withRoom + 1f })
    }

    @Test
    fun aSheetThatOpensWhileASnackbarShowsStandsAtTheBottomWithItsRoom() {
        val sheet = openSheetWithRoom(visible = false) { SaveButton() }
        sheet.showSnackbar(UNDO)
        compose.runOnIdle { sheet.visible = true }
        compose.waitForIdle()
        assertEquals("The snackbar should sit at the bottom of the sheet", windowBottom() - px(ShkSpacing.ScreenMargin), bounds(SNACKBAR).bottom, 1f)
        assertCoveredByNothing(hasText(SAVE))
    }

    @Test
    fun aSheetClosedJustAfterItOpenedGoesAllTheSame() {
        val sheet = openSheetWithRoom(visible = false) { SaveButton() }
        sheet.showSnackbar(UNDO)

        // Material 3's own slide up starts a few frames after the sheet is shown, and may not cut the slide down short.
        repeat(FRAMES_UNTIL_IT_SLIDES_UP) { frames ->
            compose.mainClock.autoAdvance = false
            compose.runOnIdle { sheet.visible = true }
            passFrames(frames)
            compose.runOnIdle { sheet.visible = false }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            assertEquals("The sheet closed after $frames frames should be gone", 0, compose.onAllNodes(hasContentDescription(HANDLE)).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun aSheetClosedWhileAFingerHoldsItGoesOnceTheFingerLetsGo() {
        val sheet = openSheetWithRoom { SaveButton() }
        val handle = compose.onNode(hasContentDescription(HANDLE))
        compose.mainClock.autoAdvance = false
        handle.performTouchInput {
            down(center)
            repeat(DRAG_STEPS) { moveBy(Offset(0f, viewConfiguration.touchSlop)) }
        }
        passFrames(FRAMES_THE_FINGER_HOLDS)
        compose.runOnIdle { sheet.visible = false }
        passFrames(FRAMES_THE_FINGER_HOLDS)
        handle.assertExists().performTouchInput { up() }

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        handle.assertDoesNotExist()
    }

    @Test
    fun aDoubleTapOnTheButtonThatClosesTheSheetLeavesNoSheetBehind() {
        var visible by mutableStateOf(false)
        show {
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = { visible = false }) {
                ShkFilledButton(text = SAVE, onClick = { visible = false })
            }
        }

        for (frames in FRAMES_BETWEEN_TWO_TAPS) {
            compose.runOnIdle { visible = true }
            compose.waitForIdle()
            val save = bounds(hasText(SAVE)).center
            compose.mainClock.autoAdvance = false
            tapTheSheetAt(save)
            passFrames(frames)
            // The sheet slides down under the finger, so this tap stops it on its way.
            tapTheSheetAt(save)
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            assertEquals("The sheet tapped again after $frames frames should be gone", 0, compose.onAllNodes(hasContentDescription(HANDLE)).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun aSheetThatItsScreenKeepsVisibleComesBackUp() {
        var dismissals = 0
        show {
            ShkBottomSheet(visible = true, title = TITLE, onDismissRequest = { dismissals++ }) {
                ShkListItem(headline = DUPLICATE, onClick = {})
                SaveButton()
            }
        }
        val open = handleTop()

        Gesture.entries.forEachIndexed { index, gesture ->
            close(gesture)
            compose.waitForIdle()
            assertEquals("$gesture should ask the screen", index + 1, dismissals)
            assertOpenAndTakesTaps("$gesture", open)
        }
    }

    @Test
    fun aSheetShownAgainInAnyFrameComesBackUp() {
        var visible by mutableStateOf(true)
        show {
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = { visible = false }) { SaveButton() }
        }
        val open = handleTop()

        // While it slides down, in the frame or two in which it is all the way down and still in its window, and after that.
        for (closedByItsScreen in listOf(true, false)) {
            repeat(SLIDE_FRAMES) { frames ->
                compose.mainClock.autoAdvance = false
                if (closedByItsScreen) compose.runOnIdle { visible = false } else close(Gesture.BACK)
                passFrames(frames)
                compose.runOnIdle { visible = true }
                compose.mainClock.autoAdvance = true
                compose.waitForIdle()
                // Shown again before Back had closed it, it is closed by it all the same.
                compose.runOnIdle { visible = true }
                assertOpenAndTakesTaps("$frames frames, closed by its screen: $closedByItsScreen", open)
            }
        }
    }

    @Test
    fun aSwipeThatCatchesTheSheetOnItsWayUpClosesIt() {
        var visible by mutableStateOf(true)
        show {
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = { visible = false }) {
                repeat(MORE_ROWS) { ShkListItem(headline = "$ROW $it", onClick = {}) }
            }
        }

        repeat(SLIDE_FRAMES) { frames ->
            compose.runOnIdle { visible = true }
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            dragAndLetGo()
            passFrames(frames)
            // The finger stops the slide first, and swipes before the next frame.
            val handle = compose.onNode(hasContentDescription(HANDLE))
            handle.performTouchInput { down(center) }
            handle.performTouchInput {
                repeat(SWIPE_STEPS) { moveBy(Offset(0f, 2 * viewConfiguration.touchSlop), delayMillis = 1) }
                up()
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            compose.runOnIdle { assertEquals("A swipe after $frames frames should close the sheet", false, visible) }
            compose.onNode(hasContentDescription(HANDLE)).assertDoesNotExist()
        }
    }

    @Test
    fun aSheetWhoseScreenAnswersAFrameLateDoesNotComeBackUpFirst() {
        var visible by mutableStateOf(true)
        var asked by mutableStateOf(false)
        show {
            val scope = rememberCoroutineScope()
            val dismiss: () -> Unit = {
                asked = true
                scope.launch {
                    withFrameNanos {}
                    visible = false
                }
            }
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = dismiss) { ShkListItem(headline = DUPLICATE, onClick = {}) }
        }
        val edge = windowBottom()

        for (gesture in Gesture.entries) {
            compose.runOnIdle {
                asked = false
                visible = true
            }
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            close(gesture)
            val tops = mutableListOf<Float>()
            repeat(SLIDE_FRAMES) {
                passFrames(1)
                if (asked) tops += compose.onAllNodes(hasContentDescription(HANDLE)).fetchSemanticsNodes().map { it.positionInRoot.y }
            }
            assertTrue("$gesture should close the sheet within $SLIDE_FRAMES frames", tops.isNotEmpty())
            assertTrue("The sheet should stay out of sight after $gesture: $tops", tops.all { it > edge - 1f })
            compose.mainClock.autoAdvance = true
            compose.onNode(hasContentDescription(HANDLE)).assertDoesNotExist()
        }
    }

    @Test
    fun aGestureCallsTheNewestFunctionOfTheScreen() {
        var visible by mutableStateOf(false)
        var function by mutableStateOf("")
        val called = mutableListOf<String>()
        show {
            val name = function
            val dismiss = {
                called += name
                visible = false
            }
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = dismiss) { ShkListItem(headline = DUPLICATE, onClick = {}) }
        }

        for (gesture in Gesture.entries) {
            compose.runOnIdle {
                function = "The one it opened with"
                visible = true
            }
            compose.runOnIdle { function = "The newest for $gesture" }
            compose.waitForIdle()
            close(gesture)
            compose.runOnIdle { assertEquals("The newest for $gesture", called.last()) }
        }
        assertEquals("Each gesture should call one function: $called", Gesture.entries.size, called.size)
    }

    @Test
    fun aSheetWhoseContentChangesAsItStopsStaysOpen() {
        var visible by mutableStateOf(true)
        var rows by mutableIntStateOf(0)
        show {
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = { visible = false }) {
                SaveButton()
                repeat(rows) { ShkListItem(headline = "$ROW $it", onClick = {}) }
            }
        }
        val open = listOf(FEWER_ROWS, MORE_ROWS).associateWith {
            compose.runOnIdle { rows = it }
            handleTop()
        }

        // Changes the height [frames] after a slide up began, and back when the sheet has come to rest.
        fun changeTheHeightAfter(frames: Int, slide: String) {
            val before = rows
            val after = open.keys.first { it != before }
            passFrames(frames)
            compose.runOnIdle { rows = after }
            compose.mainClock.autoAdvance = true
            assertOpenAndTakesTaps("$frames frames after $slide, from $before rows to $after", open.getValue(after))
            compose.runOnIdle { rows = before }
            assertOpenAndTakesTaps("$frames frames after $slide, from $before rows to $after and back", open.getValue(before))
        }
        for (before in open.keys) {
            for (frames in FRAMES_NEAR_THE_END) {
                compose.runOnIdle {
                    visible = false
                    rows = before
                }
                compose.waitForIdle()
                compose.mainClock.autoAdvance = false
                compose.runOnIdle { visible = true }
                changeTheHeightAfter(frames, "it was shown")

                compose.mainClock.autoAdvance = false
                dragAndLetGo()
                changeTheHeightAfter(frames, "a finger let go of it")
            }
        }
    }

    @Test
    fun aSheetSwipedAwayAsTheKeyboardGoesIsClosedOrOpen() {
        var visible by mutableStateOf(true)
        show {
            ShkBottomSheet(visible = visible, title = TITLE, onDismissRequest = { visible = false }) {
                SaveButton()
                repeat(MORE_ROWS) { ShkListItem(headline = "$ROW $it", onClick = {}) }
            }
        }
        val open = handleTop()

        // The last step of a keyboard that slides down. Material 3 may miss that the swipe closed the sheet.
        var missed = 0
        for (frames in FRAMES_NEAR_THE_END) {
            compose.runOnIdle { visible = true }
            showInsets(WindowInsets.Type.ime(), LAST_OF_THE_KEYBOARD)
            compose.mainClock.autoAdvance = false
            close(Gesture.SWIPE_ON_THE_HANDLE)
            passFrames(frames)
            if (ShadowDialog.getLatestDialog().isShowing) {
                showInsets(WindowInsets.Type.ime(), 0.dp)
                // The sheet moves and the window changes in one frame, as on a phone.
                compose.mainClock.advanceTimeByFrame()
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            if (visible) {
                missed++
                assertOpenAndTakesTaps("$frames frames of a swipe", open)
            } else {
                compose.onNode(hasContentDescription(HANDLE)).assertDoesNotExist()
            }
        }
        assertTrue("The keyboard should go in the last frame of the swipe once", missed > 0)
    }

    /** The sheet has its handle at [open] again, and a tap on it reaches its button. */
    private fun assertOpenAndTakesTaps(after: String, open: Float) {
        assertEquals("The sheet should be open again after $after", open, handleTop(), 1f)
        val before = saves
        compose.onNode(hasText(SAVE)).performClick()
        compose.runOnIdle { assertEquals("The sheet should take taps after $after", before + 1, saves) }
    }

    /** What closes a sheet from outside its screen. */
    private enum class Gesture { SWIPE_ON_THE_HANDLE, SWIPE_ON_THE_CONTENT, TAP_ABOVE, BACK, TALKBACK }

    private fun close(gesture: Gesture) {
        when (gesture) {
            Gesture.SWIPE_ON_THE_HANDLE -> swipeDownFrom(hasContentDescription(HANDLE))
            Gesture.SWIPE_ON_THE_CONTENT -> swipeDownFrom(hasText(DUPLICATE))
            Gesture.TAP_ABOVE -> tapTheSheetAt(Offset(windowWidth() / 2, handleTop() / 2))
            Gesture.BACK -> compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
            Gesture.TALKBACK -> compose.onNode(hasContentDescription(HANDLE)).performSemanticsAction(SemanticsActions.Dismiss)
        }
    }

    /** Drags the sheet down a little. It then slides back up by itself. */
    private fun dragAndLetGo() {
        val handle = compose.onNode(hasContentDescription(HANDLE))
        handle.performTouchInput {
            down(center)
            repeat(DRAG_STEPS) { moveBy(Offset(0f, viewConfiguration.touchSlop)) }
        }
        passFrames(FRAMES_THE_FINGER_HOLDS)
        handle.performTouchInput { up() }
    }

    private fun swipeDownFrom(matcher: SemanticsMatcher) {
        compose.onNode(matcher).performTouchInput {
            down(center)
            repeat(SWIPE_STEPS) { moveBy(Offset(0f, 2 * viewConfiguration.touchSlop)) }
            up()
        }
    }

    private fun tapTheSheetAt(place: Offset) {
        val window = compose.onNode(isRoot() and hasAnyDescendant(hasContentDescription(HANDLE)))
        window.performTouchInput { down(place) }
        passFrames(FRAMES_OF_A_TAP)
        window.performTouchInput { up() }
    }

    /** Draws [count] frames one by one, as a phone does. One long step of the clock would draw only the last. */
    private fun passFrames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    /** How often [SaveButton] was tapped. */
    private var saves = 0

    @Composable
    private fun SaveButton() = ShkFilledButton(text = SAVE, onClick = { saves++ })

    /** An open sheet with room for its snackbars, which a test changes. */
    private class SheetWithRoom(visible: Boolean) {
        var visible by mutableStateOf(visible)
        var hasSnackbars by mutableStateOf(true)
        var snackbar by mutableStateOf<String?>(null)
        var action by mutableStateOf<String?>(null)
        val results = mutableListOf<ShkSnackbarResult>()
    }

    private fun openSheetWithRoom(visible: Boolean = true, content: @Composable ColumnScope.() -> Unit): SheetWithRoom {
        val sheet = SheetWithRoom(visible)
        show {
            val host = rememberShkSnackbarHostState()
            LaunchedEffect(sheet.snackbar) { sheet.snackbar?.let { sheet.results += host.show(it, sheet.action) } }
            ShkBottomSheet(
                visible = sheet.visible,
                title = TITLE,
                onDismissRequest = {},
                snackbarHostState = host.takeIf { sheet.visible && sheet.hasSnackbars },
                roomForSnackbar = true,
                content = content,
            )
        }
        compose.waitForIdle()
        return sheet
    }

    private fun SheetWithRoom.showSnackbar(action: String?) {
        compose.runOnIdle {
            this.action = action
            snackbar = MESSAGE
        }
        compose.waitForIdle()
    }

    private fun assertCoveredByNothing(matcher: SemanticsMatcher) {
        val top = bounds(SNACKBAR).top
        assertTrue("It should end above the snackbar at $top: ${bounds(matcher)}", bounds(matcher).bottom <= top)
    }

    /** Gives the window of the sheet a navigation bar, which Robolectric has none of. */
    private fun showNavigationBar() {
        showInsets(WindowInsets.Type.navigationBars(), NAVIGATION_BAR)
        compose.waitForIdle()
    }

    /** Gives the bottom of the window of the sheet a navigation bar or a keyboard of this height, as [type] says. */
    private fun showInsets(type: Int, height: Dp) {
        compose.runOnIdle {
            val bottom = Insets.of(0, 0, 0, px(height).toInt())
            val insets = WindowInsets.Builder().setInsets(type, bottom).setVisible(type, height > 0.dp)
            if (type != WindowInsets.Type.ime()) insets.setInsetsIgnoringVisibility(type, bottom)
            composeViewIn(checkNotNull(ShadowDialog.getLatestDialog().window).decorView)!!.dispatchApplyWindowInsets(insets.build())
        }
    }

    private fun composeViewIn(view: View): View? = when (view) {
        is AbstractComposeView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { composeViewIn(view.getChildAt(it)) }
        else -> null
    }

    /** Where the handle is, frame by frame, until the snackbar has appeared or taken the place of another. The clock stands still. */
    private fun topsOfTheNextFrames(): List<Float> = (1..SNACKBAR_FRAMES).map {
        compose.mainClock.advanceTimeByFrame()
        handleTop()
    }

    private fun handleTop(): Float = bounds(hasContentDescription(HANDLE)).top

    private fun bounds(matcher: SemanticsMatcher): Rect = compose.onNode(matcher).fetchSemanticsNode().boundsInRoot

    /** The bottom of the window of the sheet, in its own pixels. */
    private fun windowBottom(): Float = sheetWindow().height.toFloat()

    private fun windowWidth(): Float = sheetWindow().width.toFloat()

    private fun sheetWindow(): IntSize =
        compose.onNode(hasContentDescription(HANDLE)).fetchSemanticsNode().layoutInfo.coordinates.findRootCoordinates().size

    /** Draws [content] in the theme. A test calls it once. */
    private fun show(content: @Composable () -> Unit) {
        compose.setContent { ShkTheme { content() } }
    }

    private fun px(dp: Dp): Float = with(compose.density) { dp.toPx() }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "font {0}")
        fun parameters(): List<Array<Any>> = listOf(1.0f, 2.0f).map { arrayOf(it) }

        private const val TITLE = "Shopping list"
        private const val DUPLICATE = "Duplicate"
        private const val HANDLE = "Drag handle"
        private const val ROW = "Row"
        private const val MESSAGE = "Could not add the photo."
        private const val SECOND_MESSAGE = "Note deleted"
        private const val UNDO = "Undo"
        private const val SAVE = "Save"
        private const val FIELD = "Note"

        /** The snackbar that shows: Material 3's host makes it a polite live region. */
        private val SNACKBAR = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

        /** The least that a snackbar and the margin under it take. */
        private val SNACKBAR_AND_MARGIN = 64.dp

        /** The bar with three buttons. */
        private val NAVIGATION_BAR = 48.dp

        /** Longer than a snackbar without an action shows, with the time it needs to fade out. */
        private const val LONGER_THAN_A_SNACKBAR_MILLIS = 5_000L

        /** Half a second of frames, longer than a snackbar needs to appear or to take the place of another. */
        private const val SNACKBAR_FRAMES = 30

        /** More rows than fit in the window at any font scale. */
        private const val ROWS = 30

        /** Rows that fit in the window, and so few less that Material 3 no longer takes the sheet for open. */
        private const val MORE_ROWS = 4
        private const val FEWER_ROWS = 2

        /** How much of a keyboard shows before the last frame in which it slides down. */
        private val LAST_OF_THE_KEYBOARD = 6.dp

        /** In one of these frames a slide ends, up or down, counted from when it was shown or the finger let go. */
        private val FRAMES_NEAR_THE_END = 18..38

        /** Long enough for the sheet to start sliding, shorter than the whole slide. */
        private const val PART_OF_THE_SLIDE_MILLIS = 100L

        /** More frames than pass from showing a sheet to its slide up. */
        private const val FRAMES_UNTIL_IT_SLIDES_UP = 6

        /** Frames enough for the sheet to follow a finger, or to try to slide down under it. */
        private const val FRAMES_THE_FINGER_HOLDS = 8

        /** So many small moves of a finger that it drags the sheet, and not so many that this closes it. */
        private const val DRAG_STEPS = 3

        /** So many moves of a finger that they close the sheet. */
        private const val SWIPE_STEPS = 8

        /** How long a finger stays down for a tap. */
        private const val FRAMES_OF_A_TAP = 3

        /** From the first tap's end to the second tap of a quick double tap: 48 to 176 milliseconds. */
        private val FRAMES_BETWEEN_TWO_TAPS = 3..11

        /** About half a second of frames, longer than Material 3's slide. */
        private const val SLIDE_FRAMES = 30
    }
}
