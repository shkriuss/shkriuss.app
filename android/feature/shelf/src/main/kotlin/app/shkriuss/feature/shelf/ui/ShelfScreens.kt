package app.shkriuss.feature.shelf.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.backup.BackupFileWords
import app.shkriuss.core.backup.BackupFlow
import app.shkriuss.core.backup.BackupWords
import app.shkriuss.core.design.ShkDestination
import app.shkriuss.core.design.ShkLicencesScreen
import app.shkriuss.core.design.ShkNavigationScaffold
import app.shkriuss.core.design.ShkProgressDialog
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkUndoSnackbar
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.core.photos.PhotoActions
import app.shkriuss.core.photos.PhotoView
import app.shkriuss.core.photos.ViewedPhoto
import app.shkriuss.core.photos.rememberPhotoActions
import app.shkriuss.core.security.rememberRecoveryKeyFirstNeedState
import app.shkriuss.feature.shelf.ItemFormScreen
import app.shkriuss.feature.shelf.Licences
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.ShelfLimits
import app.shkriuss.feature.shelf.ShelfMessage
import app.shkriuss.feature.shelf.ShelfSnackbars

/**
 * Every screen of Shelf (docs/apps/shelf/spec.md, "Screens"): Items, Places
 * and Settings, in a navigation bar under 600dp and a rail from 600dp.
 * Items is the start screen.
 *
 * - Each destination keeps its scroll position, and Places its open place,
 *   when the user switches between them. Changing the destination ends the
 *   **Undo** of a snackbar.
 * - Back from Places or Settings goes to Items. An open place and Licences
 *   close first, and a search on Items is cleared first. Back from Items
 *   leaves the app.
 * - The item form is drawn once, after the destinations, so it stays open
 *   over whatever shows. The photo view covers the window, over the form:
 *   the form's sheet hides under it and comes back with Back. So does the
 *   sheet under "Discard your changes?".
 * - The one snackbar of Shelf shows in one place: on the form's sheet while
 *   it shows, otherwise on the screen in front.
 * - Android's camera, its photo picker and "create document" are started
 *   here, once, so their answers do not depend on which screen shows, and
 *   come back after the app lock, which keeps this saved state. So are the
 *   dialogs and the file pickers of a backup and a restore ([BackupFlow]).
 *
 * There is no navigation library (ADR 0003, point 2): the chosen
 * destination is saved state, and the open place, the form and the dialogs
 * are in the [ShelfModels]. The activity puts this in `DataAppGate`, and
 * every sheet, dialog and menu of Shelf is drawn from inside it.
 * [versionName] is the version name of the installed app, such as `1.0.0`.
 */
@Composable
fun ShelfScreens(models: ShelfModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(ShelfDestination.ITEMS) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val go = { to: ShelfDestination ->
        if (to != destination) {
            models.snackbars.endUndo()
            destination = to
        }
    }
    // Back from Places or Settings goes to Items. An open place, a search, Licences and the photo view have a Back of their own.
    BackHandler(enabled = destination != ShelfDestination.ITEMS) { go(ShelfDestination.ITEMS) }
    val snackbar = rememberShkSnackbarHostState()
    ShelfSnackbar(models.snackbars, snackbar)
    val form by models.form.state.collectAsState()
    val actions = rememberPhotoActions(models.form, ShelfLimits.MOST_PHOTOS)
    // Set by the gesture itself: the sheet has gone then, whatever the form answers. A sheet that Material closed and that is
    // still asked for stays in its window, unseen, and takes every tap. Once the form has answered, it alone says whether
    // the sheet shows.
    var isSwipedAway by remember { mutableStateOf(false) }
    LaunchedEffect(isSwipedAway, form.form) { if (isSwipedAway && form.form == models.form.state.value.form) isSwipedAway = false }
    val sheetShows = form.showsFields && !isSwipedAway
    // One place at a time, so TalkBack announces each snackbar once.
    val inFront = snackbar.takeIf { !sheetShows }
    val saved = rememberSaveableStateHolder()
    val firstNeed = rememberRecoveryKeyFirstNeedState()
    if (form.isPhotoViewed) {
        ViewedPhotoOf(form, models, actions, inFront)
    } else {
        ShkNavigationScaffold(
            destinations = ShelfDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
            selectedIndex = destination.ordinal,
            onSelect = { go(ShelfDestination.entries[it]) },
        ) {
            val licences = destination == ShelfDestination.SETTINGS && licencesOpen
            // Licences has a saved state of its own, so Settings keeps its scroll position under it.
            saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
                when (destination) {
                    ShelfDestination.ITEMS -> ItemsContent(models, inFront)
                    ShelfDestination.PLACES -> PlacesContent(models, inFront)
                    ShelfDestination.SETTINGS -> if (licences) {
                        ShkLicencesScreen(stringResource(R.string.shelf_app_name), Licences.parts, onBack = { licencesOpen = false })
                    } else {
                        SettingsContent(models, versionName, inFront, firstNeed, onLicences = { licencesOpen = true })
                    }
                }
            }
        }
    }
    ItemFormSheet(form, visible = sheetShows, models, actions, snackbar = snackbar.takeIf { sheetShows }) {
        isSwipedAway = true
        models.form.dismiss()
    }
    if (form.form?.asksDiscard == true) DiscardDialog(models.form)
    PlaceDialogs(models.places.dialog)
    PlaceDialogs(models.form.placeDialog)
    if (form.photos.isCopying) ShkProgressDialog(text = stringResource(R.string.shelf_saving_copy))
    // Settings has no section "Sync" yet, so nothing starts the way on for sync.
    BackupFlow(models.backup, firstNeed, ShelfBackupWords, goOnWithSync = {})
}

/** The words of Shelf in the dialogs of a backup and a restore, which `core/backup` draws. */
private val ShelfBackupWords = BackupWords(
    appName = R.string.shelf_app_name,
    counted = R.plurals.shelf_item_count,
    notWiped = R.string.shelf_backup_not_wiped_text,
    files = BackupFileWords(
        counted = R.plurals.shelf_photo_count,
        checking = R.string.shelf_backup_checking_photos,
        leftOut = R.plurals.shelf_backup_left_out,
        stillMoving = R.string.shelf_backup_photos_moving_text,
        notMovedIn = R.string.shelf_restored_photos_left_text,
    ),
)

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

/** True while the photo view shows, over the form. */
private val ItemFormScreen.isPhotoViewed: Boolean
    get() = form != null && photos.viewed != null

/** True while the sheet with the fields may show: a form is open, nothing covers it, and it was not put away while Save writes. */
private val ItemFormScreen.showsFields: Boolean
    get() = form?.let { !it.asksDiscard && !it.isAway } == true && !isPhotoViewed

/** The photo view on the photo of [screen] that the user tapped (docs/apps/shelf/spec.md, "The photo view"). */
@Composable
private fun ViewedPhotoOf(screen: ItemFormScreen, models: ShelfModels, actions: PhotoActions, snackbar: ShkSnackbarHostState?) {
    val photos = screen.photos.photos
    val index = screen.photos.viewed ?: return
    val photo = photos[index]
    PhotoView(
        photo = ViewedPhoto(photo.id, photo.size, photo.state),
        words = photoViewWords(name = rememberShelfFormat().photoOf(index, photos.size)),
        images = models.images,
        fileKeysUsable = models.fileKeysUsable,
        failed = screen.couldNotRead,
        canCopy = !screen.photos.isCopying,
        snackbar = snackbar,
        onSaveCopy = { actions.saveCopy(photo.id) },
        onNotShown = models.form::checkPhotos,
        onBack = models.form::closePhoto,
    )
}

/** The three destinations of Shelf, in the order the navigation shows them. */
private enum class ShelfDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    ITEMS(R.string.shelf_items, R.drawable.shelf_icon_items),
    PLACES(R.string.shelf_places, R.drawable.shelf_icon_places),
    SETTINGS(R.string.shelf_settings, R.drawable.shelf_icon_settings),
}

/**
 * Shows the snackbar of [snackbars] in [host], and tells it how it went:
 * **Undo** pressed, or gone by itself. A snackbar that another one
 * replaces goes at once. TalkBack announces it with its action.
 */
@Composable
private fun ShelfSnackbar(snackbars: ShelfSnackbars, host: ShkSnackbarHostState) {
    // Each showing once, also the same words shown again.
    val showing by snackbars.showing.collectAsState()
    val format = rememberShelfFormat()
    ShkUndoSnackbar(
        host = host,
        snackbar = showing,
        message = { messageText(it.message, format) },
        offersUndo = { it.message is ShelfMessage.WithUndo },
        // The Undo of this snackbar, not of one that may have taken its place since the press.
        onUndo = { snackbars.undo(it.message) },
        onGone = { snackbars.gone(it.message) },
    )
}
