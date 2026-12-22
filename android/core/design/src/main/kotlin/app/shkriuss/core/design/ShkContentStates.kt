package app.shkriuss.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * What a screen or a list shows when it has nothing in it yet, such as
 * "No notes yet" before the first note, or "No results" after a search.
 * Use it instead of an empty space, so people know the screen works and
 * what to do next. While content is still on its way, use
 * [ShkLoadingState]. When it could not be shown, use [ShkErrorState].
 *
 * [title] says what is missing. [body] is an optional line on what to do
 * about it. [icon] is optional and decorative. Pass [action] for a button
 * that does it, such as "New note". Leave the button out when the screen
 * already has a floating action button for the same action.
 *
 * Turn [announce] on when the state answers something the user just did,
 * such as a search or a filter that found nothing. It is then a status
 * message (WCAG 2.2, success criterion 4.1.3), and TalkBack announces the
 * title and the body politely when it appears. Leave it off when the
 * state is simply what a screen shows when it opens, such as "No notes
 * yet": the user has asked for nothing, so there is nothing to announce
 * (owner decision).
 *
 * It fills the width it is given and centres its content. Give it the
 * whole height of the screen or list, for example with `weight(1f)`, to
 * centre it there too. When its content is taller than that height, as
 * with long words at font scale 2.0 in a short window, it scrolls, so the
 * words and the button can always be reached. TalkBack reads the title
 * and the body as one item, then the button. All text wraps, and the icon
 * grows with the font size.
 */
@Composable
fun ShkEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: Painter? = null,
    action: ShkStateAction? = null,
    announce: Boolean = false,
) {
    StateMessage(
        title = title,
        body = body,
        icon = icon,
        iconColor = ShkTheme.colors.textSecondary,
        announce = announce,
        action = action,
        secondAction = null,
        modifier = modifier,
    )
}

/**
 * What a screen or a list shows while its content is on its way, such as
 * while a backup is read. Use it when loading takes long enough to notice.
 * For a short wait, show nothing; a flash of this is worse.
 *
 * [text] says what is loading, such as "Loading notes". It is required,
 * so TalkBack never says only "in progress": it reads the text and "in
 * progress" as one item. It is a status message (WCAG 2.2, success
 * criterion 4.1.3), so TalkBack also announces it when it appears, after
 * what it is saying.
 *
 * A circle in the accent colour turns above the text. It keeps Material
 * 3's size, 40dp, at every font size; the text grows and wraps. It fills
 * the width it is given and centres its content. Like [ShkEmptyState], it
 * is centred in the height it is given, such as with `weight(1f)`, and
 * scrolls when its content is taller, so its last line can always be
 * reached.
 */
@Composable
fun ShkLoadingState(text: String, modifier: Modifier = Modifier) {
    StateColumn(words = text, modifier = modifier) {
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) {
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                liveRegion = LiveRegionMode.Polite
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Material 3 makes the circle a TalkBack item of its own, read as
            // "in progress" apart from the text. The column above says it
            // instead, with the text, as one item.
            Box(Modifier.clearAndSetSemantics {}) {
                CircularProgressIndicator(color = ShkTheme.colors.accent, trackColor = Color.Transparent)
            }
            Spacer(Modifier.height(ShkSpacing.Large))
            CentredText(text = text, style = ShkTextStyle.Body, color = ShkTheme.colors.textSecondary)
        }
    }
}

/**
 * What a screen or a list shows when its content could not be shown, such
 * as "Could not open the backup". Use it in place of the content. For a
 * problem with one value the user typed, use the error of a
 * [ShkTextField] instead.
 *
 * [title] says what went wrong, in plain words. [body] is an optional line
 * on why, or what to do. Pass [action] for a button that tries again or
 * fixes it, such as "Try again". [secondAction] is for the rare problem
 * with another way out, such as "Start empty": a text button under the
 * first one, which weighs less.
 *
 * It shows the suite's error icon in the error colour, so the state does
 * not rely on the words alone. The icon is decorative. It is a status
 * message (WCAG 2.2, success criterion 4.1.3), so TalkBack announces the
 * title and the body when it appears, after what it is saying. Otherwise
 * it is laid out, read by TalkBack and grows as [ShkEmptyState] does.
 */
@Composable
fun ShkErrorState(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    action: ShkStateAction? = null,
    secondAction: ShkStateAction? = null,
) {
    StateMessage(
        title = title,
        body = body,
        icon = painterResource(R.drawable.shk_icon_error),
        iconColor = ShkTheme.colors.error,
        announce = true,
        action = action,
        secondAction = secondAction,
        modifier = modifier,
    )
}

/**
 * A button of an empty or an error state: the words on it and what a
 * tap does. They come as one value, so a state can never show a button
 * that does nothing, or an action without its words (owner decision).
 */
class ShkStateAction(
    /** The words on the button, such as "New note" or "Try again". */
    val text: String,
    /** What a tap on the button does. */
    val onClick: () -> Unit,
)

/**
 * The layout of the empty and the error state: the icon, the title and
 * the body, centred one under the other, and the buttons under them.
 * TalkBack reads the title and the body as one item. With [announce], it
 * also announces them politely when they appear.
 */
@Composable
private fun StateMessage(
    title: String,
    body: String?,
    icon: Painter?,
    iconColor: Color,
    announce: Boolean,
    action: ShkStateAction?,
    secondAction: ShkStateAction?,
    modifier: Modifier,
) {
    StateColumn(words = title to body, modifier = modifier) {
        StateContent(title, body, icon, iconColor, announce)
        if (action != null) {
            Spacer(Modifier.height(ShkSpacing.Large))
            ShkTonalButton(text = action.text, onClick = action.onClick)
        }
        if (secondAction != null) {
            Spacer(Modifier.height(ShkSpacing.Small))
            ShkTextButton(text = secondAction.text, onClick = secondAction.onClick)
        }
    }
}

/**
 * The column every state is laid out in: the full width, 24dp above and
 * below, its content centred.
 *
 * In a space of a set height, such as `weight(1f)`, it is centred there
 * while it fits, and scrolls when it does not. In a list or a screen that
 * scrolls itself, it takes the height of its content, and that scroll
 * moves it. It holds no layout that measures its space before it
 * composes, so a parent may ask its size before measuring it. [words]
 * are what the state says: when they change, the scroll starts again at
 * the top.
 */
@Composable
private fun StateColumn(words: Any, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    // New words start at their top: a scroll kept from the words before would hide their start.
    val scroll = key(words) { rememberScrollState() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightOfContentWhenUnbounded()
            // The scroll keeps the least height it is given, such as by weight(1f), so the content is centred there while
            // it fits. It is on only while there is something to scroll: otherwise TalkBack and a screen that scrolls
            // around the state would take it for a list of its own.
            .verticalScroll(scroll, enabled = scroll.maxValue > 0)
            .padding(vertical = ShkSpacing.ExtraLarge),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/**
 * In a list or a screen that scrolls itself, the height given has no
 * end, and a scroll inside it cannot be measured. There, this gives what
 * follows the height of its own content, or the least height it is given
 * if that is more, so the state's scroll has nothing to do. Elsewhere it
 * changes nothing.
 */
private fun Modifier.heightOfContentWhenUnbounded(): Modifier = layout { measurable, constraints ->
    val bounded = if (constraints.hasBoundedHeight) {
        constraints
    } else {
        constraints.copy(maxHeight = maxOf(constraints.minHeight, measurable.maxIntrinsicHeight(constraints.maxWidth)))
    }
    val placeable = measurable.measure(bounded)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** The icon, the title and the body of a [StateMessage], one under the other. */
@Composable
private fun StateContent(title: String, body: String?, icon: Painter?, iconColor: Color, announce: Boolean) {
    val colors = ShkTheme.colors
    if (icon != null) {
        Icon(
            painter = icon,
            contentDescription = null,
            modifier = Modifier.size(iconSizeNextToText(StateIconSize)),
            tint = iconColor,
        )
        Spacer(Modifier.height(ShkSpacing.Large))
    }
    Column(
        modifier = Modifier.semantics(mergeDescendants = true) {
            if (announce) liveRegion = LiveRegionMode.Polite
        },
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CentredText(text = title, style = ShkTextStyle.Title, color = colors.text)
        if (body != null) {
            CentredText(text = body, style = ShkTextStyle.Body, color = colors.textSecondary)
        }
    }
}

/**
 * Text centred line by line, for the states above. [ShkText] keeps text
 * at the start, as every other screen does.
 */
@Composable
private fun CentredText(text: String, style: ShkTextStyle, color: Color) {
    Text(
        text = text,
        color = color,
        style = style.textStyle,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The size of the icon above the title of an empty or an error state, at
 * the default font size. It is larger than an icon in a control, because
 * it stands for the whole screen. It grows with the font size, as an icon
 * next to text does.
 */
private val StateIconSize = 48.dp
