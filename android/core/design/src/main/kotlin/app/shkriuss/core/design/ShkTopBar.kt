package app.shkriuss.core.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/**
 * The bar at the top of a screen: the screen's title, a Back button when
 * the screen was opened from another one, and up to three actions for the
 * whole screen, such as search. Give every screen one, through the
 * `topBar` of [ShkScreen], which keeps it clear of the status bar and
 * keeps it in place while the content scrolls.
 *
 * [title] is in the headline style, and TalkBack reads it as a heading.
 * Long titles wrap, so nothing is cut off at large font sizes; the bar
 * grows taller, up to two fifths of the window's height. A title longer
 * than that, such as a file's name of 255 letters at a large font size,
 * scrolls in its place, so the screen under it keeps the rest of the
 * window. TalkBack reads it whole. Pass [onBack] for the Back button, which TalkBack reads as
 * "Back". Each of [actions] is an icon button that TalkBack reads by its
 * label. Use at most three; an action that needs words belongs in the
 * content as a button. Actions needed now and then go in [menuItems]: they
 * add a "More options" button after the actions, which opens them in a
 * [ShkMenu]. Every button's touch target is 48dp.
 *
 * With [announceTitle], TalkBack says the title each time it changes
 * while the bar shows, such as the month of a screen that moves from
 * month to month: the title is a polite live region. It says nothing more
 * when the screen first shows. Use it only for a title that changes in
 * answer to the user.
 *
 * With [onCancel], a button with a cross takes the place of Back, which
 * TalkBack reads as "Cancel". Use it while the user chooses several rows
 * of a list: the title says "3 chosen", [announceTitle] is on, and the
 * actions are for what is chosen. Cancel ends the choosing, and so must the
 * system Back.
 *
 * The bar is at least 64dp tall and has no fill of its own: it is part of
 * the screen. The title starts at the screen margin, where the content
 * under it starts, and the icons of the Back button and the last action
 * sit on the margins. Only their touch targets reach past them, as those
 * of rows do.
 */
@Composable
fun ShkTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: List<ShkTopBarAction> = emptyList(),
    menuItems: List<ShkMenuItem> = emptyList(),
    announceTitle: Boolean = false,
    onCancel: (() -> Unit)? = null,
) {
    val buttonAtStart = onCancel != null || onBack != null
    val buttonsAtEnd = actions.isNotEmpty() || menuItems.isNotEmpty()
    CompositionLocalProvider(LocalContentColor provides ShkTheme.colors.text) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = TopBarMinHeight)
                .screenMarginLessIconReach(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onCancel != null) {
                ShkIconButton(
                    icon = painterResource(R.drawable.shk_icon_cancel),
                    contentDescription = stringResource(R.string.shk_cancel),
                    onClick = onCancel,
                )
            } else if (onBack != null) {
                ShkIconButton(
                    icon = painterResource(R.drawable.shk_icon_back),
                    contentDescription = stringResource(R.string.shk_back),
                    onClick = onBack,
                )
            }
            // Without a button beside it, the title moves in to the
            // margin. Beside a button it starts where the button's touch
            // target ends, 12dp from its icon.
            TopBarTitle(
                title,
                announceTitle,
                Modifier
                    .weight(1f)
                    .padding(
                        start = if (buttonAtStart) 0.dp else IconReach,
                        end = if (buttonsAtEnd) 0.dp else IconReach,
                    ),
            )
            actions.forEach { action ->
                ShkIconButton(
                    icon = action.icon,
                    contentDescription = action.label,
                    onClick = action.onClick,
                    enabled = action.enabled,
                )
            }
            if (menuItems.isNotEmpty()) MoreOptions(menuItems)
        }
    }
}

/**
 * The title of a top bar, in the headline style, which TalkBack reads as a
 * heading, and with [announce] as a polite live region. It wraps. Only a
 * title taller than [TITLE_SHARE] of the window's height scrolls, in a place of that height: a title that fits is
 * no scrolling container, so a screen has one only where it needs it.
 */
@Composable
private fun TopBarTitle(title: String, announce: Boolean, modifier: Modifier) {
    val density = LocalDensity.current
    val mostHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() } * TITLE_SHARE
    // The text's own layout gives its whole height, scrolling or not: so the choice holds once made, until the title,
    // the window or the font size changes.
    var tooTall by remember(title) { mutableStateOf(false) }
    val scrolls = if (tooTall) Modifier.heightIn(max = mostHeight).verticalScroll(rememberScrollState()) else Modifier
    Text(
        text = title,
        modifier = modifier
            .then(scrolls)
            .padding(vertical = ShkSpacing.Medium)
            .semantics {
                heading()
                if (announce) liveRegion = LiveRegionMode.Polite
            },
        style = ShkTextStyle.Headline.textStyle,
        onTextLayout = { layout ->
            tooTall = with(density) { layout.multiParagraph.height.toDp() } + ShkSpacing.Medium * 2 > mostHeight
        },
    )
}

/**
 * The "More options" button at the end of a top bar, and the menu it
 * opens over itself. Whether the menu is open is state of the bar alone.
 */
@Composable
private fun MoreOptions(items: List<ShkMenuItem>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ShkIconButton(
            icon = painterResource(R.drawable.shk_icon_more),
            contentDescription = stringResource(R.string.shk_more_options),
            onClick = { expanded = true },
        )
        ShkMenu(expanded = expanded, onDismissRequest = { expanded = false }, items = items)
    }
}

/**
 * Pads both sides by the screen margin for the width given, as
 * [ShkScreen] does, less [IconReach], so the icons of the buttons sit on
 * the margins. It reads the width from the constraints rather than with
 * `BoxWithConstraints`, so the bar still answers intrinsic measurements,
 * as in a row of equal heights.
 */
private fun Modifier.screenMarginLessIconReach(): Modifier = layout { measurable, constraints ->
    val margin = if (constraints.hasBoundedWidth) {
        ShkSpacing.screenMargin(constraints.maxWidth.toDp())
    } else {
        ShkSpacing.ScreenMargin
    }
    val padding = (margin - IconReach).roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = -2 * padding))
    val width = constraints.constrainWidth(placeable.width + 2 * padding)
    layout(width, placeable.height) { placeable.placeRelative(padding, 0) }
}

/**
 * An action at the end of a [ShkTopBar]: its icon, the words TalkBack
 * reads for it, and what a tap does. They come as one value, so an action
 * can never be shown without its label (as with [ShkStateAction]).
 */
class ShkTopBarAction(
    /** The icon, a vector drawable on the 24dp grid. It keeps its size at every font size. */
    val icon: Painter,
    /** What TalkBack reads, saying what the action does, such as "Search". */
    val label: String,
    /** What a tap does. */
    val onClick: () -> Unit,
    /** False while the action is not possible. The icon dims, and TalkBack reads "disabled". */
    val enabled: Boolean = true,
)

/** The smallest height of a top bar, as in Material 3. */
private val TopBarMinHeight = 64.dp

/** The share of the window's height that a title may take before it scrolls in its place. */
private const val TITLE_SHARE = 0.4f

/**
 * How far the touch target of an icon button reaches past its 24dp icon,
 * on each side. The bar's icons sit on the screen margins, and only their
 * touch targets reach past them.
 */
private val IconReach = (ShkSpacing.MinTouchTarget - 24.dp) / 2
