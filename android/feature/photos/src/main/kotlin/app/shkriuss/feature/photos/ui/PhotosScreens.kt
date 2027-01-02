package app.shkriuss.feature.photos.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkDestination
import app.shkriuss.core.design.ShkLicencesScreen
import app.shkriuss.core.design.ShkNavigationScaffold
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkUndoSnackbar
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.feature.photos.Licences
import app.shkriuss.feature.photos.PhotosMessage
import app.shkriuss.feature.photos.PhotosSnackbars
import app.shkriuss.feature.photos.R

/**
 * Every screen of Photos (docs/apps/photos/spec.md, "Screens"): Photos,
 * Albums, Trash and Settings, in a navigation bar under 600dp and a rail
 * from 600dp. Photos, the timeline, is the start screen.
 *
 * - Each destination keeps its scroll position, and Albums its open album,
 *   when the user switches between them. Changing the destination ends the
 *   **Undo** of a snackbar.
 * - Back from an open album goes to Albums, from Licences to Settings, and
 *   from another destination to Photos. Back from there leaves the app.
 * - The dialogs, the sheet of **Add to album** and Android's file picker are
 *   drawn and started here, once, so they don't depend on which screen
 *   shows, and come back after the app lock.
 * - The one snackbar shows in one place: on the sheet of **Add to album**
 *   while it is open, and else on the screen in front.
 * - The screen stays on while photos are added.
 *
 * The activity puts this in `DataAppGate`, and every sheet, dialog and menu
 * of Photos is drawn from inside it. [versionName] is the version name of the
 * installed app, such as `1.0.0`.
 */
@Composable
fun PhotosScreens(models: PhotosModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(PhotosDestination.PHOTOS) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val go = { to: PhotosDestination ->
        if (to != destination) {
            models.snackbars.endUndo()
            destination = to
        }
    }
    // What shows in Photos, Albums and Trash, and Licences, have a Back of their own, which comes first.
    BackHandler(enabled = destination != PhotosDestination.PHOTOS) { go(PhotosDestination.PHOTOS) }
    val format = rememberPhotosFormat(models)
    val snackbar = rememberShkSnackbarHostState()
    PhotosSnackbar(models.snackbars, snackbar, format)
    // One place at a time, so TalkBack announces each snackbar once.
    val choosesAlbum = models.actions.toAlbum.state.collectAsState().value != null
    val inFront = snackbar.takeIf { !choosesAlbum }
    val addPhotos = rememberAddPhotos(models)
    val saved = rememberSaveableStateHolder()
    ShkNavigationScaffold(
        destinations = PhotosDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
        selectedIndex = destination.ordinal,
        onSelect = { go(PhotosDestination.entries[it]) },
    ) {
        val licences = destination == PhotosDestination.SETTINGS && licencesOpen
        // Licences has a saved state of its own, so Settings keeps its scroll position under it.
        saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
            when (destination) {
                PhotosDestination.PHOTOS -> TimelineContent(models, { addPhotos(null) }, format, inFront)
                PhotosDestination.ALBUMS -> AlbumsContent(models, addPhotos, format, inFront)
                PhotosDestination.TRASH -> TrashContent(models, format, inFront)
                PhotosDestination.SETTINGS -> if (licences) {
                    ShkLicencesScreen(stringResource(R.string.photos_app_name), Licences.parts, onBack = { licencesOpen = false })
                } else {
                    SettingsContent(models, versionName, format, inFront, onLicences = { licencesOpen = true })
                }
            }
        }
    }
    AlbumDialogs(models, format, snackbar = snackbar.takeIf { choosesAlbum })
    NotAddedDialog(models.adding, format)
    if (models.adding.line.collectAsState().value?.isRunning == true) KeepScreenOn()
}

/** The destinations of Photos, in the order the navigation shows them. */
private enum class PhotosDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    PHOTOS(R.string.photos_photos, R.drawable.photos_icon_photos),
    ALBUMS(R.string.photos_albums, R.drawable.photos_icon_albums),
    TRASH(R.string.photos_trash, R.drawable.photos_icon_trash),
    SETTINGS(R.string.photos_settings, R.drawable.photos_icon_settings),
}

/**
 * Shows the snackbar of [snackbars] in [host], and tells it how it went:
 * **Undo** pressed, or gone by itself. A snackbar that another one replaces
 * goes at once. TalkBack announces it with its action.
 */
@Composable
private fun PhotosSnackbar(snackbars: PhotosSnackbars, host: ShkSnackbarHostState, format: PhotosFormat) {
    // Each showing once, also the same words shown again.
    val showing by snackbars.showing.collectAsState()
    ShkUndoSnackbar(
        host = host,
        snackbar = showing,
        message = { format.message(it.message) },
        offersUndo = { it.message is PhotosMessage.WithUndo },
        // The Undo of this snackbar, not of one that may have taken its place since the press.
        onUndo = { snackbars.undo(it.message) },
        onGone = { snackbars.gone(it.message) },
    )
}

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"
