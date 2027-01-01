package app.shkriuss.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A bottom sheet: a panel that slides up over the screen with a few
 * actions or a short form about what is on it, such as Share, Duplicate
 * and Delete for a note. Use it when the choices need more room than a
 * [ShkMenu] gives them, such as a second line of text, or for a short
 * form. For a question that needs an answer, use a [ShkDialog].
 *
 * Keep it in the screen, and show it with [visible], as a [ShkMenu] is
 * shown with `expanded`. It slides up when [visible] turns true, and
 * slides down when it turns false, however it was closed: a tap on one
 * of its rows that sets [visible] to false, a swipe down, a tap on the
 * dimmed screen above it, Back, or something else the screen's state
 * says (owner decision). A finger that holds the sheet only delays that.
 * A swipe, a tap above it and Back call [onDismissRequest]; set [visible]
 * to false there. If [visible] stays true, or is true again at once, as
 * when the database refuses a Save just then, the sheet slides back up.
 *
 * [title] is optional. TalkBack reads it as a heading. [content] goes
 * under it, one item under the other. Put [ShkListItem]s with `onClick`
 * in it for actions: their text lines up with the title, at the screen
 * margin, and only their pressed state reaches past it. TalkBack reads
 * the handle at its top as "Drag handle", and offers "Dismiss" on it.
 *
 * It opens to the height of its content, up to the whole window, and its
 * content scrolls beyond that, so at font scale 2.0 nothing is cut off.
 * It keeps its content clear of the navigation bar. It is the higher
 * surface colour with a 1dp outline and [ShkShapes.Sheet] corners at the
 * top, with no shadow (ADR 0017, point 5). The bottom sits on the edge of
 * the window, so it has no line. In a wide window it is at most 640dp
 * wide, in the middle, as in Material 3.
 *
 * [snackbarHostState] is optional. While the sheet is open, the
 * snackbars of that state show at its bottom, over its content, inside
 * the margins and clear of the navigation bar and the keyboard, as on a
 * [ShkScreen]. Use it for a sheet that can be tall, such as a form, whose
 * messages would otherwise show under it. Pass it only while [visible]
 * is true, and not to the screen under the sheet then, so that each
 * snackbar shows in one place and TalkBack announces it once.
 *
 * With [roomForSnackbar], a snackbar shows under the content instead of
 * over it, in room that the sheet makes for it: **Undo** never lies over
 * Save, and no snackbar hides a field that is typed in. The sheet grows by
 * that room. When it fills the window already, its content gets less, and
 * scrolls. The room goes with the snackbar. Set it in every sheet that has
 * a [snackbarHostState]. It is off by default only for the sheets that
 * still show a snackbar over their content.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShkBottomSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    snackbarHostState: ShkSnackbarHostState? = null,
    roomForSnackbar: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ShkTheme.colors
    // The sheet opens to the height of its content. A half-open step
    // would hide part of a short list of actions.
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // Material 3's sheet is in its window for as long as it is composed,
    // and leaves at once when it is no longer. So it stays composed after
    // [visible] turns false, until it has slid down.
    var inWindow by remember { mutableStateOf(visible) }
    // True from the start of a slide down until it ends. If [visible]
    // turns true again before then, the slide is cut short and the sheet
    // slides back up.
    var sliding by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            inWindow = true
            if (sliding) {
                sliding = false
                state.show()
            }
        } else if (inWindow) {
            sliding = true
            state.hideAllTheWay()
            sliding = false
            inWindow = false
        }
    }
    // Apart from the effect above, which ends when a finger stops its slide.
    LaunchedEffect(visible) {
        if (visible) state.keepInSight()
    }
    // Material 3 keeps the first function it gets for a swipe that starts
    // on the content, so that one calls the newest [onDismissRequest].
    val askToClose by rememberUpdatedState(onDismissRequest)
    if (!visible && !inWindow) return
    ModalBottomSheet(
        onDismissRequest = { askToClose() },
        modifier = modifier,
        sheetState = state,
        shape = SheetShape,
        containerColor = colors.surfaceHigh,
        contentColor = colors.text,
        tonalElevation = 0.dp,
        // The handle, the outline and the space for the system bars are
        // drawn inside the content, so the outline covers the whole
        // sheet. Material 3 draws its modifier where the sheet would be
        // before it slides up.
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        SheetPanel(
            title = title,
            inWindow = true,
            onHandleDismiss = {
                scope.launch { state.hide() }.invokeOnCompletion { askToClose() }
            },
            snackbarHostState = snackbarHostState,
            roomForSnackbar = roomForSnackbar,
            content = content,
        )
    }
}

/**
 * Slides the sheet down, and tries again when something cuts the slide
 * short: Material 3's own slide up, which starts a moment after the sheet
 * is in its window, or a finger that holds the sheet. Without that, the
 * sheet would stay in its window for good, though its screen closed it.
 */
@OptIn(ExperimentalMaterial3Api::class)
private suspend fun SheetState.hideAllTheWay() {
    while (true) {
        try {
            return hide()
        } catch (_: CancellationException) {
            // Ends here if the sheet is shown again or has left the screen.
            currentCoroutineContext().ensureActive()
            // While a finger holds the sheet, every try fails at once. So there is one for each frame.
            withFrameNanos {}
        }
    }
}

/**
 * Slides the sheet up again when it has stopped and is not open, for as
 * long as its screen shows it. Otherwise it would stay unseen, and its
 * window would take every tap. Material 3 itself slides a sheet up only
 * once in each window. And it gets a sheet wrong whose content or window
 * changes its height in the very frame in which a slide ends: it takes an
 * open sheet for a closed one, which it then puts below the window, or
 * does not say that a swipe has closed it.
 */
@OptIn(ExperimentalMaterial3Api::class)
private suspend fun SheetState.keepInSight() {
    while (true) {
        snapshotFlow { isAnimationRunning || (hasExpandedState && !isVisible) }.first { it }
        snapshotFlow { isAnimationRunning }.first { !it }
        // A frame later, a sheet that a gesture closed is no longer shown, and one that opens has begun to slide.
        withFrameNanos {}
        if (isAnimationRunning || (isVisible && targetValue != SheetValue.Hidden)) continue
        try {
            show()
        } catch (_: CancellationException) {
            // Ends here if the sheet is closed. Otherwise a finger or another slide took over, and is waited for.
            currentCoroutineContext().ensureActive()
        }
    }
}

/**
 * Draws a [ShkBottomSheet] in place, without its window and the dimmed
 * screen, for the Catalog's samples (see [ShkInPlace]). It fills the
 * width it is given.
 */
@ShkInPlace
@Composable
fun ShkBottomSheetInPlace(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ShkTheme.colors
    CompositionLocalProvider(LocalContentColor provides colors.text) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(SheetShape)
                .background(colors.surfaceHigh),
        ) {
            SheetPanel(
                title = title,
                inWindow = false,
                onHandleDismiss = null,
                snackbarHostState = null,
                roomForSnackbar = false,
                content = content,
            )
        }
    }
}

/**
 * Everything on a sheet: its outline, the handle, the title and the
 * content. In its window, the content scrolls and keeps clear of the
 * system bars, and the handle offers TalkBack "Dismiss", which calls
 * [onHandleDismiss]. The snackbars of [snackbarHostState] show over the
 * bottom of the content, which does not move, or with [roomForSnackbar]
 * under it.
 */
@Composable
private fun SheetPanel(
    title: String?,
    inWindow: Boolean,
    onHandleDismiss: (() -> Unit)?,
    snackbarHostState: ShkSnackbarHostState?,
    roomForSnackbar: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val room = remember { SnackbarRoom() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sheetOutline(ShkTheme.colors.outline),
    ) {
        SheetHandle(onDismiss = onHandleDismiss)
        val scroll = if (inWindow) {
            Modifier
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(SheetInsets)
        } else {
            Modifier
        }
        // The weight gives the content the height that the snackbar leaves.
        val aboveRoom = if (roomForSnackbar) {
            Modifier
                .weight(1f, fill = false)
                .consumeWindowInsets(room.bottomInsets(SheetInsets))
        } else {
            Modifier
        }
        Box(Modifier.fillMaxWidth().then(aboveRoom)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(scroll)
                    .screenMargins(),
            ) {
                if (title != null) {
                    ShkText(
                        text = title,
                        style = ShkTextStyle.Title,
                        modifier = Modifier
                            .padding(bottom = ShkSpacing.Small)
                            .semantics { heading() },
                    )
                }
                content()
            }
            if (snackbarHostState != null && !roomForSnackbar) {
                // At the bottom of the part of the sheet that shows, which the content scrolls under, as on a screen.
                ShkSnackbarHost(
                    state = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(SheetInsets)
                        .screenMargins(),
                )
            }
        }
        if (roomForSnackbar) {
            Box(
                modifier = Modifier
                    .goneUnlessShown(room)
                    .windowInsetsPadding(SheetInsets)
                    .screenMargins()
                    .noticedBy(room),
            ) {
                if (snackbarHostState != null) ShkSnackbarHost(snackbarHostState)
            }
        }
    }
}

/** What the content of a sheet and its snackbar keep clear of: the system bars at the bottom and the sides. */
private val SheetInsets: WindowInsets
    @Composable
    get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

/**
 * The room under the content of a sheet, and whether a snackbar is in it.
 * A `Column` measures what has no weight first, so the room is measured
 * before the content, and the content knows of it in the same frame.
 *
 * It asks for the height that the snackbar has, not for whether the host
 * holds one: a snackbar that fades out still needs its room, and between
 * two snackbars the host holds none for a moment.
 */
@Stable
private class SnackbarRoom {
    var isUsed by mutableStateOf(false)

    /** The bottom of [insets] while a snackbar is in the room, which keeps clear of it then in place of the content. */
    @Composable
    fun bottomInsets(insets: WindowInsets): WindowInsets = remember(insets) {
        object : WindowInsets {
            override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
            override fun getTop(density: Density) = 0
            override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
            override fun getBottom(density: Density) = if (isUsed) insets.getBottom(density) else 0
        }
    }
}

/** Tells [room] whether a snackbar is in it. */
private fun Modifier.noticedBy(room: SnackbarRoom): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    room.isUsed = placeable.height > 0
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** Takes no height while no snackbar is in [room], so that the space around one is not there either. */
private fun Modifier.goneUnlessShown(room: SnackbarRoom): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, if (room.isUsed) placeable.height else 0) { placeable.place(0, 0) }
}

/**
 * Pads the sides and the bottom by the screen margin for the width given,
 * as [ShkScreen] does. It reads the width from the constraints rather
 * than with `BoxWithConstraints`, so a sheet drawn in place still answers
 * intrinsic measurements, as in a row of equal heights.
 */
private fun Modifier.screenMargins(): Modifier = layout { measurable, constraints ->
    val margin = if (constraints.hasBoundedWidth) {
        ShkSpacing.screenMargin(constraints.maxWidth.toDp())
    } else {
        ShkSpacing.ScreenMargin
    }.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = -2 * margin, vertical = -margin))
    val width = constraints.constrainWidth(placeable.width + 2 * margin)
    val height = constraints.constrainHeight(placeable.height + margin)
    layout(width, height) { placeable.placeRelative(margin, 0) }
}

/**
 * The 1dp outline of a sheet, along its rounded top and down its sides.
 * The bottom sits on the edge of the window and has no line.
 */
private fun Modifier.sheetOutline(color: Color): Modifier = drawBehind {
    val stroke = PanelOutlineWidth.toPx()
    val half = stroke / 2
    val corner = ShkShapes.SheetCorner.toPx()
    val path = Path().apply {
        moveTo(half, size.height)
        lineTo(half, corner)
        arcTo(Rect(half, half, 2 * corner - half, 2 * corner - half), 180f, 90f, false)
        lineTo(size.width - corner, half)
        arcTo(Rect(size.width - 2 * corner + half, half, size.width - half, 2 * corner - half), 270f, 90f, false)
        lineTo(size.width - half, size.height)
    }
    drawPath(path, color, style = Stroke(width = stroke))
}

/**
 * The handle at the top of a sheet: a short bar in the outline colour, in
 * a strip 48dp tall. In a window, TalkBack reads it as "Drag handle" and
 * offers "Dismiss", which closes the sheet as a swipe down does. In place
 * it is only drawn.
 */
@Composable
private fun SheetHandle(onDismiss: (() -> Unit)?) {
    val label = stringResource(R.string.shk_drag_handle)
    val semantics = if (onDismiss != null) {
        Modifier.semantics {
            contentDescription = label
            dismiss {
                onDismiss()
                true
            }
        }
    } else {
        Modifier.clearAndSetSemantics {}
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(ShkSpacing.MinTouchTarget)
            .then(semantics),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = HandleWidth, height = HandleHeight)
                .clip(ShkShapes.Pill)
                .background(ShkTheme.colors.outline),
        )
    }
}

/** [ShkShapes.Sheet] corners at the top only. The bottom sits on the edge of the window. */
private val SheetShape = RoundedCornerShape(
    topStart = ShkShapes.SheetCorner,
    topEnd = ShkShapes.SheetCorner,
    bottomStart = 0.dp,
    bottomEnd = 0.dp,
)

/** The size of the handle's bar, as in Material 3. */
private val HandleWidth = 32.dp
private val HandleHeight = 4.dp
