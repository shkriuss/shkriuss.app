package app.shkriuss.feature.meals.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkLoadingState
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkStateAction
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.meals.FormPhoto
import app.shkriuss.feature.meals.PhotoImage
import app.shkriuss.feature.meals.PhotoState
import app.shkriuss.feature.meals.R
import kotlinx.coroutines.flow.first

/**
 * The photo view (docs/apps/meals/spec.md, "The photo view"): it covers
 * the window, over the form. Its top bar has Back, "Photo 2 of 3", and a
 * menu with **Save a copy** for a photo that can be opened. Back returns
 * to the form. While the photo is decoded it shows `ShkLoadingState`;
 * when it cannot be opened, the words of its state. A read that met damage
 * marks the photo damaged, so the form reads the states of its photos
 * again: its square says so, and **Save a copy** goes. A read that only
 * failed for a moment says nothing of the photo: "Could not open this
 * photo.", with **Try again**. While the state itself cannot be read, as
 * [failed] says, the view shows "Could not open your meals."
 *
 * The photo fits the window. Pinch to zoom from 1× to 5×, drag to move it
 * while zoomed, double tap to switch between 1× and 2.5×, as Notes' image
 * view. TalkBack reads "Photo 2 of 3", and offers "Zoom in" and "Zoom
 * out". The decoded photo is held only while the view shows: it goes
 * when the form closes and when Meals locks.
 */
@Composable
internal fun PhotoView(
    photo: FormPhoto,
    index: Int,
    count: Int,
    /** True while the database cannot be read for the form. */
    failed: Boolean,
    models: MealsModels,
    actions: PhotoActions,
    canCopy: Boolean,
    snackbar: ShkSnackbarHostState?,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val format = rememberMealsFormat()
    val name = format.photoOf(index, count)
    val ready = photo.state == PhotoState.READY
    // Save a copy is offered only for a photo that can be opened (spec, "Photos that cannot be opened").
    val menu = if (ready) {
        listOf(ShkMenuItem(text = stringResource(R.string.meals_save_copy), onClick = { actions.saveCopy(photo) }, enabled = canCopy))
    } else {
        emptyList()
    }
    ShkScreen(
        topBar = { ShkTopBar(title = name, onBack = onBack, menuItems = menu, announceTitle = true) },
        snackbarHostState = snackbar,
    ) {
        // Zoomed, the photo is drawn larger than its place: it stays under the top bar.
        BoxWithConstraints(Modifier.weight(1f).clipToBounds()) {
            val width = with(LocalDensity.current) { maxWidth.roundToPx() }
            val height = with(LocalDensity.current) { maxHeight.roundToPx() }
            var tries by remember { mutableIntStateOf(0) }
            // Null until the photo is decoded, or could not be.
            val decoded by produceState<PhotoImage?>(null, photo.id, ready, width, height, tries) {
                value = null
                if (!ready) return@produceState
                models.fileKeysUsable.first { it }
                val image = models.reader.imageOf(photo.id, photo.size, width, height)
                // A read that met damage marks the photo damaged: the form and this view say so, and Save a copy goes.
                if (image !is PhotoImage.Shown) models.form.checkPhotosAgain()
                value = image
            }
            val image = decoded
            val words = photoStateText(if (ready) (image as? PhotoImage.CannotOpen)?.state else photo.state)
            when {
                words != null -> ShkErrorState(title = words)
                !ready && failed -> ShkErrorState(title = stringResource(R.string.meals_could_not_open))
                image is PhotoImage.Shown -> ZoomableImage(remember(image) { image.bitmap.asImageBitmap() }, name)
                image == PhotoImage.NotNow -> ShkErrorState(
                    title = stringResource(R.string.meals_photo_not_opened),
                    action = ShkStateAction(stringResource(R.string.meals_try_again)) { tries++ },
                )
                else -> ShkLoadingState(text = stringResource(R.string.meals_opening_photo))
            }
        }
    }
}

/**
 * The photo, fitted to the space, that zooms from 1× to 5× with a pinch,
 * moves while zoomed with a drag, and switches between 1× and 2.5× with a
 * double tap. It never moves past its edges. TalkBack reads [name] and
 * offers "Zoom in" and "Zoom out".
 */
@Composable
private fun ZoomableImage(bitmap: ImageBitmap, name: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var space by remember { mutableStateOf(IntSize.Zero) }
    val image = IntSize(bitmap.width, bitmap.height)
    val centre = { Offset(space.width / 2f, space.height / 2f) }
    val zoomTo = { next: Float, around: Offset ->
        val clamped = next.coerceIn(MIN_ZOOM, MAX_ZOOM)
        // The point of the photo under the fingers stays under them.
        val ratio = clamped / scale
        val moved = offset * ratio + (around - centre()) * (1f - ratio)
        scale = clamped
        offset = limited(moved, clamped, space, image)
    }
    val zoomIn = stringResource(R.string.meals_zoom_in)
    val zoomOut = stringResource(R.string.meals_zoom_out)
    Image(
        bitmap = bitmap,
        contentDescription = name,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { space = it }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    zoomTo(scale * zoom, centroid)
                    offset = limited(offset + pan, scale, space, image)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { at -> zoomTo(if (scale > MIN_ZOOM) MIN_ZOOM else DOUBLE_TAP_ZOOM, at) })
            }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(zoomIn) {
                        zoomTo(scale * ZOOM_STEP, centre())
                        true
                    },
                    CustomAccessibilityAction(zoomOut) {
                        zoomTo(scale / ZOOM_STEP, centre())
                        true
                    },
                )
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}

/**
 * [offset] kept so that a photo of [image] pixels, fitted into a space of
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

/** How much "Zoom in" and "Zoom out" of TalkBack change the zoom. */
private const val ZOOM_STEP = 1.5f
