package app.shkriuss.feature.meals.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.feature.meals.CopyResult
import app.shkriuss.feature.meals.MealLimits
import app.shkriuss.feature.meals.MealsMessage
import app.shkriuss.feature.meals.PhotoProblem
import app.shkriuss.feature.meals.PhotoState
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
    is PhotoProblem.MealFull -> {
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

/**
 * The words of a photo that cannot be opened (docs/apps/meals/spec.md,
 * "Photos that cannot be opened"), or null for one that can, or whose
 * state is not read yet.
 */
@Composable
internal fun photoStateText(state: PhotoState?): String? = when (state) {
    null, PhotoState.READY -> null
    PhotoState.NOT_ON_PHONE -> stringResource(R.string.meals_not_on_phone)
    PhotoState.KEYS_NOT_USABLE -> stringResource(R.string.meals_keys_not_usable)
    PhotoState.NO_LONGER_OPENS -> stringResource(R.string.meals_no_longer_opens)
    PhotoState.DAMAGED -> stringResource(R.string.meals_damaged)
}
