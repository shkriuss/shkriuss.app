package app.shkriuss.feature.repairs.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoViewWords
import app.shkriuss.core.photos.PhotosSectionWords
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsLimits
import app.shkriuss.feature.repairs.RepairsMessage

/** The words of the snackbar [message] (docs/apps/repairs/spec.md, "Screens", "Photos" and "A write fails"). */
@Composable
internal fun repairsMessageText(message: RepairsMessage, format: RepairsFormat): String = when (message) {
    RepairsMessage.EntryAdded -> stringResource(R.string.repairs_entry_added)
    RepairsMessage.TooManyEntries -> format.counted(R.plurals.repairs_too_many_entries, RepairsLimits.MOST_ENTRIES)
    is RepairsMessage.Deleted -> stringResource(if (message.undo.isOfThing) R.string.repairs_thing_deleted else R.string.repairs_entry_deleted)
    // The same words, and Undo with the first: the press can be tried again.
    is RepairsMessage.UndoRefused, RepairsMessage.NotChanged -> stringResource(R.string.repairs_not_changed)
    is RepairsMessage.PhotoNotAdded -> photoProblemText(message.problem, format)
    is RepairsMessage.Copied -> copyText(message.result)
}

/** Why a photo was not added, or the camera did not start. */
@Composable
private fun photoProblemText(problem: PhotoProblem, format: RepairsFormat): String = when (problem) {
    is PhotoProblem.NoPlaceLeft -> stringResource(
        R.string.repairs_two_sentences,
        format.counted(R.plurals.repairs_entry_holds, RepairsLimits.MOST_PHOTOS),
        format.counted(R.plurals.repairs_photos_not_added, problem.notAdded),
    )
    PhotoProblem.AllFull -> stringResource(R.string.repairs_photos_full, format.size(RepairsLimits.MOST_PHOTO_BYTES))
    PhotoProblem.TooLarge -> stringResource(R.string.repairs_photo_too_large)
    PhotoProblem.CannotDecode -> stringResource(R.string.repairs_cannot_decode)
    PhotoProblem.CouldNotRead -> stringResource(R.string.repairs_could_not_read_photo)
    PhotoProblem.CouldNotAdd -> stringResource(R.string.repairs_could_not_add_photo)
    PhotoProblem.CameraNotStarted -> stringResource(R.string.repairs_camera_not_started)
    PhotoProblem.NoCameraApp -> stringResource(R.string.repairs_no_camera_app)
    PhotoProblem.CameraGaveNoPhoto -> stringResource(R.string.repairs_camera_gave_no_photo)
    PhotoProblem.KeysNotUsable -> stringResource(R.string.repairs_keys_not_usable)
}

/** What **Save a copy** did. A busy copy shows no snackbar, so it has words only for safety. */
@Composable
private fun copyText(result: CopyResult): String = when (result) {
    CopyResult.SAVED -> stringResource(R.string.repairs_copy_saved)
    CopyResult.DAMAGED -> stringResource(R.string.repairs_copy_damaged)
    CopyResult.DAMAGED_PART_LEFT -> stringResource(R.string.repairs_copy_damaged_part)
    CopyResult.FAILED, CopyResult.BUSY -> stringResource(R.string.repairs_copy_failed)
    CopyResult.FAILED_PART_LEFT -> stringResource(R.string.repairs_copy_failed_part)
}

/** The words of the photo view for the photo called [name], "Photo 2 of 3". */
@Composable
internal fun photoViewWords(name: String): PhotoViewWords = PhotoViewWords(
    name = name,
    saveCopy = stringResource(R.string.repairs_save_copy),
    opening = stringResource(R.string.repairs_opening_photo),
    notOpened = stringResource(R.string.repairs_photo_not_opened),
    tryAgain = stringResource(R.string.repairs_try_again),
    databaseFailed = stringResource(R.string.repairs_could_not_open),
    zoomIn = stringResource(R.string.repairs_zoom_in),
    zoomOut = stringResource(R.string.repairs_zoom_out),
    cannotOpen = cannotOpenWords(),
)

/** The words of the section **Photos** of the form. */
@Composable
internal fun photosSectionWords(format: RepairsFormat): PhotosSectionWords = PhotosSectionWords(
    heading = stringResource(R.string.repairs_photos),
    takePhoto = stringResource(R.string.repairs_take_photo),
    choosePhotos = stringResource(R.string.repairs_choose_photos),
    adding = stringResource(R.string.repairs_adding_photo),
    lost = stringResource(R.string.repairs_photos_lost),
    open = stringResource(R.string.repairs_open),
    cannotOpen = cannotOpenWords(),
    name = format::photoOf,
    remove = format::removePhoto,
    nameAndWhy = format::parts,
)

/** The words of each state of a photo that cannot be opened. */
@Composable
private fun cannotOpenWords(): Map<FileState, String> = mapOf(
    FileState.NOT_ON_PHONE to stringResource(R.string.repairs_not_on_phone),
    FileState.KEYS_NOT_USABLE to stringResource(R.string.repairs_keys_not_usable),
    FileState.NO_LONGER_OPENS to stringResource(R.string.repairs_no_longer_opens),
    FileState.DAMAGED to stringResource(R.string.repairs_photo_damaged),
)
