package app.shkriuss.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The eight colours of a mark: a small round dot that shows at a glance
 * which group a thing belongs to, such as the calendar of an event. The
 * values, one for each theme, are fixed (ADR 0060), and each is at least
 * 3:1 on every background.
 *
 * A mark is never text, and never the only sign: say in words what it
 * stands for. TalkBack reads nothing for it.
 */
enum class ShkMark {
    Teal,
    Blue,
    Purple,
    Pink,
    Red,
    Orange,
    Green,
    Grey,
}

/**
 * The dot of [mark] at the start of a row, before its text. It grows with
 * the font size, as an icon next to text does, and dims with the row by
 * [alpha].
 */
@Composable
internal fun RowMark(mark: ShkMark, alpha: Float) {
    val color = ShkTheme.colors.mark(mark).copy(alpha = alpha)
    Canvas(Modifier.size(iconSizeNextToText(RowMarkSize))) { drawCircle(color) }
}

/** The width of the dot at the start of a row, at the default font size. */
private val RowMarkSize = 12.dp
