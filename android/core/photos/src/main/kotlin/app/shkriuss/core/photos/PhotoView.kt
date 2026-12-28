package app.shkriuss.core.photos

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
import app.shkriuss.core.photos.files.FileState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** The photo that [PhotoView] shows. */
data class ViewedPhoto(
    /** Its `id`. */
    val id: String,
    /** The JPEG's length in bytes. */
    val size: Long,
    /** Whether it can be opened, or null while that is read: it shows no image then. */
    val state: FileState?,
)

/** The words of [PhotoView], which the app gives. */
data class PhotoViewWords(
    /** The title, which TalkBack reads for the photo too: "Photo 2 of 3". */
    val name: String,
    /** **Save a copy**, in the menu. */
    val saveCopy: String,
    /** While the photo is decoded: "Opening the photo". */
    val opening: String,
    /** The read of the photo failed for a moment: "Could not open this photo." */
    val notOpened: String,
    /** The button under [notOpened]: **Try again**. */
    val tryAgain: String,
    /** The database cannot be read: "Could not open your meals." */
    val databaseFailed: String,
    /** The action of TalkBack that makes the photo larger: "Zoom in". */
    val zoomIn: String,
    /** The action of TalkBack that makes it smaller: "Zoom out". */
    val zoomOut: String,
    /** Why the photo cannot be opened, for each [FileState] but [FileState.READY]: "This photo is damaged". */
    val cannotOpen: Map<FileState, String>,
) {
    init {
        require(cannotOpen.keys == FileState.entries.toSet() - FileState.READY) { "Every state that shows no photo needs its words" }
    }
}

/**
 * The photo view (docs/apps/meals/spec.md, "The photo view"): it covers
 * the window, over the form. Its top bar has Back, the photo's name, and a
 * menu with **Save a copy** for a photo that can be opened. Back returns
 * to the form. While the photo is decoded it shows `ShkLoadingState`;
 * when it cannot be opened, the words of its state. A read that did not
 * show the photo calls [onNotShown]: one that met damage marked the photo
 * damaged, so the form reads the states of its photos again, its square
 * says so, and **Save a copy** goes. A read that only failed for a moment
 * says nothing of the photo: it shows [PhotoViewWords.notOpened], with
 * **Try again**. While the state itself cannot be read, as [failed] says,
 * the view shows [PhotoViewWords.databaseFailed].
 *
 * The photo fits the window. Pinch to zoom from 1× to 5×, drag to move it
 * while zoomed, double tap to switch between 1× and 2.5×. TalkBack reads
 * the photo's name, and offers to zoom in and out. The photo is decoded
 * only while [fileKeysUsable] says that the app may use its file keys, and
 * held only while the view shows: it goes when the form closes and when
 * the app locks.
 */
@Composable
fun PhotoView(
    photo: ViewedPhoto,
    words: PhotoViewWords,
    images: PhotoImages,
    fileKeysUsable: Flow<Boolean>,
    /** True while the database cannot be read for the form. */
    failed: Boolean,
    /** False while a copy is being saved: one copy at a time. */
    canCopy: Boolean,
    snackbar: ShkSnackbarHostState?,
    onSaveCopy: () -> Unit,
    onNotShown: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val ready = photo.state == FileState.READY
    // Save a copy is offered only for a photo that can be opened (spec, "Photos that cannot be opened").
    val menu = if (ready) listOf(ShkMenuItem(text = words.saveCopy, onClick = onSaveCopy, enabled = canCopy)) else emptyList()
    ShkScreen(
        topBar = { ShkTopBar(title = words.name, onBack = onBack, menuItems = menu, announceTitle = true) },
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
                fileKeysUsable.first { it }
                val image = images.imageOf(photo.id, photo.size, width, height)
                // A read that met damage marks the photo damaged: the form and this view say so, and Save a copy goes.
                if (image !is PhotoImage.Shown) onNotShown()
                value = image
            }
            val image = decoded
            val why = words.cannotOpen[if (ready) (image as? PhotoImage.CannotOpen)?.state else photo.state]
            when {
                why != null -> ShkErrorState(title = why)
                !ready && failed -> ShkErrorState(title = words.databaseFailed)
                image is PhotoImage.Shown -> ZoomableImage(remember(image) { image.bitmap.asImageBitmap() }, words)
                image == PhotoImage.NotNow -> ShkErrorState(title = words.notOpened, action = ShkStateAction(words.tryAgain) { tries++ })
                else -> ShkLoadingState(text = words.opening)
            }
        }
    }
}

/**
 * The photo, fitted to the space, that zooms from 1× to 5× with a pinch,
 * moves while zoomed with a drag, and switches between 1× and 2.5× with a
 * double tap. It never moves past its edges. TalkBack reads its name and
 * offers to zoom in and out.
 */
@Composable
private fun ZoomableImage(bitmap: ImageBitmap, words: PhotoViewWords) {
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
    Image(
        bitmap = bitmap,
        contentDescription = words.name,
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
                    CustomAccessibilityAction(words.zoomIn) {
                        zoomTo(scale * ZOOM_STEP, centre())
                        true
                    },
                    CustomAccessibilityAction(words.zoomOut) {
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

/** How much one zoom in or out of TalkBack changes the zoom. */
private const val ZOOM_STEP = 1.5f
