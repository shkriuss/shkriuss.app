package app.shkriuss.core.photos

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.roundToIntSize

/**
 * How far a [ZoomableImage] is zoomed, and which part of it shows. The
 * screen remembers it, so that the picture is as it was when it is decoded
 * again, as after the app was away.
 */
class ZoomState {
    /** From 1, where the whole picture fits its place, to 5. */
    var scale: Float by mutableFloatStateOf(MIN_ZOOM)
        private set

    internal var offset by mutableStateOf(Offset.Zero)
        private set

    private var space = IntSize.Zero
    private var image = IntSize.Zero

    /** A picture of [image] pixels shows, or the place that it is fitted into is now of [space]. */
    internal fun fit(image: IntSize = this.image, space: IntSize = this.space) {
        this.image = image
        this.space = space
        offset = limited(offset, scale, space, image)
    }

    /** The point of the picture at [around] stays where it is. */
    internal fun zoomTo(next: Float, around: Offset = centre()) {
        val clamped = next.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val ratio = clamped / scale
        val moved = offset * ratio + (around - centre()) * (1f - ratio)
        scale = clamped
        offset = limited(moved, clamped, space, image)
    }

    internal fun moveBy(pan: Offset) {
        offset = limited(offset + pan, scale, space, image)
    }

    internal fun doubleTap(at: Offset) = zoomTo(if (scale > MIN_ZOOM) MIN_ZOOM else DOUBLE_TAP_ZOOM, at)

    private fun centre() = Offset(space.width / 2f, space.height / 2f)
}

/**
 * A picture, fitted to the space, that zooms from 1× to 5× with a pinch,
 * moves while zoomed with a drag, and switches between 1× and 2.5× with a
 * double tap. It never moves past its edges. TalkBack reads [name], and
 * offers to zoom in and out in the words [zoomIn] and [zoomOut].
 *
 * Zoomed, it is drawn larger than its place: clip the place, or it covers
 * what is beside it.
 */
@Composable
fun ZoomableImage(
    picture: Painter,
    name: String,
    zoomIn: String,
    zoomOut: String,
    modifier: Modifier = Modifier,
    zoom: ZoomState = remember { ZoomState() },
) {
    SideEffect { zoom.fit(image = picture.intrinsicSize.roundToIntSize()) }
    Image(
        painter = picture,
        contentDescription = name,
        contentScale = ContentScale.Fit,
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { zoom.fit(space = it) }
            .pointerInput(zoom) {
                detectTransformGestures { centroid, pan, change, _ ->
                    zoom.zoomTo(zoom.scale * change, centroid)
                    zoom.moveBy(pan)
                }
            }
            .pointerInput(zoom) { detectTapGestures(onDoubleTap = zoom::doubleTap) }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(zoomIn) { zoom.zoomTo(zoom.scale * ZOOM_STEP).let { true } },
                    CustomAccessibilityAction(zoomOut) { zoom.zoomTo(zoom.scale / ZOOM_STEP).let { true } },
                )
            }
            .graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offset.x
                translationY = zoom.offset.y
            },
    )
}

/**
 * [offset] kept so that a picture of [image] pixels, fitted into a space of
 * [space] and zoomed by [scale], never moves past its edges: it moves only
 * as far as it is larger than the space, each way, and not at all where it
 * is smaller.
 */
internal fun limited(offset: Offset, scale: Float, space: IntSize, image: IntSize): Offset {
    if (image.width <= 0 || image.height <= 0) return Offset.Zero
    val fit = minOf(space.width.toFloat() / image.width, space.height.toFloat() / image.height)
    val reachX = ((image.width * fit * scale - space.width) / 2f).coerceAtLeast(0f)
    val reachY = ((image.height * fit * scale - space.height) / 2f).coerceAtLeast(0f)
    return Offset(offset.x.coerceIn(-reachX, reachX), offset.y.coerceIn(-reachY, reachY))
}

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

/** How much one zoom in or out of TalkBack changes the zoom. */
private const val ZOOM_STEP = 1.5f
