package app.shkriuss.feature.drive.ui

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
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkLicencesScreen
import app.shkriuss.core.design.ShkNavigationScaffold
import app.shkriuss.core.design.ShkProgressBar
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkUndoSnackbar
import app.shkriuss.core.design.rememberShkSnackbarHostState
import app.shkriuss.feature.drive.DriveCopies
import app.shkriuss.feature.drive.DriveMessage
import app.shkriuss.feature.drive.DriveSnackbars
import app.shkriuss.feature.drive.Licences
import app.shkriuss.feature.drive.R

/**
 * Every screen of Drive (docs/apps/drive/spec.md, "Screens"): Files, Trash
 * and Settings, in a navigation bar under 600dp and a rail from 600dp. Files
 * is the start screen.
 *
 * - Each destination keeps its scroll position, and Files its open folder
 *   and its open file, when the user switches between them. Changing the
 *   destination ends the **Undo** of a snackbar.
 * - Back from Trash or Settings goes to Files. Licences closes first. In
 *   Files it goes from a file to its folder, and from a folder to the one
 *   above it. Back from the first level leaves the app.
 * - The dialogs, the sheet of **Move** and the system screens for files are
 *   drawn and started here, once, so they don't depend on which screen
 *   shows, and come back after the app lock.
 * - The one snackbar shows in one place: on the sheet of **Move** while it
 *   is open, and else on the screen in front.
 * - The screen stays on while files are added or a copy is saved.
 *
 * The activity puts this in `DataAppGate`, and every sheet, dialog and menu
 * of Drive is drawn from inside it. [versionName] is the version name of the
 * installed app, such as `1.0.0`.
 */
@Composable
fun DriveScreens(models: DriveModels, versionName: String) {
    var destination by rememberSaveable { mutableStateOf(DriveDestination.FILES) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val go = { to: DriveDestination ->
        if (to != destination) {
            models.snackbars.endUndo()
            destination = to
        }
    }
    // What shows in Files and Trash, and Licences, have a Back of their own, which comes first.
    BackHandler(enabled = destination != DriveDestination.FILES) { go(DriveDestination.FILES) }
    val format = rememberDriveFormat(models)
    val snackbar = rememberShkSnackbarHostState()
    DriveSnackbar(models.snackbars, snackbar, format)
    // One place at a time, so TalkBack announces each snackbar once.
    val isMoving = models.actions.moving.state.collectAsState().value != null
    val inFront = snackbar.takeIf { !isMoving }
    val documents = rememberDriveDocuments(models)
    val saved = rememberSaveableStateHolder()
    ShkNavigationScaffold(
        destinations = DriveDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
        selectedIndex = destination.ordinal,
        onSelect = { go(DriveDestination.entries[it]) },
    ) {
        val licences = destination == DriveDestination.SETTINGS && licencesOpen
        // Licences has a saved state of its own, so Settings keeps its scroll position under it.
        saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
            when (destination) {
                DriveDestination.FILES -> FilesContent(models, documents, format, inFront)
                DriveDestination.TRASH -> TrashContent(models.trash, format, inFront)
                DriveDestination.SETTINGS -> if (licences) {
                    ShkLicencesScreen(stringResource(R.string.drive_app_name), Licences.parts, onBack = { licencesOpen = false })
                } else {
                    SettingsContent(models, versionName, format, inFront, onLicences = { licencesOpen = true })
                }
            }
        }
    }
    ItemDialogs(models.actions, format, snackbar = snackbar.takeIf { isMoving })
    NotAddedDialog(models.adding, format)
    CopyDialog(models.copies, format)
    LongWork(models)
}

/** The three destinations of Drive, in the order the navigation shows them. */
private enum class DriveDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    FILES(R.string.drive_files, R.drawable.drive_icon_files),
    TRASH(R.string.drive_trash, R.drawable.drive_icon_trash),
    SETTINGS(R.string.drive_settings, R.drawable.drive_icon_settings),
}

/** "Saving a copy", with a progress bar and **Stop**. Back and a tap outside do nothing: a copy is stopped only on purpose. */
@Composable
private fun CopyDialog(copies: DriveCopies, format: DriveFormat) {
    val copy = copies.state.collectAsState().value ?: return
    val words = stringResource(R.string.drive_saving_copy)
    val fraction = copy.percent / PERCENT
    ShkDialog(
        title = words,
        confirmAction = ShkDialogAction(text = stringResource(R.string.drive_stop), onClick = copies::stop, closesDialog = false),
        onDismissRequest = {},
    ) {
        ShkProgressBar(value = fraction, label = words, valueText = format.percent(fraction))
    }
}

/** Keeps the screen on while files are added or a copy is saved. */
@Composable
private fun LongWork(models: DriveModels) {
    val line by models.adding.line.collectAsState()
    val copy by models.copies.state.collectAsState()
    if (line?.isRunning == true || copy != null) KeepScreenOn()
}

/**
 * Shows the snackbar of [snackbars] in [host], and tells it how it went:
 * **Undo** pressed, or gone by itself. A snackbar that another one replaces
 * goes at once. TalkBack announces it with its action.
 */
@Composable
private fun DriveSnackbar(snackbars: DriveSnackbars, host: ShkSnackbarHostState, format: DriveFormat) {
    // Each showing once, also the same words shown again.
    val showing by snackbars.showing.collectAsState()
    ShkUndoSnackbar(
        host = host,
        snackbar = showing,
        message = { format.message(it.message) },
        offersUndo = { it.message is DriveMessage.WithUndo },
        // The Undo of this snackbar, not of one that may have taken its place since the press.
        onUndo = { snackbars.undo(it.message) },
        onGone = { snackbars.gone(it.message) },
    )
}

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

private const val PERCENT = 100f
