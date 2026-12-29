package app.shkriuss.feature.meals.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoViewWords
import app.shkriuss.core.photos.PhotosSectionWords
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.meals.MealLimits
import app.shkriuss.feature.meals.MealsMessage
import app.shkriuss.feature.meals.R

/** The words of the snackbar [message] (docs/apps/meals/spec.md, "Screens", "Photos" and "A write fails"). */
@Composable
internal fun mealsMessageText(message: MealsMessage, format: MealsFormat): String = when (message) {
    is MealsMessage.MealDeleted -> stringResource(R.string.meals_meal_deleted)
    MealsMessage.MealAdded -> stringResource(R.string.meals_meal_added)
    MealsMessage.MealsFull -> pluralStringResource(R.plurals.meals_meals_full, MealLimits.MOST_MEALS, format.number(MealLimits.MOST_MEALS))
    MealsMessage.CouldNotChange -> stringResource(R.string.meals_could_not_change)
    // The same words, and Undo with them: the press can be tried again.
    is MealsMessage.UndoFailed -> stringResource(R.string.meals_could_not_change)
    is MealsMessage.NotAdded -> photoProblemText(message.problem, format)
    is MealsMessage.Copy -> copyText(message.result)
}

/** Why a photo was not added, or the camera did not start. */
@Composable
private fun photoProblemText(problem: PhotoProblem, format: MealsFormat): String = when (problem) {
    is PhotoProblem.NoPlaceLeft -> {
        val most = MealLimits.MOST_PHOTOS_PER_MEAL
        stringResource(
            R.string.meals_two_sentences,
            pluralStringResource(R.plurals.meals_meal_holds, most, format.number(most)),
            pluralStringResource(R.plurals.meals_not_added, problem.notAdded, format.number(problem.notAdded)),
        )
    }
    PhotoProblem.AllFull -> stringResource(R.string.meals_all_full, format.size(MealLimits.MOST_ALL_PHOTO_BYTES))
    PhotoProblem.TooLarge -> stringResource(R.string.meals_too_large)
    PhotoProblem.CannotDecode -> stringResource(R.string.meals_cannot_decode)
    PhotoProblem.CouldNotRead -> stringResource(R.string.meals_could_not_read)
    PhotoProblem.CouldNotAdd -> stringResource(R.string.meals_could_not_add)
    PhotoProblem.CameraNotStarted -> stringResource(R.string.meals_camera_not_started)
    PhotoProblem.NoCameraApp -> stringResource(R.string.meals_no_camera_app)
    PhotoProblem.CameraGaveNoPhoto -> stringResource(R.string.meals_camera_gave_no_photo)
    PhotoProblem.KeysNotUsable -> stringResource(R.string.meals_keys_not_usable)
}

/** What **Save a copy** did. A busy copy shows no snackbar, so it has words only for safety. */
@Composable
private fun copyText(result: CopyResult): String = when (result) {
    CopyResult.SAVED -> stringResource(R.string.meals_copy_saved)
    CopyResult.DAMAGED -> stringResource(R.string.meals_copy_damaged)
    CopyResult.DAMAGED_PART_LEFT -> stringResource(R.string.meals_copy_damaged_part)
    CopyResult.FAILED, CopyResult.BUSY -> stringResource(R.string.meals_copy_failed)
    CopyResult.FAILED_PART_LEFT -> stringResource(R.string.meals_copy_failed_part)
}

/** The words of the photo view for the photo called [name], "Photo 2 of 3" (docs/apps/meals/spec.md, "The photo view"). */
@Composable
internal fun photoViewWords(name: String): PhotoViewWords = PhotoViewWords(
    name = name,
    saveCopy = stringResource(R.string.meals_save_copy),
    opening = stringResource(R.string.meals_opening_photo),
    notOpened = stringResource(R.string.meals_photo_not_opened),
    tryAgain = stringResource(R.string.meals_try_again),
    databaseFailed = stringResource(R.string.meals_could_not_open),
    zoomIn = stringResource(R.string.meals_zoom_in),
    zoomOut = stringResource(R.string.meals_zoom_out),
    cannotOpen = cannotOpenWords(),
)

/** The words of the section **Photos** of the form (docs/apps/meals/spec.md, "The meal form", point 4). */
@Composable
internal fun photosSectionWords(format: MealsFormat): PhotosSectionWords = PhotosSectionWords(
    heading = stringResource(R.string.meals_photos),
    takePhoto = stringResource(R.string.meals_take_photo),
    choosePhotos = stringResource(R.string.meals_choose_photos),
    adding = stringResource(R.string.meals_adding_photo),
    lost = stringResource(R.string.meals_photos_lost),
    open = stringResource(R.string.meals_open),
    cannotOpen = cannotOpenWords(),
    name = format::photoOf,
    remove = format::removePhoto,
    nameAndWhy = format::parts,
)

/** The words of each state of a photo that cannot be opened. */
@Composable
private fun cannotOpenWords(): Map<FileState, String> =
    buildMap { FileState.entries.forEach { state -> photoStateText(state)?.let { put(state, it) } } }

/**
 * The words of a photo that cannot be opened (docs/apps/meals/spec.md,
 * "Photos that cannot be opened"), or null for one that can, or whose
 * state is not read yet.
 */
@Composable
internal fun photoStateText(state: FileState?): String? = when (state) {
    null, FileState.READY -> null
    FileState.NOT_ON_PHONE -> stringResource(R.string.meals_not_on_phone)
    FileState.KEYS_NOT_USABLE -> stringResource(R.string.meals_keys_not_usable)
    FileState.NO_LONGER_OPENS -> stringResource(R.string.meals_no_longer_opens)
    FileState.DAMAGED -> stringResource(R.string.meals_damaged)
}
