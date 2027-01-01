package app.shkriuss.core.design

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [ShkSquareGrid], [ShkSquare] and [ShkSquareGridHeading]
 * (docs/apps/photos/spec.md, "Photos, the timeline", "Albums" and
 * "TalkBack"), at font scale 0.85, the smallest of Android's settings, 1.0
 * and 2.0:
 *
 * - as many squares as fit are in a row, as wide as they are tall, 2dp
 *   apart, and the headings start where other text does,
 * - only what shows is composed,
 * - TalkBack reads a square as one button with the app's words, with
 *   "Choose" and the app's actions, and the words under it not at all,
 * - a tap and a long press each do their own, and while squares are being
 *   chosen a tap chooses,
 * - a picture fills its square and is cut to it,
 * - the mark, the frame, the sign, the icon and the ring of the focus are
 *   drawn where they belong, also on a black and on a white picture,
 * - a heading has a check only while squares are being chosen, and nothing
 *   moves when it comes,
 * - from right to left, all of it is mirrored.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h1200dp-mdpi")
class ShkSquareGridTest(private val fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale)).around(compose)

    private val done = mutableListOf<String>()

    /** The squares that are chosen, or null while none are being chosen. */
    private var chosen: Set<Int>? by mutableStateOf(null)

    @Test
    fun aRowHoldsAsManySquaresAsFitAndTheyFillIt() {
        mapOf(320.dp to 2, 360.dp to 3, 412.dp to 3, 600.dp to 5, 800.dp to 6).forEach { (width, inARow) -> checkRow(width, inARow) }
    }

    private var width: Dp by mutableStateOf(360.dp)
    private var shown = false

    private fun checkRow(width: Dp, inARow: Int) {
        this.width = width
        if (!shown) show()
        shown = true
        compose.waitForIdle()

        val squares = squares().map { it.boundsInRoot }
        val row = squares.filter { it.top == squares.first().top }
        assertEquals("Squares in a row at $width", inARow, row.size)
        row.forEach {
            assertTrue("${it.width} wide at $width", it.width >= dp(112f))
            assertEquals("As tall as wide", it.width, it.height, 1f)
        }
        row.zipWithNext { one, next -> assertEquals("The gap", dp(2f), next.left - one.right, 1f) }
        // 16dp of margin on each side, and the grid reaches back over 8 of them.
        assertEquals("Edge to edge", dp(width.value - 16f), row.last().right - row.first().left, 1f)
        val heading = compose.onNode(hasText(TODAY)).fetchSemanticsNode().boundsInRoot
        assertEquals("The heading starts where other text does", row.first().left + dp(8f), heading.left, 1f)
    }

    @Test
    fun onlyWhatShowsIsComposedAndItScrollsToAnyPlace() {
        val state = LazyGridState()
        var composed = 0
        compose.setContent {
            ShkTheme(darkTheme = false) {
                Box(Modifier.requiredWidth(360.dp).height(600.dp).padding(horizontal = ShkSpacing.ScreenMargin)) {
                    ShkSquareGrid(state = state) {
                        items(MANY, key = { it }) {
                            composed++
                            ShkSquare(spoken = "Photo $it", onClick = {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("$composed of $MANY were composed", composed < 60)

        compose.runOnUiThread { state.requestScrollToItem(MANY - 1) }
        compose.onNode(hasContentDescription("Photo ${MANY - 1}")).assertExists()
        assertTrue("$composed of $MANY were composed", composed < 120)
    }

    @Test
    fun talkBackReadsASquareAsOneButtonAndOffersItsActions() {
        showOne(title = "Trips", line = "214 photos", actions = listOf("Move to trash"))

        val square = squares().single()
        assertEquals(listOf(SPOKEN), square.config[SemanticsProperties.ContentDescription])
        assertEquals(Role.Button, square.config[SemanticsProperties.Role])
        assertNull("The words under it are read too", square.config.getOrNull(SemanticsProperties.Text))
        assertNull("It says a state", square.config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf("Choose", "Move to trash"), square.config[SemanticsActions.CustomActions].map { it.label })
        assertEquals("Choose", square.config[SemanticsActions.OnLongClick].label)

        compose.runOnUiThread { square.config[SemanticsActions.CustomActions].forEach { it.action() } }
        assertEquals(listOf(CHOOSE, "Move to trash"), done)
    }

    @Test
    fun whileChoosingTalkBackReadsWhetherASquareIsChosen() {
        chosen = emptySet()
        showOne(actions = listOf("Move to trash"))

        assertEquals("not chosen", squares().single().config[SemanticsProperties.StateDescription])
        assertEquals("Choose", squares().single().config[SemanticsActions.OnClick].label)
        chosen = setOf(1)
        compose.waitForIdle()
        val square = squares().single()
        assertEquals("chosen", square.config[SemanticsProperties.StateDescription])
        assertEquals("Leave out", square.config[SemanticsActions.OnClick].label)
        assertEquals(listOf(SPOKEN), square.config[SemanticsProperties.ContentDescription])
        assertFalse("It offers an action of a single photo", SemanticsActions.CustomActions in square.config)
    }

    @Test
    fun aTapAndALongPressEachDoTheirOwn() {
        showOne()

        square().performClick()
        assertEquals(listOf(TAP), done)
        // The press that begins the choosing is over when the finger goes up: it is no tap on top of it.
        square().performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(listOf(TAP, CHOOSE), done) }
        assertEquals(setOf(1), chosen)

        square().performClick()
        compose.runOnIdle { assertEquals(listOf(TAP, CHOOSE, CHOOSE), done) }
        assertEquals("Left out again", emptySet<Int>(), chosen)
    }

    @Test
    fun aSquareThatCannotBeChosenHasNoLongPress() {
        compose.setContent { ShkTheme { ShkSquare(spoken = SPOKEN, onClick = { done += TAP }) } }

        assertFalse(SemanticsActions.OnLongClick in squares().single().config)
        assertFalse(SemanticsActions.CustomActions in squares().single().config)
        square().performClick()
        compose.runOnIdle { assertEquals(listOf(TAP), done) }
    }

    @Test
    fun theMarkShowsOnEveryPictureAndAChosenOneHasAFrame() {
        var picture by mutableStateOf(Color.Black)
        compose.setContent { ShkTheme(darkTheme = false) { Square(ColorPainter(picture)) } }

        listOf(Color.Black, Color.White).forEach {
            picture = it
            chosen = null
            assertNull("A mark without choosing", drawn().boxOf(RING))
            assertNull("A frame without choosing", drawn().boxOf(ACCENT))

            chosen = emptySet()
            val ring = drawn().boxOf(RING)
            assertNotNull("No ring on $it", ring)
            assertEquals("The ring is as wide as tall", ring!!.width, ring.height, 1f)
            assertEquals("It is at the top start", dp(6f), ring.left, 1f)
            val rim = drawn()[dp(5f).toInt(), ring.center.y.toInt()]
            assertTrue("It has a rim against the picture", rim.isAbout(LightShkColors.background))
            assertNull("Not chosen, but it has a frame", drawn().boxOf(ACCENT))

            chosen = setOf(1)
            val all = drawn()
            assertEquals("The frame is at the edge", Rect(0f, 0f, all.width.toFloat(), all.height.toFloat()), all.boxOf(ACCENT))
            assertTrue("The mark is filled", all[dp(8f).toInt(), dp(16f).toInt()].isAbout(ACCENT))
            assertNull("The ring is left", all.boxOf(RING))
            val middle = all.width / 2
            assertTrue("The picture is inside the frame", all[middle, dp(9f).toInt()].isAbout(it))
            assertTrue("There is a gap after the frame", all[middle, dp(5f).toInt()].isAbout(LightShkColors.background))
        }
    }

    /** A photo that is twice as wide as tall loses its two sides, and leaves nothing of the square empty. */
    @Test
    fun aWidePictureFillsTheSquareAndIsCutToIt() {
        val wide = object : Painter() {
            override val intrinsicSize = Size(200f, 100f)

            override fun DrawScope.onDraw() {
                drawRect(SIGN)
                drawRect(PICTURE, topLeft = Offset(size.width / 4, 0f), size = Size(size.width / 2, size.height))
            }
        }
        compose.setContent { ShkTheme(darkTheme = false) { Square(wide) } }

        val all = drawn()
        val edge = dp(2f).toInt()
        listOf(edge to edge, all.width - 1 - edge to edge, edge to all.height - 1 - edge, all.width / 2 to all.height / 2).forEach { (x, y) ->
            assertTrue("$x, $y", all[x, y].isAbout(PICTURE))
        }
    }

    /**
     * Android draws its light layer over the ring too, so the test asks for
     * the contrast that a ring needs, 3 to 1, and not for its exact colours.
     */
    @Test
    fun withAKeyboardARingShowsTheFocusOnEveryPicture() {
        var picture by mutableStateOf(Color.Black)
        var dark by mutableStateOf(false)
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            ShkTheme(darkTheme = dark) { Square(ColorPainter(picture)) }
        }
        square().performClick()
        val middle = drawn().width / 2
        assertTrue("A tap leaves no ring", drawn()[middle, 1].isAbout(Color.Black))

        compose.runOnUiThread { input.requestInputMode(InputMode.Keyboard) }
        square().requestFocus()
        listOf(false, true).forEach { theme ->
            listOf(Color.Black, Color.White).forEach { color ->
                listOf(null, setOf(1)).forEach { choice ->
                    dark = theme
                    picture = color
                    chosen = choice
                    val all = drawn()
                    val rim = all[middle, dp(4f).toInt()]
                    listOf(1, all.height - 2).forEach { y ->
                        assertTrue("dark $theme, $color, $choice: ${all[middle, y]} on $rim", contrast(all[middle, y], rim) >= 3)
                    }
                }
            }
        }
    }

    @Test
    fun theSignIsAtTheBottomEndOnADiscOfItsOwn() {
        compose.setContent { ShkTheme(darkTheme = false) { Square(ColorPainter(PICTURE), sign = ColorPainter(SIGN)) } }

        val all = drawn()
        val sign = all.boxOf(SIGN)!!
        val disc = all.boxOf(LightShkColors.background)!!
        assertEquals(dp(16f), sign.width, 1f)
        assertEquals("The disc is 4dp from the edges", all.width - dp(4f), disc.right, 1f)
        assertEquals("The disc is 4dp from the edges", all.height - dp(4f), disc.bottom, 1f)
        // Its outermost pixels are mixed with the picture.
        assertEquals(dp(24f), disc.width, 2f)
        assertEquals("The sign is in its middle", disc.center.x, sign.center.x, 1f)
    }

    @Test
    fun withoutAPictureTheIconIsInTheMiddleOfAQuietSquare() {
        var image: Painter? by mutableStateOf(null)
        compose.setContent { ShkTheme(darkTheme = false) { Square(image, icon = ColorPainter(SIGN)) } }

        val empty = drawn()
        // The icon takes the colour of less important text.
        val icon = empty.boxOf(LightShkColors.textSecondary)!!
        assertEquals(dp(32f), icon.width, 1f)
        assertEquals(empty.width / 2f, icon.center.x, 1f)
        assertEquals(empty.height / 2f, icon.center.y, 1f)
        assertTrue(empty[1, 1].isAbout(LightShkColors.surfaceHigh))
        image = ColorPainter(PICTURE)
        assertNull("The icon is over a picture", drawn().boxOf(LightShkColors.textSecondary))
        assertTrue(drawn()[1, 1].isAbout(PICTURE))
    }

    @Test
    fun theWordsAreUnderTheSquareAndWrap() {
        showOne(title = LONG, line = "214 photos")

        val cell = squares().single().boundsInRoot
        // TalkBack does not hear them: [talkBackReadsASquareAsOneButtonAndOffersItsActions].
        val title = compose.onNode(hasText(LONG), useUnmergedTree = true).fetchSemanticsNode()
        val line = compose.onNode(hasText("214 photos"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val words = title.boundsInRoot
        assertTrue("The title is under the square", words.top >= cell.top + cell.width)
        assertTrue("The line is under the title", line.top >= words.bottom)
        assertTrue("The words reach out of the cell", words.left >= cell.left + dp(4f) && words.right <= cell.right - dp(4f) && line.bottom <= cell.bottom)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.runOnIdle { title.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
        assertTrue("The title does not wrap", layouts.single().lineCount > 1)
        assertFalse("The title is cut off", layouts.single().hasVisualOverflow)
    }

    @Test
    fun theHeadingOfADayHasACheckOnlyWhileChoosingAndNothingMoves() {
        show()
        fun places() = squares().map { it.boundsInRoot } + compose.onNode(hasText(TODAY)).fetchSemanticsNode().boundsInRoot
        val before = places()
        assertTrue(SemanticsProperties.Heading in compose.onNode(hasText(TODAY)).fetchSemanticsNode().config)
        compose.onNode(IS_CHECK).assertDoesNotExist()

        chosen = setOf(2)
        compose.waitForIdle()
        assertEquals("Something moved", before, places())
        val check = compose.onNode(IS_CHECK).fetchSemanticsNode()
        assertEquals(listOf(ALL), check.config[SemanticsProperties.ContentDescription])
        assertEquals("not chosen", check.config[SemanticsProperties.StateDescription])
        val target = check.boundsInRoot
        assertEquals(dp(48f), target.width, 1f)
        assertTrue("${target.height} tall", target.height >= dp(48f))
        assertEquals("It ends where the squares do", before.maxOf { it.right }, target.right, 1f)
        assertTrue("It is over a square", target.bottom <= squares().first().boundsInRoot.top)

        val mark = compose.drawnIn(target).boxOf(RING)!!
        assertEquals("The mark ends where text does", target.width - dp(10f), mark.right, 1f)

        compose.onNode(IS_CHECK).performClick()
        compose.waitForIdle()
        assertEquals(TODAYS.toSet(), chosen)
        assertEquals("chosen", compose.onNode(IS_CHECK).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertNotNull("The check is not filled", compose.drawnIn(target).boxOf(ACCENT))
    }

    @Test
    fun fromRightToLeftAllOfItIsMirrored() {
        direction = LayoutDirection.Rtl
        chosen = emptySet()
        show()

        val first = squares().first().boundsInRoot
        val check = compose.onNode(IS_CHECK).fetchSemanticsNode().boundsInRoot
        assertTrue("The first square is at the right", first.left > squares()[1].boundsInRoot.left)
        assertEquals("The heading too", first.right - dp(8f), compose.onNode(hasText(TODAY)).fetchSemanticsNode().boundsInRoot.right, 1f)
        assertEquals("The check is at the left", squares()[2].boundsInRoot.left, check.left, 1f)
        assertTrue("The mark is at the right of its square", compose.drawnIn(first).boxOf(RING)!!.left > first.width / 2)
    }

    private var direction = LayoutDirection.Ltr

    /** A grid in a screen of [width], with today's photos under their heading. */
    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            ShkTheme(darkTheme = false) {
                Box(Modifier.requiredWidth(width).height(800.dp).padding(horizontal = ShkSpacing.ScreenMargin)) { Today() }
            }
        }
    }

    @Composable
    private fun Today() {
        ShkSquareGrid {
            shkGridRow(key = TODAY) {
                ShkSquareGridHeading(
                    text = TODAY,
                    allDescription = ALL,
                    onChooseAll = { chosen = chosen.orEmpty() + TODAYS },
                    allChosen = chosen?.containsAll(TODAYS),
                )
            }
            items(TODAYS, key = { it }) { photo ->
                ShkSquare(spoken = "$SPOKEN $photo", onClick = {}, onChoose = {}, chosen = chosen?.contains(photo))
            }
        }
    }

    private fun showOne(title: String? = null, line: String? = null, actions: List<String> = emptyList()) = compose.setContent {
        ShkTheme(darkTheme = false) {
            Box(Modifier.requiredWidth(SIDE)) {
                ShkSquare(
                    spoken = SPOKEN,
                    onClick = { done += TAP },
                    title = title,
                    line = line,
                    onChoose = ::choose,
                    chosen = chosen?.contains(1),
                    actions = actions.map { CustomAccessibilityAction(it) { done.add(it) } },
                )
            }
        }
    }

    @Composable
    private fun Square(image: Painter?, icon: Painter? = null, sign: Painter? = null) {
        Box(Modifier.requiredWidth(SIDE)) {
            ShkSquare(spoken = SPOKEN, onClick = {}, image = image, icon = icon, sign = sign, onChoose = ::choose, chosen = chosen?.contains(1))
        }
    }

    private fun choose() {
        done += CHOOSE
        chosen = if (1 in chosen.orEmpty()) emptySet() else setOf(1)
    }

    private fun squares(): List<SemanticsNode> = compose.onAllNodes(hasClickAction() and IS_CHECK.not()).fetchSemanticsNodes()

    private fun square() = compose.onNode(hasContentDescription(SPOKEN))

    private fun drawn(): PixelMap {
        compose.waitForIdle()
        return compose.drawnIn(squares().single().boundsInRoot)
    }

    private fun contrast(one: Color, other: Color): Float {
        val (light, dark) = listOf(one.luminance(), other.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun dp(value: Float): Float = value * compose.density.density

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "font {0}")
        fun parameters(): List<Array<Any>> = listOf(0.85f, 1.0f, 2.0f).map { arrayOf(it) }

        private const val SPOKEN = "Photo, 24 December 2026, 14:05"
        private const val TODAY = "Today"
        private const val ALL = "All of today"
        private const val LONG = "Two weeks in the mountains with everybody"
        private const val TAP = "tap"
        private const val CHOOSE = "choose"
        private const val MANY = 100_000

        private val TODAYS = (1..8).toList()
        private val SIDE = 160.dp
        private val PICTURE = Color(0xFF7EC8E3)
        private val SIGN = LightShkColors.text
        private val ACCENT = LightShkColors.accent
        private val RING = LightShkColors.textSecondary

        private val IS_CHECK = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
    }
}
