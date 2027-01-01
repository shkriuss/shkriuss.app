package app.shkriuss.feature.repairs.ui

import androidx.activity.compose.BackHandler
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
import app.shkriuss.core.money.CurrencyDialogContent
import app.shkriuss.core.photos.FormPhotos
import app.shkriuss.core.photos.PhotoView
import app.shkriuss.core.photos.ViewedPhoto
import app.shkriuss.core.photos.rememberPhotoActions
import app.shkriuss.core.security.rememberRecoveryKeyFirstNeedState
import app.shkriuss.feature.repairs.Licences
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsLimits
import app.shkriuss.feature.repairs.RepairsMessage
import app.shkriuss.feature.repairs.RepairsSnackbars

/**
 * Every screen of Repairs (docs/apps/repairs/spec.md, "Screens"): Things
 * with one thing open, Next and Settings, in a navigation bar under 600dp
 * and a rail from 600dp. Things is the start screen.
 *
 * - Each destination keeps its scroll position, and Things its open thing,
 *   when the user switches between them. Changing the destination ends the
 *   **Undo** of a snackbar.
 * - Back from Next or Settings goes to Things. The photo view, the form, a
 *   dialog, a thing open in place of the list, or Licences closes first.
 *   Back from the list leaves the app.
 * - The entry form and the dialogs, with those of a backup and a restore
 *   ([BackupFlow]), are drawn once, after the destinations, so each stays
 *   open over whatever shows. The photo view covers the window, and the
 *   form waits under it.
 * - The one snackbar of Repairs shows on the sheet of the form while that
 *   is open, and else on the screen in front.
 * - A tap on a notification opens its thing and its entry once these
 *   screens show, so never before the app lock is open, and once no dialog
 *   of a backup or a restore shows.
 *
 * There is no navigation library (ADR 0003, point 2): the chosen
 * destination is saved state, and everything else is in the
 * [RepairsModels]. The activity puts this in `DataAppGate`, and every
 * sheet, dialog and menu of Repairs is drawn from inside it. [versionName]
 * is the version name of the installed app, such as `1.0.0`.
 */
@Composable
fun RepairsScreens(models: RepairsModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(RepairsDestination.THINGS) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val go = { to: RepairsDestination ->
        if (to != destination) {
            models.snackbars.endUndo()
            destination = to
        }
    }
    LaunchedEffect(models) { models.closeCurrencyDialogWithForm() }
    LaunchedEffect(models) {
        // The dialog of a backup that the tap found running comes first, and the form never lies over it.
        models.backup.untilNoDialogShows()
        models.reminders.unlocked()
    }
    // Back from Next or Settings goes to Things. An open thing, Licences and the photo view each have a Back of their own.
    BackHandler(enabled = destination != RepairsDestination.THINGS) { go(RepairsDestination.THINGS) }
    val snackbar = rememberShkSnackbarHostState()
    RepairsSnackbar(models.snackbars, snackbar)

    val form by models.form.form.collectAsState()
    val around by models.form.screen.collectAsState()
    val photos = around.photos.of(form?.opening, RepairsLimits.MOST_PHOTOS)
    val actions = rememberPhotoActions(models.form, RepairsLimits.MOST_PHOTOS)
    val viewed = photos.viewed?.takeIf { it in photos.photos.indices }
    // What stands around the fields follows the form a moment later. The sheet waits for it, so that no other thing's name shows first.
    val sheetShows = form?.run { !asksDiscard && !isAway && around.photos.opening == opening } == true && viewed == null
    // One place at a time, so TalkBack announces each snackbar once.
    val inFront = snackbar.takeIf { !sheetShows }
    // Out here, so that a list is where it was after the photo view.
    val saved = rememberSaveableStateHolder()
    val firstNeed = rememberRecoveryKeyFirstNeedState()
    if (viewed != null) {
        ViewedPhotoOfForm(photos, viewed, models, around.couldNotRead, inFront, onSaveCopy = actions.saveCopy)
    } else {
        ShkNavigationScaffold(
            destinations = RepairsDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
            selectedIndex = destination.ordinal,
            onSelect = { go(RepairsDestination.entries[it]) },
        ) {
            val licences = destination == RepairsDestination.SETTINGS && licencesOpen
            // Licences has a saved state of its own, so Settings keeps its scroll position under it.
            saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
                when (destination) {
                    RepairsDestination.THINGS -> ThingsContent(models, inFront)
                    RepairsDestination.NEXT -> NextContent(models, inFront)
                    RepairsDestination.SETTINGS -> if (licences) {
                        ShkLicencesScreen(stringResource(R.string.repairs_app_name), Licences.parts, onBack = { licencesOpen = false })
                    } else {
                        SettingsContent(models, versionName, inFront, firstNeed, onLicences = { licencesOpen = true })
                    }
                }
            }
        }
    }
    ThingDialogContent(models.thingDialog)
    EntryFormSheet(form, around, visible = sheetShows, models = models, actions = actions, snackbar = snackbar.takeIf { sheetShows })
    if (form?.asksDiscard == true) DiscardDialog(models.form)
    // After the form, so that the dialog comes over it.
    CurrencyDialogContent(models.currencyDialog)
    if (photos.isCopying) ShkProgressDialog(text = stringResource(R.string.repairs_saving_copy))
    NotificationQuestion(models.reminders)
    // Settings has no section "Sync" yet, so nothing starts the way on for sync.
    BackupFlow(models.backup, firstNeed, RepairsBackupWords, goOnWithSync = {})
}

/** The words of Repairs in the dialogs of a backup and a restore, which `core/backup` draws. */
private val RepairsBackupWords = BackupWords(
    appName = R.string.repairs_app_name,
    counted = R.plurals.repairs_entry_count,
    notWiped = R.string.repairs_backup_not_wiped_text,
    files = BackupFileWords(
        counted = R.plurals.repairs_photo_count,
        checking = R.string.repairs_backup_checking_photos,
        leftOut = R.plurals.repairs_backup_left_out,
        stillMoving = R.string.repairs_backup_photos_moving_text,
        notMovedIn = R.string.repairs_restored_photos_left_text,
    ),
)

/** The photo view, over the form: the photo at [index] of [photos]. */
@Composable
private fun ViewedPhotoOfForm(
    photos: FormPhotos,
    index: Int,
    models: RepairsModels,
    failed: Boolean,
    snackbar: ShkSnackbarHostState?,
    onSaveCopy: (photoId: String) -> Unit,
) {
    val photo = photos.photos[index]
    PhotoView(
        photo = ViewedPhoto(photo.id, photo.size, photo.state),
        words = photoViewWords(name = rememberRepairsFormat().photoOf(index, photos.photos.size)),
        images = models.images,
        fileKeysUsable = models.fileKeysUsable,
        failed = failed,
        canCopy = !photos.isCopying,
        snackbar = snackbar,
        onSaveCopy = { onSaveCopy(photo.id) },
        onNotShown = models.form::checkPhotos,
        onBack = models.form::closePhoto,
    )
}

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

/** The three destinations of Repairs, in the order the navigation shows them. */
private enum class RepairsDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    THINGS(R.string.repairs_things, R.drawable.repairs_icon_things),
    NEXT(R.string.repairs_next, R.drawable.repairs_icon_next),
    SETTINGS(R.string.repairs_settings, R.drawable.repairs_icon_settings),
}

/**
 * Shows the snackbar of [snackbars] in [host], and tells it how it went:
 * **Undo** pressed, or gone by itself. A snackbar that another one
 * replaces goes at once. TalkBack announces it with its action.
 */
@Composable
private fun RepairsSnackbar(snackbars: RepairsSnackbars, host: ShkSnackbarHostState) {
    // Each showing once, also the same words shown again.
    val showing by snackbars.showing.collectAsState()
    val format = rememberRepairsFormat()
    ShkUndoSnackbar(
        host = host,
        snackbar = showing,
        message = { repairsMessageText(it.message, format) },
        offersUndo = { it.message is RepairsMessage.Deleted || it.message is RepairsMessage.UndoRefused },
        // The Undo of this snackbar, not of one that may have taken its place since the press.
        onUndo = { snackbars.undo(it.message) },
        onGone = { snackbars.gone(it.message) },
    )
}
