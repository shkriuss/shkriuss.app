package app.shkriuss.core.design

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import org.junit.Assert.assertEquals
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
 * Checks [ShkMonthGrid] (docs/apps/calendar/spec.md, "Month"), at font
 * scale 1.0 and 2.0:
 *
 * - each day is a touch target of at least 48dp, also in the narrowest
 *   window, and no two overlap,
 * - TalkBack reads each day as one button with the words the app gives,
 *   "selected" for the chosen one, and nothing else of the grid,
 * - a tap chooses, but not a day that is turned off,
 * - the ring, the fill, the dots, the "+" and the line are drawn on their
 *   days only, and inside them,
 * - the names of the weekdays are short, or one letter where they don't
 *   fit, and stand over their own days, also in weeks that begin with Sunday.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h1200dp-mdpi")
class ShkMonthGridTest(private val fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(TestActivitySetUp(fontScale)).around(compose)

    @Test
    fun eachDayIs48DpInTheNarrowestWindowAndNoTwoOverlap() {
        show(width = ShkMonthGridMinWidth)

        val days = days()
        assertEquals(MARCH.size * 7, days.size)
        val window = window()
        days.forEach { day ->
            val box = day.boundsInRoot
            assertTrue("${words(day)} is ${box.width} wide", box.width >= dp(48f) - 0.5f)
            assertTrue("${words(day)} is ${box.height} tall", box.height >= dp(48f) - 0.5f)
            assertTrue("${words(day)} is cut off: $box in $window", box.left >= window.left - 0.5f && box.right <= window.right + 0.5f)
        }
        days.forEachIndexed { index, day ->
            days.drop(index + 1).forEach { other ->
                assertTrue("${words(day)} and ${words(other)} overlap", !day.boundsInRoot.deflate(0.5f).overlaps(other.boundsInRoot.deflate(0.5f)))
            }
        }
    }

    @Test
    fun inAWiderSpaceItReachesEightDpPastItAsARowDoes() {
        show(width = 412.dp)

        val window = window()
        val first = day("2026-03-02").boundsInRoot
        val last = day("2026-03-08").boundsInRoot
        assertEquals(window.left + dp(8f), first.left, 1f)
        assertEquals(window.right - dp(8f), last.right, 1f)
    }

    @Test
    fun aDayIsOneButtonWithItsWordsAndTheChosenOneIsSelected() {
        show()

        days().forEach { day ->
            assertEquals(Role.Button, day.config[SemanticsProperties.Role])
            assertNull("The number of ${words(day)} is read too", day.config.getOrNull(SemanticsProperties.Text))
            val expected = if (words(day) == CHOSEN) true else null
            assertEquals(words(day), expected, day.config.getOrNull(SemanticsProperties.Selected))
        }
        // The names of the weekdays are only for the eye.
        val read = compose.onAllNodes(hasClickAction().not() and SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
        assertEquals("Something else is read", 0, read.fetchSemanticsNodes().count { SemanticsProperties.Text in it.config })
    }

    @Test
    fun aTapChoosesTheDayAndOneThatIsTurnedOffIgnoresIt() {
        var tapped: LocalDate? = null
        show(onChoose = { tapped = it })

        compose.onNode(hasContentDescription("2026-04-05")).assertIsNotEnabled().performClick()
        assertNull(tapped)
        compose.onNode(hasContentDescription("2026-03-20")).performClick()
        assertEquals(LocalDate.of(2026, 3, 20), tapped)
        // A day of the month beside it can be chosen too.
        compose.onNode(hasContentDescription("2026-02-23")).performClick()
        assertEquals(LocalDate.of(2026, 2, 23), tapped)
    }

    @Test
    fun theChosenDayIsFilledAndTodayHasARingAroundItsNumber() {
        show()

        val fill = drawnOn(CHOSEN).boxOf(ACCENT)
        val ring = drawnOn(TODAY).boxOf(ACCENT)
        assertNotNull("The chosen day is not filled", fill)
        assertNotNull("Today has no ring", ring)
        assertEquals("The ring is 4dp around where the fill would be", fill!!.width + dp(8f), ring!!.width, 3f)
        assertTrue("Both are inside their day", ring.width <= day(TODAY).boundsInRoot.width)
        // Between the ring and the number there is nothing: a ring, no fill.
        val beside = drawnOn(TODAY)[(ring.left + dp(6f)).toInt(), ring.center.y.toInt()]
        assertTrue("Today is filled", beside.isAbout(LightShkColors.background))
        val sameOnTheChosen = drawnOn(CHOSEN)[(fill.left + dp(2f)).toInt(), fill.center.y.toInt()]
        assertTrue("The same place of the chosen day is filled", sameOnTheChosen.isAbout(ACCENT))
        assertNull("Another day has a ring or a fill", drawnOn("2026-03-20").boxOf(ACCENT))
    }

    @Test
    fun aDayThatIsTodayAndChosenShowsBoth() {
        var chosen by mutableStateOf(LocalDate.parse(CHOSEN))
        compose.setContent {
            ShkTheme(darkTheme = false) { ShkMonthGrid(weeks = march(chosen), onChoose = {}) }
        }
        val ring = drawnOn(TODAY).boxOf(ACCENT)!!.width
        chosen = LocalDate.parse(TODAY)
        compose.waitForIdle()

        val both = drawnOn(TODAY)
        assertEquals("The ring stays", ring, both.boxOf(ACCENT)!!.width, 1f)
        val box = both.boxOf(ACCENT)!!
        val line = box.center.y.toInt()
        val accent = (box.left.toInt() until box.center.x.toInt()).map { both[it, line].isAbout(ACCENT) }
        assertTrue("From the edge: the ring, a gap and the fill", accent.first() && accent.indexOf(false) < accent.lastIndexOf(true))
    }

    @Test
    fun theDotsArePutUnderTheNumberInTheirOrderWithAPlusForMore() {
        show()

        val drawn = drawnOn(FULL)
        val dots = listOf(LightShkColors.markBlue, LightShkColors.markRed, LightShkColors.markGreen).map { drawn.boxOf(it) }
        dots.forEach { assertNotNull("A dot is missing", it) }
        assertEquals("In their order", dots.map { it!!.left }, dots.map { it!!.left }.sorted())
        assertNull("The fourth has no dot", drawn.boxOf(LightShkColors.markOrange))
        val plus = under(FULL).boxOf(LightShkColors.textSecondary)
        assertNotNull("No plus", plus)
        assertTrue("The plus is after the dots", plus!!.left > dots.last()!!.right)
        assertTrue("The plus is inside the day", plus.right < day(FULL).boundsInRoot.width)
        assertNull("A day with one dot has no plus", under(CHOSEN).boxOf(LightShkColors.textSecondary))
    }

    @Test
    @Config(qualifiers = "+ar")
    fun fromRightToLeftTheDotsBeginAtTheRight() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ShkTheme(darkTheme = false) { ShkMonthGrid(weeks = march(LocalDate.parse(CHOSEN)), onChoose = {}) }
            }
        }
        val drawn = drawnOn(FULL)
        val blue = drawn.boxOf(LightShkColors.markBlue)!!
        val red = drawn.boxOf(LightShkColors.markRed)!!
        assertTrue("The first dot is the rightmost", blue.left > red.right - 1)
        assertTrue("Monday is at the right", day("2026-03-02").boundsInRoot.left > day("2026-03-08").boundsInRoot.left)
    }

    @Test
    fun aLineRunsAcrossItsDayOnlyRightUnderWhatTheDayHolds() {
        show()

        val line = under(HOLIDAY).boxOf(LightShkColors.textSecondary)
        assertNotNull("No line", line)
        assertEquals("From side to side, with a gap of 4dp", day(HOLIDAY).boundsInRoot.width - dp(8f), line!!.width, 3f)
        assertNull("The day after has a line", under("2026-03-04").boxOf(LightShkColors.textSecondary))
        // With dots too, the line is under them.
        val both = under(BOTH)
        val lower = both.boxOf(LightShkColors.textSecondary)
        assertNotNull("No line under the dots", lower)
        assertTrue("The line is under the dots", lower!!.top >= both.boxOf(LightShkColors.markOrange)!!.bottom)
        assertTrue("With no dots the line is nearer to the number", line.top < lower.top)
        assertTrue("The line is inside its day", lower.bottom <= both.height)
    }

    @Test
    fun everyWeekIsAsTallWithOrWithoutMarks() {
        show()

        val heights = days().map { it.boundsInRoot.height }.toSet()
        assertEquals("One height for all days: $heights", 1, heights.size)
    }

    @Test
    fun theNamesOfTheWeekdaysAreShortWhereTheyFit() {
        show()
        assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), weekdaysInTheirColumns())
    }

    @Test
    @Config(qualifiers = "+fr")
    fun theNamesOfTheWeekdaysAreOneLetterWhereTheShortOnesDoNotFit() {
        show(width = ShkMonthGridMinWidth)
        val short = listOf("lun.", "mar.", "mer.", "jeu.", "ven.", "sam.", "dim.")
        assertEquals(if (fontScale == 1f) short else listOf("L", "M", "M", "J", "V", "S", "D"), weekdaysInTheirColumns())
    }

    @Test
    fun aWeekThatBeginsWithSundayHasItsNameFirst() {
        show(startsWith = DayOfWeek.SUNDAY)
        assertEquals("2026-02-22", words(days().first()))
        assertEquals(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"), weekdaysInTheirColumns())
    }

    /** The names that show, from the first column to the last. Each is inside its own, clear of the next. */
    private fun weekdaysInTheirColumns(): List<String> {
        val hidden = SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)
        val names = compose.onAllNodes(hidden).fetchSemanticsNodes()
            // The names in the other form are measured, but have no place.
            .filter { it.layoutInfo.isPlaced }
            .sortedBy { it.boundsInRoot.left }
        val columns = days().take(7).map { it.boundsInRoot }
        assertEquals("One name for each column", columns.size, names.size)
        names.zip(columns).forEach { (name, column) ->
            val box = name.boundsInRoot
            assertTrue("${text(name)} is wider than its column", box.left >= column.left + dp(1f) && box.right <= column.right - dp(1f))
            assertEquals("${text(name)} is over its days", column.center.x, box.center.x, 1f)
        }
        return names.map(::text)
    }

    private fun text(node: SemanticsNode): String = node.config[SemanticsProperties.Text].single().text

    private fun show(width: Dp = 412.dp, startsWith: DayOfWeek = DayOfWeek.MONDAY, onChoose: (LocalDate) -> Unit = {}) {
        compose.setContent {
            ShkTheme(darkTheme = false) {
                // A screen of this width, with the margin of a narrow one.
                Box(Modifier.requiredWidth(width).padding(horizontal = ShkSpacing.ScreenMargin)) {
                    ShkMonthGrid(weeks = march(LocalDate.parse(CHOSEN), startsWith), onChoose = onChoose)
                }
            }
        }
        shownWidth = width
    }

    private var shownWidth: Dp = 0.dp

    /** The window that [show] stands for: around the middle of the grid. */
    private fun window(): Rect {
        val grid = days().map { it.boundsInRoot }
        val middle = (grid.minOf { it.left } + grid.maxOf { it.right }) / 2
        val half = dp(shownWidth.value) / 2
        return Rect(middle - half, 0f, middle + half, grid.maxOf { it.bottom })
    }

    private fun days(): List<SemanticsNode> = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()

    private fun day(words: String): SemanticsNode = compose.onNode(hasContentDescription(words)).fetchSemanticsNode()

    private fun words(day: SemanticsNode): String = day.config[SemanticsProperties.ContentDescription].single()

    private fun drawnOn(words: String) = compose.drawnIn(day(words).boundsInRoot)

    /** What is drawn on a day under its number and its ring: the dots, the "+" and the line. */
    private fun under(words: String): PixelMap {
        val box = day(words).boundsInRoot
        // The number's circle is 28dp, as large as 28sp text at a larger font size, and the ring 4dp around it.
        val circle = with(compose.density) { 28.sp.toPx() }
        return compose.drawnIn(box.copy(top = box.top + circle + dp(10f)))
    }

    private fun dp(value: Float): Float = value * compose.density.density

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "font {0}")
        fun parameters(): List<Array<Any>> = listOf(1.0f, 2.0f).map { arrayOf(it) }

        private const val CHOSEN = "2026-03-12"
        private const val TODAY = "2026-03-17"
        private const val FULL = "2026-03-25"
        private const val HOLIDAY = "2026-03-03"
        private const val BOTH = "2026-03-10"

        private val ACCENT = LightShkColors.accent

        private val MARKS = mapOf(
            CHOSEN to listOf(ShkMark.Pink),
            BOTH to listOf(ShkMark.Orange),
            FULL to listOf(ShkMark.Blue, ShkMark.Red, ShkMark.Green, ShkMark.Orange),
        )

        /** The first days of the weeks of March 2026, from Monday 23 February. */
        private val MARCH = (0L..5L).map { LocalDate.of(2026, 2, 23).plusWeeks(it) }

        /**
         * March 2026, in weeks that begin with [startsWith]. The words of a
         * day are its date, so a test can name it. Sunday 5 April is turned
         * off.
         */
        private fun march(chosen: LocalDate, startsWith: DayOfWeek = DayOfWeek.MONDAY): List<List<ShkMonthDay>> = MARCH.map { monday ->
            val first = monday.with(TemporalAdjusters.previousOrSame(startsWith))
            (0L..6L).map { first.plusDays(it) }.map { day ->
                ShkMonthDay(
                    day = day,
                    spoken = "$day",
                    inMonth = day.monthValue == 3,
                    isToday = "$day" == TODAY,
                    isChosen = day == chosen,
                    marks = MARKS["$day"].orEmpty(),
                    hasMore = MARKS["$day"].orEmpty().size > 3,
                    hasLine = "$day" == HOLIDAY || "$day" == BOTH,
                    enabled = day < LocalDate.of(2026, 4, 5),
                )
            }
        }
    }
}
