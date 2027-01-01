package app.shkriuss.feature.photos.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.feature.photos.ActionsViewModel
import app.shkriuss.feature.photos.AlbumNameDialog
import app.shkriuss.feature.photos.ChosenPhotos
import app.shkriuss.feature.photos.Loading
import app.shkriuss.feature.photos.R

/** What the menus of albums and photos open, over whatever shows: the dialog of a name, the question of **Delete album**, and the sheet of **Add to album**, with the [snackbar] while it is open. */
@Composable
internal fun AlbumDialogs(models: PhotosModels, format: PhotosFormat, snackbar: ShkSnackbarHostState?) {
    NameDialog(models.actions.names, format)
    DeleteDialog(models.actions, format)
    AddToAlbumSheet(models, format, snackbar)
}

/**
 * "New album" or "Rename" while [dialog] is open (docs/apps/photos/spec.md,
 * "Albums", point 4): the field **Name**, with **Save** and **Cancel**. Save
 * leaves it open when the name is refused, and the words show under the
 * field. Back and a tap outside are as **Cancel**. The keyboard opens with
 * it.
 */
@Composable
private fun NameDialog(dialog: AlbumNameDialog, format: PhotosFormat) {
    val screen = dialog.state.collectAsState().value ?: return
    val field = remember { FocusRequester() }
    ShkDialog(
        title = stringResource(if (screen.album == null) R.string.photos_new_album else R.string.photos_rename),
        confirmAction = ShkDialogAction(
            text = stringResource(R.string.photos_save),
            onClick = dialog::save,
            enabled = !screen.isSaving,
            closesDialog = false,
        ),
        dismissAction = ShkDialogAction(text = stringResource(R.string.photos_cancel), onClick = {}),
        onDismissRequest = dialog::cancel,
    ) {
        // Nothing is selected again in a name that was typed, when the field starts anew after the app lock. Over a turn of the
        // phone this is kept, as the field keeps its cursor.
        val isAsItWas = rememberSaveable { screen.name == screen.album?.name }
        ShkTextField(
            value = screen.name,
            onValueChange = dialog::onNameChange,
            label = stringResource(R.string.photos_name),
            modifier = Modifier.focusRequester(field),
            errorText = screen.problem?.let(format::albumProblem),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { dialog.save() }),
            // A name is the user's own text: the keyboard is asked not to learn it.
            keyboardLearns = false,
            selectedAtStart = screen.name.indices.takeIf { isAsItWas },
        )
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}

/** "Delete the album “Trips”?", and that its photos stay. **Delete** closes it at the first press. */
@Composable
private fun DeleteDialog(actions: ActionsViewModel, format: PhotosFormat) {
    val album = actions.deleting.collectAsState().value ?: return
    ShkDialog(
        title = format.deleteTitle(album),
        text = format.deleteText(album),
        confirmAction = ShkDialogAction(text = stringResource(R.string.photos_delete), onClick = actions::deleteAlbum, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.photos_cancel), onClick = {}),
        onDismissRequest = actions::keepAlbum,
    )
}

/**
 * The bottom sheet of **Add to album** (docs/apps/photos/spec.md, "Albums",
 * point 6): "Add 3 to an album", **New album**, and then every album by
 * name. A tap closes it. It keeps what it showed while it slides down.
 */
@Composable
private fun AddToAlbumSheet(models: PhotosModels, format: PhotosFormat, snackbar: ShkSnackbarHostState?) {
    val sheet = models.actions.toAlbum
    val photos by sheet.state.collectAsState()
    var last by remember { mutableStateOf<ChosenPhotos?>(null) }
    photos?.let { last = it }
    ShkBottomSheet(
        visible = photos != null,
        onDismissRequest = sheet::close,
        title = last?.let { format.addToAlbumTitle(it.ids.size) },
        snackbarHostState = snackbar,
        roomForSnackbar = true,
    ) {
        val screen by models.albums.state.collectAsState()
        ShkListItem(headline = stringResource(R.string.photos_new_album), icon = painterResource(R.drawable.photos_icon_add), onClick = sheet::addToNew)
        if (screen.loading == Loading.FAILED) ShkErrorLine(stringResource(R.string.photos_could_not_open))
        // The sheet scrolls too, so the list has a height of its own.
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = shareOfWindow(LIST_SHARE))) {
            items(screen.albums, key = { it.id }) { album ->
                ShkListItem(headline = album.name, icon = painterResource(R.drawable.photos_icon_albums), onClick = { sheet.addTo(album.id) })
            }
        }
    }
}

/** How much of the window's height the albums take at most. */
private const val LIST_SHARE = 0.5f
