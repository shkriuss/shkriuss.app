package app.shkriuss.feature.shelf.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.shkListItemImageSide
import app.shkriuss.core.photos.rememberPhotoPainter
import app.shkriuss.core.photos.squareOf
import app.shkriuss.feature.shelf.ItemRow
import app.shkriuss.feature.shelf.Photo
import app.shkriuss.feature.shelf.R

/**
 * The row of an item, in **Items** and in a place (docs/apps/shelf/spec.md,
 * "Items", point 3): its first photo, its name, and [line] under it, or no
 * line. A tap opens the form. TalkBack reads it as one item, [spoken], and
 * says that a tap edits it.
 */
@Composable
internal fun ItemListRow(row: ItemRow, line: String?, spoken: String, models: ShelfModels) {
    val image by rowImage(row.photo, models)
    val edit = stringResource(R.string.shelf_edit)
    val open = { models.form.openEdit(row.id) }
    ShkListItem(
        headline = row.name,
        supportingText = line,
        image = rememberPhotoPainter(image),
        onClick = open,
        modifier = Modifier.semantics {
            contentDescription = spoken
            onClick(label = edit) {
                open()
                true
            }
        },
    )
}

/**
 * [photo] at the size of a row, which grows with the font size, so that it
 * is never stretched. Null while it is decoded, and if it cannot be shown.
 * It is tried again each time that sync or a restore moved a stream in.
 */
@Composable
private fun rowImage(photo: Photo?, models: ShelfModels) = with(LocalDensity.current) { shkListItemImageSide().roundToPx() }.let { side ->
    produceState<ImageBitmap?>(null, photo?.id, side) {
        value = null
        if (photo == null) return@produceState
        models.reader.streamsMovedIn.collect {
            if (value == null) value = models.images.squareOf(photo.id, photo.size, side, models.fileKeysUsable)
        }
    }
}

/** The floating button **Add an item** or **New place**. [onHeight] gets its height, so the end of a list can scroll clear of it. */
@Composable
internal fun AddButton(@StringRes text: Int, onClick: () -> Unit, onHeight: (Int) -> Unit) {
    ShkExtendedFloatingActionButton(
        text = stringResource(text),
        icon = painterResource(R.drawable.shelf_icon_add),
        onClick = onClick,
        modifier = Modifier.onSizeChanged { onHeight(it.height) },
    )
}

/** Room under the last row of a list, so it can scroll clear of the floating button. */
internal fun LazyListScope.roomForButton(height: Dp) {
    item(key = ROOM_FOR_BUTTON) { Spacer(Modifier.height(height)) }
}

/** The key of the room under the last row. No record has it as its `id`. */
private const val ROOM_FOR_BUTTON = "room-for-button"

/** The key of the row **No place** in a list of places. No record has it as its `id`. */
internal const val NO_PLACE_KEY: String = "no-place"
