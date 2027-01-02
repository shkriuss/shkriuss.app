package app.shkriuss.feature.photos.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.shkGridRow
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.SquareLook

/** What the square of the photo [id] shows while it is on the screen: nothing until that is known. */
@Composable
internal fun lookOf(id: String, size: Long, mimeType: String, models: PhotosModels): State<SquareLook> =
    produceState(SquareLook(), id) { models.looks.of(id, size, mimeType).collect { value = it } }

/** The thumbnail of a square, or null while there is none. */
@Composable
internal fun SquareLook.painter(): Painter? = remember(image) { image?.let { BitmapPainter(it.asImageBitmap()) } }

/** What stands in a square without a thumbnail: a crossed picture for a photo that cannot be opened, a picture for one that gives none, and nothing while one may come. */
@Composable
internal fun SquareLook.icon(): Painter? = when {
    image != null -> null
    state != null && state != FileState.READY -> painterResource(R.drawable.photos_icon_cannot_open)
    hasNoImage -> painterResource(R.drawable.photos_icon_photos)
    else -> null
}

/** The small sign of a video on its square. */
@Composable
internal fun signOf(isVideo: Boolean): Painter? = if (isVideo) painterResource(R.drawable.photos_icon_play) else null

/** **Choose all**, in the menu while photos are chosen. */
@Composable
internal fun chooseAll(onClick: () -> Unit): ShkMenuItem = ShkMenuItem(text = stringResource(R.string.photos_choose_all), onClick = onClick)

/** Room under the last squares of a grid, so they can scroll clear of the floating button. */
internal fun LazyGridScope.roomForButton(height: Dp) = shkGridRow(key = ROOM_FOR_BUTTON) { Spacer(Modifier.height(height)) }

/** True in a window under 480dp high, such as a phone held sideways. */
@Composable
internal fun isLowWindow(): Boolean = shareOfWindow(1f) < 480.dp

/** [share] of the height of the window. */
@Composable
internal fun shareOfWindow(share: Float): Dp = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * share).toDp() }

/** The screen stays on while this shows, for work that can take minutes (docs/architecture/large-files.md, "Long work"). */
@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** The key of the room under the last squares. No photo has it as its `id`. */
private const val ROOM_FOR_BUTTON = "room-for-button"
