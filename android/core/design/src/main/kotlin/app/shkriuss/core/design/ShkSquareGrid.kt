package app.shkriuss.core.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Many pictures as a grid of squares that scrolls, such as the photos of
 * Photos. Each is a [ShkSquare], added with `items`. A row holds as many
 * squares of at least [minSquareSize] as fit, [spacing] apart, and they
 * share the width that is left. Only the rows that show are composed, so
 * the grid may hold a hundred thousand of them.
 *
 * Give each square a `key`, such as the photo's `id`. Without one, a finger
 * that is down while a photo comes in or goes opens or chooses another
 * photo than the one it touched.
 *
 * What is as wide as the grid is added with [shkGridRow]: a
 * [ShkSquareGridHeading] above the squares of a day, or a line of text
 * above them all.
 *
 * The squares reach 8dp past the edges of the space the grid is given, as
 * the touch targets of rows do. So three squares of 112dp fit side by side
 * on a phone 360dp wide. The content of a [shkGridRow] stays at the edges,
 * where all other text on the screen starts.
 */
@Composable
fun ShkSquareGrid(
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    minSquareSize: Dp = MinSquareSize,
    spacing: Dp = SquareSpacing,
    content: LazyGridScope.() -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSquareSize),
        modifier = modifier.fillMaxWidth().reachPastEdges(RowReach),
        state = state,
        verticalArrangement = Arrangement.spacedBy(spacing),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/**
 * A row of a [ShkSquareGrid] that is as wide as the grid, such as the
 * heading of a day. [key] is unique in the grid, as that of a square is.
 */
fun LazyGridScope.shkGridRow(key: Any, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = GridRow) {
        Box(Modifier.padding(horizontal = RowReach)) { content() }
    }
}

/**
 * The heading above the squares of a group, such as a day. It looks as a
 * [ShkSectionHeader] does, and TalkBack reads it as a heading.
 *
 * While squares are being chosen, pass [allChosen]: whether all of the
 * group are. Then a check is at the end of the heading, 48dp wide, and a
 * tap on it calls [onChooseAll], which chooses the whole group or leaves
 * it out. TalkBack reads the check as an item of its own: [allDescription],
 * such as "All of 24 December", and "chosen" or "not chosen". The heading
 * keeps its size when the check comes and goes, so no square moves.
 */
@Composable
fun ShkSquareGridHeading(
    text: String,
    allDescription: String,
    onChooseAll: () -> Unit,
    modifier: Modifier = Modifier,
    allChosen: Boolean? = null,
) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        ShkSectionHeader(text, Modifier.weight(1f))
        // The room of the check stays without it, so the text wraps the same and the heading is as tall.
        Box(Modifier.width(ShkSpacing.MinTouchTarget - RowReach).fillMaxHeight()) {
            if (allChosen != null) CheckOfGroup(allChosen, allDescription, onChooseAll) else Spacer(Modifier.aroundMark().height(SquareMarkSize))
        }
    }
}

/**
 * The check of a [ShkSquareGridHeading]. It is as tall as the heading, and
 * ends where the squares do. Its mark is beside the text, and ends where
 * text does.
 */
@Composable
private fun BoxScope.CheckOfGroup(allChosen: Boolean, description: String, onChooseAll: () -> Unit) {
    val state = stringResource(if (allChosen) R.string.shk_chosen else R.string.shk_not_chosen)
    Box(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .reachPast(start = 0.dp, end = RowReach)
            .fillMaxSize()
            .clip(ShkShapes.Field)
            .toggleable(value = allChosen, role = Role.Checkbox, onValueChange = { onChooseAll() })
            .semantics {
                contentDescription = description
                stateDescription = state
            }
            .aroundMark()
            .padding(end = RowReach),
        contentAlignment = Alignment.CenterEnd,
    ) {
        ChoiceMark(allChosen)
    }
}

/** The space above and below the mark of a heading, as a [ShkSectionHeader] has it around its text. */
private fun Modifier.aroundMark(): Modifier = padding(top = ShkSpacing.ExtraLarge, bottom = ShkSpacing.Small)

/**
 * One square of a [ShkSquareGrid]: a picture, such as the thumbnail of a
 * photo or the newest photo of an album.
 *
 * [image] fills the square and is cut to it. While there is none, the
 * square is filled with a quiet colour, and [icon] stands in its middle,
 * if there is one: for a picture that is still on its way pass none, and
 * for one that cannot be shown an icon that says so. [sign] is a small
 * icon in the bottom end corner, such as the one of a video, on a disc of
 * its own, so that it stands out from every picture.
 *
 * [title] and [line] are optional, under the square: a name, and a second
 * line such as "214 photos". Both wrap, so nothing is cut off. A square
 * with words has round corners.
 *
 * A tap calls [onClick]. With [onChoose], a long press chooses the square,
 * and the phone shakes a little, as Android does for every long press.
 * While squares are being chosen, pass [chosen], for each square whether
 * it is. Then each has a mark in its top start corner, a ring or a check,
 * and a chosen one a frame too, so that the choice does not rely on colour
 * alone. A tap then calls [onChoose], which chooses the square or leaves
 * it out.
 *
 * TalkBack reads the square as one button with the words [spoken], and not
 * its title, its line or its icons: say all of it there, such as "Video,
 * 24 December 2026, 14:05". It offers "Choose" and then [actions], such as
 * those of a menu. While squares are being chosen it reads "chosen" or
 * "not chosen" too, and offers no action but the tap.
 *
 * With a keyboard, a ring shows which square has the focus: on a dark or a
 * light picture Material 3's light layer alone can hardly be seen.
 */
@Composable
fun ShkSquare(
    spoken: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    image: Painter? = null,
    icon: Painter? = null,
    sign: Painter? = null,
    title: String? = null,
    line: String? = null,
    onChoose: (() -> Unit)? = null,
    chosen: Boolean? = null,
    actions: List<CustomAccessibilityAction> = emptyList(),
) {
    val shape = if (title != null || line != null) ShkShapes.Field else RectangleShape
    val presses = remember { MutableInteractionSource() }
    val isFocused by presses.collectIsFocusedAsState()
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .squareAction(spoken, onClick, onChoose, chosen, actions, presses),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Picture(image, icon, if (chosen == true) Modifier.chosenFrame(shape) else Modifier.clip(shape))
            if (isFocused) Box(Modifier.matchParentSize().focusRing(shape))
            if (sign != null) CornerSign(sign, Modifier.align(Alignment.BottomEnd).padding(ShkSpacing.ExtraSmall))
            if (chosen != null) ChoiceMark(chosen, Modifier.align(Alignment.TopStart).padding(ShkSpacing.ExtraSmall))
        }
        if (title != null || line != null) SquareWords(title, line)
    }
}

/** What a tap and a long press on a [ShkSquare] do, and all that TalkBack hears of it. */
@Composable
private fun Modifier.squareAction(
    spoken: String,
    onClick: () -> Unit,
    onChoose: (() -> Unit)?,
    chosen: Boolean?,
    actions: List<CustomAccessibilityAction>,
    presses: MutableInteractionSource,
): Modifier {
    val choose = stringResource(R.string.shk_choose)
    val leaveOut = stringResource(R.string.shk_leave_out)
    val state = stringResource(if (chosen == true) R.string.shk_chosen else R.string.shk_not_chosen)
    if (chosen != null && onChoose != null) {
        return this
            .combinedClickable(presses, LocalIndication.current, role = Role.Button, onClickLabel = if (chosen) leaveOut else choose, onClick = onChoose)
            .semantics {
                contentDescription = spoken
                stateDescription = state
            }
    }
    val chooseAction = onChoose?.let { CustomAccessibilityAction(choose) { it().let { true } } }
    val offered = listOfNotNull(chooseAction) + actions
    return this
        .combinedClickable(
            interactionSource = presses,
            indication = LocalIndication.current,
            role = Role.Button,
            onLongClickLabel = choose.takeIf { onChoose != null },
            onLongClick = onChoose,
            onClick = onClick,
        )
        .semantics {
            contentDescription = spoken
            if (offered.isNotEmpty()) customActions = offered
        }
}

/** The picture of a [ShkSquare], or the quiet colour and the icon in its place. */
@Composable
private fun BoxScope.Picture(image: Painter?, icon: Painter?, modifier: Modifier) {
    val colors = ShkTheme.colors
    Box(modifier.matchParentSize(), contentAlignment = Alignment.Center) {
        if (image != null) {
            Image(image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.fillMaxSize().background(colors.surfaceHigh))
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(SquareIconSize), tint = colors.textSecondary)
        }
    }
}

/** The frame of a chosen square: a line in the accent colour along its edge, and the picture smaller inside it. */
@Composable
private fun Modifier.chosenFrame(shape: Shape): Modifier =
    border(ChosenFrameWidth, ShkTheme.colors.accent, shape).padding(ShkSpacing.Small).clip(ShkShapes.Field)

/** The ring of a square that has the focus of a keyboard: a line in the text's colour along its edge, with a rim inside it against the picture. */
@Composable
private fun Modifier.focusRing(shape: Shape): Modifier {
    val colors = ShkTheme.colors
    return border(FocusRingWidth, colors.text, shape).border(FocusRingWidth + MarkRim, colors.background, shape)
}

/** The words under a [ShkSquare]. TalkBack reads the words of the square in their place. */
@Composable
private fun SquareWords(title: String?, line: String?) {
    Column(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {}
            .padding(start = ShkSpacing.ExtraSmall, end = ShkSpacing.ExtraSmall, top = ShkSpacing.ExtraSmall, bottom = ShkSpacing.Small),
    ) {
        if (title != null) ShkText(text = title, style = ShkTextStyle.Subtitle)
        if (line != null) ShkText(text = line, style = ShkTextStyle.Caption, color = ShkTheme.colors.textSecondary)
    }
}

/** A small icon on a disc in the background's colour, so that it can be seen on every picture. */
@Composable
private fun CornerSign(icon: Painter, modifier: Modifier) {
    val colors = ShkTheme.colors
    Box(modifier.size(SquareMarkSize).background(colors.background, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(SquareSignSize), tint = colors.text)
    }
}

/**
 * Whether something is chosen: a check on a disc in the accent colour, or
 * an empty ring. Both have a disc in the background's colour behind them,
 * so that they can be seen on every picture.
 */
@Composable
private fun ChoiceMark(chosen: Boolean, modifier: Modifier = Modifier) {
    val colors = ShkTheme.colors
    val disc = modifier.size(SquareMarkSize).background(colors.background, CircleShape).padding(MarkRim)
    if (!chosen) {
        Box(disc.border(MarkRim, colors.textSecondary, CircleShape))
        return
    }
    Box(disc.background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
        Icon(
            painter = painterResource(R.drawable.shk_icon_check),
            contentDescription = null,
            modifier = Modifier.size(SquareSignSize),
            tint = colors.textOnAccent,
        )
    }
}

/** The smallest square of a grid, unless the app says another. Three fit on a phone 360dp wide. */
private val MinSquareSize = 112.dp

/** The space between two squares, unless the app says another. */
private val SquareSpacing = 2.dp

/** The size of the mark and of the disc of the sign of a square. They have no text beside them, so they keep it. */
private val SquareMarkSize = 24.dp

/** The size of the sign, and of the check in the mark. */
private val SquareSignSize = 16.dp

/** The size of the icon in place of a picture. */
private val SquareIconSize = 32.dp

/** The width of the ring of a mark, of the rim around it, and of the one inside the ring of the focus. */
private val MarkRim = 2.dp

/** The width of the line around a chosen square. */
private val ChosenFrameWidth = 3.dp

/** The width of the line around a square that has the focus. */
private val FocusRingWidth = 3.dp

/** What the rows of a grid have in common, so that it uses their layout again only for each other. */
private object GridRow
