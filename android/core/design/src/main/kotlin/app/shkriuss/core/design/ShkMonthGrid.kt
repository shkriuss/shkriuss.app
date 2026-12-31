package app.shkriuss.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * One day of a [ShkMonthGrid]. It holds what the grid draws and what
 * TalkBack reads, and nothing about what takes place on the day.
 */
@Immutable
data class ShkMonthDay(
    /** The day itself. The grid shows its number. */
    val day: LocalDate,
    /**
     * All that TalkBack reads of the day, in the app's words: the date, and
     * what the marks and the line stand for, such as "Monday 16 November,
     * 2 events, today". TalkBack adds "selected" and "button" itself.
     */
    val spoken: String,
    /** Whether the day is of the month that shows. A day of a month beside it is quieter. */
    val inMonth: Boolean = true,
    /** Today has a ring. */
    val isToday: Boolean = false,
    /** The chosen day is filled. */
    val isChosen: Boolean = false,
    /** The dots under the number, in this order. The grid draws the first three. */
    val marks: List<ShkMark> = emptyList(),
    /** Whether there is more than the dots show. It draws a "+" after them. */
    val hasMore: Boolean = false,
    /** Whether a line runs across the day, such as for a public holiday. */
    val hasLine: Boolean = false,
    /** Whether the day can be chosen. One that can't is dimmed, and ignores taps. */
    val enabled: Boolean = true,
)

/**
 * A month as weeks of seven days, one of them chosen: the names of the
 * weekdays, and under them one row for each of [weeks]. Use it to show what
 * a month holds and to go to a day of it, as Calendar does. To pick a date
 * for a form, use [ShkDatePicker].
 *
 * The caller gives the weeks whole, each from the first day of the week
 * where the phone is, with the days of the months beside it that fill the
 * first and the last one. A tap on a day calls [onChoose]; the caller
 * changes which day is chosen.
 *
 * Each day is one touch target, at least 48dp wide and tall, and one
 * TalkBack item, a button with the words of [ShkMonthDay.spoken]. The dots,
 * the "+", the line and the names of the weekdays are not read: the words
 * of the day say it all. A name of a weekday is short, such as "Mon", and
 * only its first letter where the short ones don't fit side by side.
 *
 * As the rows of a list, it reaches 8dp past the edges of the space it is
 * given. Where that is too narrow for seven days of 48dp, it reaches as far
 * as they need: up to 16dp, the margin of a narrow screen, from
 * [ShkMonthGridMinWidth]. In less than that, show a list of days in its
 * place. It is as tall as its content, and does not scroll.
 */
@Composable
fun ShkMonthGrid(weeks: List<List<ShkMonthDay>>, onChoose: (LocalDate) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().wideEnoughForAWeek()) {
        WeekdayNames(weeks.first().map { it.day.dayOfWeek })
        weeks.forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day -> DayCell(day, onChoose) }
            }
        }
    }
}

/**
 * The narrowest window, or pane, that a [ShkMonthGrid] fits in: seven days
 * of 48dp, side by side, from edge to edge.
 */
val ShkMonthGridMinWidth: Dp = ShkSpacing.MinTouchTarget * 7

/** Lays out the grid [RowReach] past both edges, and further where seven days need more. */
private fun Modifier.wideEnoughForAWeek(): Modifier = layout { measurable, constraints ->
    val width = maxOf(constraints.maxWidth + 2 * RowReach.roundToPx(), ShkMonthGridMinWidth.roundToPx())
    val placeable = measurable.measure(Constraints.fixedWidth(width))
    layout(constraints.maxWidth, placeable.height) {
        placeable.placeRelative(x = (constraints.maxWidth - width) / 2, y = 0)
    }
}

/**
 * The names of [days] over their columns: all short, or all only one
 * letter where a short one does not fit its column with a gap to the next,
 * so that none is cut and no two touch. TalkBack skips them: the words of
 * each day name its weekday.
 */
@Composable
private fun WeekdayNames(days: List<DayOfWeek>) {
    val locale = currentLocale()
    Layout(
        content = {
            WeekdayStyles.forEach { style ->
                days.forEach { day ->
                    ShkText(
                        text = day.getDisplayName(style, locale),
                        modifier = Modifier.semantics { hideFromAccessibility() },
                        style = ShkTextStyle.Caption,
                        color = ShkTheme.colors.textSecondary,
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val column = constraints.maxWidth / days.size
        val room = column - ShkSpacing.ExtraSmall.roundToPx()
        val names = measurables.map { it.measure(Constraints()) }.chunked(days.size)
        val shown = names.firstOrNull { row -> row.all { it.width <= room } } ?: names.last()
        layout(constraints.maxWidth, shown.maxOf { it.height }) {
            shown.forEachIndexed { index, name ->
                name.placeRelative(x = constraints.maxWidth * index / days.size + (column - name.width) / 2, y = 0)
            }
        }
    }
}

/**
 * One day: its number in the circle, the dots under it, and the line
 * across it. The line follows the dots, or the number when there are none,
 * so that it is always nearer to its own day than to the one below. All
 * days are as tall as one with everything.
 */
@Composable
private fun RowScope.DayCell(day: ShkMonthDay, onChoose: (LocalDate) -> Unit) {
    val alpha = if (day.enabled) 1f else DisabledContentAlpha
    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = maxOf(ShkSpacing.MinTouchTarget, CellPart * 4 + ringSize() + dotSize() + LineWidth))
            .clip(ShkShapes.Field)
            .clickable(enabled = day.enabled, role = Role.Button) { onChoose(day.day) }
            .semantics {
                contentDescription = day.spoken
                if (day.isChosen) selected = true
            }
            .padding(vertical = CellPart),
        verticalArrangement = Arrangement.spacedBy(CellPart),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DayNumber(day, alpha)
        if (day.marks.isNotEmpty() || day.hasMore) DayMarks(day, alpha)
        if (day.hasLine) DayLine(alpha)
    }
}

/**
 * The number of [day]. The fill of the chosen day and the ring of today
 * leave a gap between them, so a day that is both shows both.
 */
@Composable
private fun DayNumber(day: ShkMonthDay, alpha: Float) {
    val colors = ShkTheme.colors
    val accent = colors.accent.copy(alpha = alpha)
    val fill = iconSizeNextToText(ChosenDaySize)
    val color = when {
        day.isChosen -> colors.textOnAccent
        day.inMonth -> colors.text
        else -> colors.textSecondary
    }
    Box(
        modifier = Modifier
            .size(ringSize())
            .drawBehind {
                if (day.isChosen) drawCircle(accent, radius = fill.toPx() / 2)
                if (day.isToday) {
                    val width = RingWidth.toPx()
                    drawCircle(accent, radius = (size.minDimension - width) / 2, style = Stroke(width))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        ShkText(
            text = day.day.dayOfMonth.toString(),
            modifier = Modifier.clearAndSetSemantics {},
            color = color.copy(alpha = alpha),
        )
    }
}

/** The dots of [day], at most [MOST_DOTS], and the "+" after them. */
@Composable
private fun DayMarks(day: ShkMonthDay, alpha: Float) {
    val colors = ShkTheme.colors
    val dots = day.marks.take(MOST_DOTS).map { colors.mark(it).copy(alpha = alpha) }
    val more = colors.textSecondary.copy(alpha = alpha)
    val side = dotSize()
    Canvas(Modifier.fillMaxWidth().height(side)) {
        val step = side.toPx() + DotGap.toPx()
        val count = dots.size + if (day.hasMore) 1 else 0
        // From the start edge, so mirrored in right-to-left languages.
        val first = -(count - 1) * step / 2
        val towardsEnd = if (layoutDirection == LayoutDirection.Ltr) 1 else -1
        dots.forEachIndexed { index, color ->
            drawCircle(color, radius = side.toPx() / 2, center = center + Offset(towardsEnd * (first + index * step), 0f))
        }
        if (day.hasMore) drawPlus(more, center + Offset(towardsEnd * (first + dots.size * step), 0f), side.toPx())
    }
}

/** A "+" as wide and as tall as a dot, around [center]. */
private fun DrawScope.drawPlus(color: Color, center: Offset, side: Float) {
    val width = PlusWidth.toPx()
    val arm = (side - width) / 2
    drawLine(color, center - Offset(arm, 0f), center + Offset(arm, 0f), width, StrokeCap.Round)
    drawLine(color, center - Offset(0f, arm), center + Offset(0f, arm), width, StrokeCap.Round)
}

/** The line across a day, from side to side but for a gap to the days beside it. */
@Composable
private fun DayLine(alpha: Float) {
    val color = ShkTheme.colors.textSecondary.copy(alpha = alpha)
    Canvas(Modifier.fillMaxWidth().padding(horizontal = ShkSpacing.ExtraSmall).height(LineWidth)) {
        drawRoundRect(color, cornerRadius = CornerRadius(size.height / 2))
    }
}

/** The width of today's ring, around the fill of the chosen day and a gap. It grows with the font size. */
@Composable
private fun ringSize(): Dp = iconSizeNextToText(ChosenDaySize) + (RingWidth + RingGap) * 2

/** The width of a dot under a day. It grows with the font size, up to [LargestDotSize]. */
@Composable
private fun dotSize(): Dp = minOf(iconSizeNextToText(DotSize), LargestDotSize)

/** The language the phone shows, for the names of the weekdays. */
@Composable
private fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

/** How the weekdays are named, the first where it fits. */
private val WeekdayStyles = listOf(TextStyle.SHORT, TextStyle.NARROW)

/** The most dots under one day. */
private const val MOST_DOTS = 3

/** The space above, between and under the parts of a day. */
private val CellPart = 2.dp

/** The fill of the chosen day, at the default font size. It grows as text does, around two digits. */
private val ChosenDaySize = 28.dp

/** The width of today's ring. */
private val RingWidth = 2.dp

/** The gap between the fill of the chosen day and today's ring. */
private val RingGap = 2.dp

/** The width of a dot under a day, at the default font size. */
private val DotSize = 6.dp

/** The most a dot grows to with the font size: three of them and a "+" still fit in 48dp. */
private val LargestDotSize = 8.dp

/** The gap between two dots. */
private val DotGap = 3.dp

/** The width of the strokes of the "+". */
private val PlusWidth = 2.dp

/** The height of the line across a day. */
private val LineWidth = 3.dp
