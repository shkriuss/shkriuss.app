package app.shkriuss.feature.meals.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkDestination
import app.shkriuss.core.design.ShkNavigationScaffold
import app.shkriuss.core.design.ShkProgressDialog
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSnackbarResult
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.core.security.rememberRecoveryKeyFirstNeedState
import app.shkriuss.feature.meals.ChosenDocument
import app.shkriuss.feature.meals.FormPhoto
import app.shkriuss.feature.meals.MealFormViewModel
import app.shkriuss.feature.meals.MealsSnackbars
import app.shkriuss.feature.meals.PhotoIntents
import app.shkriuss.feature.meals.PickedPhoto
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.offeredUndo

/**
 * Every screen of Meals (docs/apps/meals/spec.md, "As in Water, Tasks and
 * Notes", navigation): Today, History and Settings, in a navigation bar
 * under 600dp and a rail from 600dp. Today is the start screen.
 *
 * - Each destination keeps its scroll position, and History its open day,
 *   when the user switches between them. Changing the destination ends
 *   the **Undo** of a snackbar.
 * - Back from History or Settings goes to Today. An open day closes first,
 *   and so does Licences, which Settings opens in its own place. Back from
 *   Today leaves the app.
 * - The meal form is drawn once, after the destinations, so it stays open
 *   over whatever shows. The photo view covers the window, over the form:
 *   the form's sheet hides under it and comes back with Back. So does the
 *   sheet under "Discard your changes?".
 * - The one snackbar of Meals shows in one place: on the form's sheet
 *   while it shows, otherwise on the screen in front.
 * - Android's camera, its photo picker and "create document" are started
 *   here, once, so their answers do not depend on which screen shows, and
 *   come back after the app lock, which keeps this saved state.
 * - A backup, a restore and the moment the recovery key is first needed
 *   are drawn once, after the destinations ([BackupFlow]), so their
 *   dialogs and the results of the file picker do not depend on which
 *   destination shows.
 *
 * There is no navigation library (ADR 0003, point 2): the chosen
 * destination is saved state, and the open day, the form and its photo
 * view are in the [MealsModels]. The activity puts this in
 * `AppLockGate`, and every sheet, dialog and menu of Meals is drawn from
 * inside it. [versionName] is the version name of the installed app, such
 * as `1.0.0`.
 */
@Composable
fun MealsScreens(models: MealsModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(MealsDestination.TODAY) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val go = { to: MealsDestination ->
        if (to != destination) {
            models.snackbars.endUndo()
            destination = to
        }
    }
    // Back from History or Settings goes to Today. An open day has its own Back, and so have Licences and the photo view.
    BackHandler(enabled = destination != MealsDestination.TODAY) { go(MealsDestination.TODAY) }
    val snackbar = rememberShkSnackbarHostState()
    MealsSnackbar(models.snackbars, snackbar)
    val form by models.form.state.collectAsState()
    val actions = rememberPhotoActions(models.form)
    val viewing = form.viewing?.let { index -> form.photos.getOrNull(index)?.let { index to it } }?.takeIf { form.form != null }
    val sheetShows = form.form != null && viewing == null && !form.askDiscard
    // One place at a time, so TalkBack announces each snackbar once.
    val inFront = snackbar.takeIf { !sheetShows }
    val saved = rememberSaveableStateHolder()
    val firstNeed = rememberRecoveryKeyFirstNeedState()
    if (viewing != null) {
        val (index, photo) = viewing
        PhotoView(
            photo = photo,
            index = index,
            count = form.photos.size,
            failed = form.failed,
            models = models,
            actions = actions,
            canCopy = !form.copying,
            snackbar = inFront,
            onBack = models.form::closePhoto,
        )
    } else {
        ShkNavigationScaffold(
            destinations = MealsDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
            selectedIndex = destination.ordinal,
            onSelect = { go(MealsDestination.entries[it]) },
        ) {
            val licences = destination == MealsDestination.SETTINGS && licencesOpen
            // Licences has a saved state of its own, so Settings keeps its scroll position under it.
            saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
                when (destination) {
                    MealsDestination.TODAY -> TodayContent(models, inFront)
                    MealsDestination.HISTORY -> HistoryContent(models, inFront)
                    MealsDestination.SETTINGS -> if (licences) {
                        LicencesContent(onBack = { licencesOpen = false })
                    } else {
                        SettingsContent(models, firstNeed, versionName, inFront, onLicences = { licencesOpen = true })
                    }
                }
            }
        }
    }
    MealFormSheet(form, visible = sheetShows, models = models, actions = actions, snackbar = snackbar.takeIf { sheetShows })
    if (form.askDiscard && form.form != null) DiscardDialog(models.form)
    if (form.copying) ShkProgressDialog(text = stringResource(R.string.meals_saving_copy))
    BackupFlow(models.backup, models.sync, firstNeed)
}

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

/** The three destinations of Meals, in the order the navigation shows them. */
private enum class MealsDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    TODAY(R.string.meals_today, R.drawable.meals_icon_today),
    HISTORY(R.string.meals_history, R.drawable.meals_icon_history),
    SETTINGS(R.string.meals_settings, R.drawable.meals_icon_settings),
}

/** What the form and the photo view can start: the camera, the photo picker, and "create document" for a copy. */
internal class PhotoActions(
    val takePhoto: () -> Unit,
    val choosePhotos: () -> Unit,
    val saveCopy: (FormPhoto) -> Unit,
)

/**
 * The three system screens of the form, each started once at a time
 * (docs/apps/meals/spec.md, "Taking a photo", "Choosing photos" and
 * "Saving a copy"):
 *
 * - **Take a photo**: the form makes the empty capture file, then
 *   Android's camera starts with the grant of its one address. When it
 *   returns, or cannot start, the grant is revoked. With no camera app,
 *   the snackbar says so.
 * - **Choose photos**: Android's photo picker, for at most the free
 *   places. What it gives goes to the form, in the picked order.
 * - **Save a copy**: "create document", with the photo's name. The answer
 *   names the photo by its `id`, so it is saved also when Android stopped
 *   Meals meanwhile.
 */
@Composable
private fun rememberPhotoActions(model: MealFormViewModel): PhotoActions {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        PhotoIntents.revokeCapture(context, PhotoIntents.captureUri(context))
        model.cameraReturned(tookPhoto = result.resultCode == Activity.RESULT_OK)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.photosPicked(PhotoIntents.pickedOf(result.resultCode, result.data, context).map { PickedPhoto(resolver, it) })
    }
    var copyOf by rememberSaveable { mutableStateOf<String?>(null) }
    val copy = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val photoId = copyOf
        copyOf = null
        val document = PhotoIntents.chosenOf(result.resultCode, result.data, context)
        if (photoId != null && document != null) model.saveCopyOf(photoId, ChosenDocument(resolver, document))
    }
    return PhotoActions(
        takePhoto = {
            // False while a photo is being made, the camera or the picker is open, or the meal is full: one at a time.
            if (model.takePhoto()) {
                val capture = PhotoIntents.captureUri(context)
                try {
                    camera.launch(PhotoIntents.takeIntent(capture))
                } catch (_: ActivityNotFoundException) {
                    PhotoIntents.revokeCapture(context, capture)
                    model.noCameraApp()
                }
            }
        },
        choosePhotos = {
            model.choosePhotos()?.let { places ->
                try {
                    picker.launch(PhotoIntents.chooseIntent(places))
                } catch (_: ActivityNotFoundException) {
                    // As if the picker was left: nothing is added, and the buttons are on again.
                    model.photosPicked(emptyList())
                }
            }
        },
        saveCopy = { photo ->
            val name = model.copyName()
            // One "create document" at a time, and none while a copy is written.
            if (name != null && copyOf == null && !model.state.value.copying) {
                copyOf = photo.id
                try {
                    copy.launch(PhotoIntents.copyIntent(name))
                } catch (_: ActivityNotFoundException) {
                    copyOf = null
                }
            }
        },
    )
}

/**
 * Shows the snackbar of [snackbars] in [host], and tells it how it went:
 * **Undo** pressed, or gone by itself. A snackbar that another one
 * replaces goes at once. TalkBack announces it with its action.
 */
@Composable
private fun MealsSnackbar(snackbars: MealsSnackbars, host: ShkSnackbarHostState) {
    // Each showing once, also the same words shown again.
    val showing by snackbars.showing.collectAsState()
    val format = rememberMealsFormat()
    val words = showing?.let { mealsMessageText(it.message, format) }
    val undo = stringResource(R.string.meals_undo)
    LaunchedEffect(showing) {
        val shown = showing?.message ?: return@LaunchedEffect
        val text = words ?: return@LaunchedEffect
        when (host.show(text, actionText = if (shown.offeredUndo != null) undo else null)) {
            // The Undo of this snackbar, not of one that may have taken its place since the press.
            ShkSnackbarResult.ActionPerformed -> snackbars.undo(shown)
            ShkSnackbarResult.Dismissed -> snackbars.gone(shown)
        }
    }
}
