package app.shkriuss.core.photos

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkIconButton
import app.shkriuss.core.design.ShkProgressCircle
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkShapes
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.photos.files.FileState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** The words of [PhotosSection], which the app gives. */
class PhotosSectionWords(
    /** The heading: "Photos". */
    val heading: String,
    /** The button **Take a photo**. */
    val takePhoto: String,
    /** The button **Choose photos**. */
    val choosePhotos: String,
    /** While a photo is being made: "Adding a photo". */
    val adding: String,
    /** After Android stopped the app, with the app's name: "… was stopped, so the new photos were not kept. Add them again." */
    val lost: String,
    /** What a tap on a photo does, for TalkBack: "Open". */
    val open: String,
    /** Why a photo cannot be opened, for each [FileState] but [FileState.READY]: "This photo is damaged". */
    val cannotOpen: Map<FileState, String>,
    /** The name of the photo at [index], from 0, of [count]: "Photo 1 of 2". */
    val name: (index: Int, count: Int) -> String,
    /** The button **Remove** of the photo at [index], from 0, for TalkBack: "Remove photo 1". */
    val remove: (index: Int) -> String,
    /** A name and why the photo cannot be opened, for TalkBack: "Photo 1 of 2, This photo is damaged". */
    val nameAndWhy: (name: String, why: String) -> String,
) {
    init {
        require(cannotOpen.keys == FileState.entries.toSet() - FileState.READY) { "Every state that shows no photo needs its words" }
    }
}

/**
 * The section **Photos** of a form (docs/apps/meals/spec.md, "The meal
 * form", point 4): a heading, then the photos as squares of 96dp in rows
 * that wrap, each with **Remove** at its corner, and a square with a
 * progress circle for a photo being made. Then **Take a photo** and
 * **Choose photos** while the owner takes more, both off unless
 * [canAdd], and "Adding a photo", which TalkBack announces.
 *
 * A photo is decoded only while [fileKeysUsable] says that the app may use
 * its file keys. A read that met damage calls [onNotShown], so that the
 * form reads the states of its photos again, and its square says so.
 */
@Composable
fun PhotosSection(
    photos: FormPhotos,
    canAdd: Boolean,
    words: PhotosSectionWords,
    images: PhotoImages,
    fileKeysUsable: Flow<Boolean>,
    actions: PhotoActions,
    onOpen: (photoId: String) -> Unit,
    onRemove: (photoId: String) -> Unit,
    onNotShown: () -> Unit,
) {
    ShkSectionHeader(words.heading)
    if (photos.photos.isNotEmpty() || photos.isMaking) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            photos.photos.forEachIndexed { index, photo ->
                key(photo.id) {
                    PhotoSquare(
                        photo = photo,
                        name = words.name(index, photos.photos.size),
                        remove = words.remove(index),
                        words = words,
                        images = images,
                        fileKeysUsable = fileKeysUsable,
                        onOpen = { onOpen(photo.id) },
                        onRemove = { onRemove(photo.id) },
                        onNotShown = onNotShown,
                    )
                }
            }
            if (photos.isMaking) MakingSquare(words.adding)
        }
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    if (photos.areLost) {
        ShkText(
            text = words.lost,
            color = ShkTheme.colors.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    if (photos.freePlaces > 0) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            ShkTextButton(text = words.takePhoto, onClick = actions.takePhoto, enabled = canAdd)
            ShkTextButton(text = words.choosePhotos, onClick = actions.choosePhotos, enabled = canAdd)
        }
    }
    if (photos.isMaking) {
        Spacer(Modifier.height(ShkSpacing.Small))
        ShkText(
            text = words.adding,
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * One photo of the form: a square of 96dp with the photo cut to fill it,
 * or empty while it is read or when it cannot be shown, and then its words
 * under it. A tap opens the photo view. **Remove**, a 48dp button at its
 * corner, takes it out of the form.
 *
 * TalkBack reads it as one item, [name], with its words when it cannot be
 * shown, and offers "Open". The button reads [remove].
 */
@Composable
private fun PhotoSquare(
    photo: FormPhoto,
    name: String,
    remove: String,
    words: PhotosSectionWords,
    images: PhotoImages,
    fileKeysUsable: Flow<Boolean>,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onNotShown: () -> Unit,
) {
    val colors = ShkTheme.colors
    val side = with(LocalDensity.current) { SQUARE.roundToPx() }
    val image by produceState<ImageBitmap?>(null, photo.id, photo.state, side) {
        value = null
        if (photo.state != FileState.READY) return@produceState
        val decoded = images.squareOf(photo.id, photo.size, side, fileKeysUsable)
        // A read that met damage marks the photo damaged: its square says so (spec, "Photos that cannot be opened").
        if (decoded == null) onNotShown()
        value = decoded
    }
    val why = words.cannotOpen[photo.state]
    val spoken = why?.let { words.nameAndWhy(name, it) } ?: name
    Column(Modifier.width(SQUARE)) {
        Box(Modifier.size(SQUARE)) {
            Box(
                modifier = Modifier
                    .size(SQUARE)
                    .clip(ShkShapes.Field)
                    .background(colors.surface)
                    .clickable(onClickLabel = words.open, onClick = onOpen)
                    .clearAndSetSemantics { contentDescription = spoken },
            ) {
                rememberPhotoPainter(image)?.let { painter ->
                    Image(painter = painter, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(SQUARE))
                }
            }
            RemoveButton(label = remove, onClick = onRemove, modifier = Modifier.align(Alignment.TopEnd))
        }
        if (why != null) {
            Spacer(Modifier.height(ShkSpacing.ExtraSmall))
            // Read with the square, as one item.
            ShkText(text = why, style = ShkTextStyle.Caption, color = colors.textSecondary, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

/**
 * **Remove** at the corner of a photo: a 48dp button, its cross on a
 * filled circle, so it shows on any photo.
 */
@Composable
private fun RemoveButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(ShkSpacing.MinTouchTarget), contentAlignment = Alignment.Center) {
        Box(Modifier.size(REMOVE_CIRCLE).background(ShkTheme.colors.surfaceHigh, CircleShape))
        ShkIconButton(icon = painterResource(R.drawable.photos_icon_remove), contentDescription = label, onClick = onClick)
    }
}

/** The square of a photo being made: a progress circle, which TalkBack reads as [label]. */
@Composable
private fun MakingSquare(label: String) {
    Box(
        modifier = Modifier
            .size(SQUARE)
            .clip(ShkShapes.Field)
            .background(ShkTheme.colors.surface),
        contentAlignment = Alignment.Center,
    ) {
        ShkProgressCircle(label = label)
    }
}

/**
 * The image of a row of a list or of a square of a form: the photo [id] of
 * [size] bytes decoded in memory to cover a square of [side] pixels, once
 * [fileKeysUsable] says that the app may use its file keys. Null when it
 * cannot be shown: the row or the square shows no image then.
 */
suspend fun PhotoImages.squareOf(id: String, size: Long, side: Int, fileKeysUsable: Flow<Boolean>): ImageBitmap? {
    fileKeysUsable.first { it }
    return decode(id, size, side, side, cover = true)?.asImageBitmap()
}

/** [image] as a painter, the same one while the image stays. */
@Composable
fun rememberPhotoPainter(image: ImageBitmap?): Painter? = image?.let { remember(it) { BitmapPainter(it) } }

/** The side of a photo's square. */
private val SQUARE = 96.dp

/** The circle behind the cross of **Remove**. */
private val REMOVE_CIRCLE = 32.dp
