package app.shkriuss.feature.shelf.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoViewWords
import app.shkriuss.core.photos.PhotosSectionWords
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.ShelfMessage
import app.shkriuss.feature.shelf.Undo

/** The words of the snackbar [message] (docs/apps/shelf/spec.md, "Screens", "Photos" and "A write fails"). */
@Composable
internal fun messageText(message: ShelfMessage, format: ShelfFormat): String = when (message) {
    is ShelfMessage.Deleted -> stringResource(
        when (message.undo.deleted) {
            Undo.Deleted.ITEM -> R.string.shelf_item_deleted
            Undo.Deleted.PLACE -> R.string.shelf_place_deleted
        },
    )
    // The same words, and Undo with the first: the press can be tried again.
    is ShelfMessage.NotUndone, ShelfMessage.NotChanged -> stringResource(R.string.shelf_could_not_change)
    ShelfMessage.ItemAdded -> stringResource(R.string.shelf_item_added)
    ShelfMessage.TooManyItems -> format.tooManyItems()
    is ShelfMessage.PhotoNotAdded -> photoProblemText(message.problem, format)
    is ShelfMessage.Copied -> stringResource(copyWords(message.result))
}

/** Why a photo was not added, or the camera did not start. */
@Composable
private fun photoProblemText(problem: PhotoProblem, format: ShelfFormat): String = when (problem) {
    is PhotoProblem.NoPlaceLeft -> format.noPlaceLeft(problem.notAdded)
    PhotoProblem.AllFull -> format.allFull()
    PhotoProblem.TooLarge -> stringResource(R.string.shelf_too_large)
    PhotoProblem.CannotDecode -> stringResource(R.string.shelf_cannot_decode)
    PhotoProblem.CouldNotRead -> stringResource(R.string.shelf_could_not_read)
    PhotoProblem.CouldNotAdd -> stringResource(R.string.shelf_could_not_add)
    PhotoProblem.CameraNotStarted -> stringResource(R.string.shelf_camera_not_started)
    PhotoProblem.NoCameraApp -> stringResource(R.string.shelf_no_camera_app)
    PhotoProblem.CameraGaveNoPhoto -> stringResource(R.string.shelf_camera_gave_no_photo)
    PhotoProblem.KeysNotUsable -> stringResource(R.string.shelf_keys_not_usable)
}

/** What **Save a copy** did. A busy copy shows no snackbar, so it has words only for safety. */
@StringRes
private fun copyWords(result: CopyResult): Int = when (result) {
    CopyResult.SAVED -> R.string.shelf_copy_saved
    CopyResult.DAMAGED -> R.string.shelf_copy_damaged
    CopyResult.DAMAGED_PART_LEFT -> R.string.shelf_copy_damaged_part
    CopyResult.FAILED, CopyResult.BUSY -> R.string.shelf_copy_failed
    CopyResult.FAILED_PART_LEFT -> R.string.shelf_copy_failed_part
}

/** The words of the photo view for the photo called [name], "Photo 2 of 3" (docs/apps/shelf/spec.md, "The photo view"). */
@Composable
internal fun photoViewWords(name: String): PhotoViewWords = PhotoViewWords(
    name = name,
    saveCopy = stringResource(R.string.shelf_save_copy),
    opening = stringResource(R.string.shelf_opening_photo),
    notOpened = stringResource(R.string.shelf_photo_not_opened),
    tryAgain = stringResource(R.string.shelf_try_again),
    databaseFailed = stringResource(R.string.shelf_could_not_open),
    zoomIn = stringResource(R.string.shelf_zoom_in),
    zoomOut = stringResource(R.string.shelf_zoom_out),
    cannotOpen = cannotOpenWords(),
)

/** The words of the section **Photos** of the form (docs/apps/shelf/spec.md, "The item form", point 5). */
@Composable
internal fun photosSectionWords(format: ShelfFormat): PhotosSectionWords = PhotosSectionWords(
    heading = stringResource(R.string.shelf_photos),
    takePhoto = stringResource(R.string.shelf_take_photo),
    choosePhotos = stringResource(R.string.shelf_choose_photos),
    adding = stringResource(R.string.shelf_adding_photo),
    lost = stringResource(R.string.shelf_photos_lost),
    open = stringResource(R.string.shelf_open),
    cannotOpen = cannotOpenWords(),
    name = format::photoOf,
    remove = format::removePhoto,
    nameAndWhy = { name, why -> format.spoken(listOf(name, why)) },
)

/** The words of each state of a photo that cannot be opened (docs/apps/meals/spec.md, "Photos that cannot be opened"). */
@Composable
private fun cannotOpenWords(): Map<FileState, String> = mapOf(
    FileState.NOT_ON_PHONE to stringResource(R.string.shelf_not_on_phone),
    FileState.KEYS_NOT_USABLE to stringResource(R.string.shelf_keys_not_usable),
    FileState.NO_LONGER_OPENS to stringResource(R.string.shelf_no_longer_opens),
    FileState.DAMAGED to stringResource(R.string.shelf_damaged),
)
