package app.shkriuss.feature.shelf.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkRadioButton
import app.shkriuss.core.design.ShkSettingRow
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.photos.PhotoActions
import app.shkriuss.core.photos.PhotosSection
import app.shkriuss.feature.shelf.ItemForm
import app.shkriuss.feature.shelf.ItemFormScreen
import app.shkriuss.feature.shelf.ItemFormViewModel
import app.shkriuss.feature.shelf.ItemProblems
import app.shkriuss.feature.shelf.NO_PLACE
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.ShelfText

/**
 * The item form, a bottom sheet over the screen that opened it, at every
 * width (docs/apps/shelf/spec.md, "The item form"): "New item" or "Edit
 * item". What is typed lives in the ViewModel, so it stays when the phone
 * is turned.
 *
 * It shows while [visible]: the screen hides it under the photo view and
 * under "Discard your changes?". A swipe down, a tap above it and Back call
 * [onDismiss]; the sheet has gone then, and stays away until [visible] was
 * false once.
 *
 * [snackbar] is Shelf's one snackbar while the sheet shows, under the
 * buttons of the form, so that its words, such as why a photo was not
 * added, are not under the sheet; null while it shows elsewhere.
 */
@Composable
internal fun ItemFormSheet(
    screen: ItemFormScreen,
    visible: Boolean,
    models: ShelfModels,
    actions: PhotoActions,
    snackbar: ShkSnackbarHostState?,
    onDismiss: () -> Unit,
) {
    // The sheet slides down after it closes. Until then it shows what it showed.
    var shown by remember { mutableStateOf(screen) }
    if (screen.form != null) shown = screen
    val form = shown.form
    ShkBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = form?.let { stringResource(if (it.itemId == null) R.string.shelf_new_item else R.string.shelf_edit_item) },
        snackbarHostState = snackbar,
        roomForSnackbar = true,
    ) {
        if (form != null) key(form.opening) { FormFields(form, shown, models, actions, visible, closing = screen.form == null) }
    }
}

/**
 * The fields of the form, from top to bottom: the name, the place, the
 * spot, how many there are, the photos, the note, and the buttons. A wrong
 * field shows its words under it, and TalkBack announces them; after a
 * refused Save the first of them comes into sight, and after one that
 * wrote nothing the words that say why, with the buttons, each time the
 * sheet is [visible] again. The keyboard does not open by itself, so a
 * photo can come first, and it is asked not to learn the name, the spot
 * and the note.
 *
 * The dialog "Place" shows over the form while it is open. Once the form is
 * [closing], as when its item is deleted elsewhere, it goes at once, not
 * after the sheet has slid down.
 */
@Composable
private fun FormFields(form: ItemForm, screen: ItemFormScreen, models: ShelfModels, actions: PhotoActions, visible: Boolean, closing: Boolean) {
    val model = models.form
    val format = rememberShelfFormat()
    val places = remember { FieldPlaces() }
    LaunchedEffect(form.refusals) { places.firstWrong(form.problems)?.bringIntoView() }
    var choosesPlace by rememberSaveable { mutableStateOf(false) }

    if (screen.couldNotRead) {
        ShkErrorLine(stringResource(R.string.shelf_could_not_open))
        Spacer(Modifier.height(ShkSpacing.Small))
    }
    OwnTextField(
        field = ShelfText.ITEM_NAME,
        value = form.fields.name,
        onValueChange = model::onNameChange,
        label = stringResource(R.string.shelf_name),
        problem = form.problems.name?.let { format.textProblem(ShelfText.ITEM_NAME, it) },
        place = places.name,
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    ShkSettingRow(
        name = stringResource(R.string.shelf_place),
        value = screen.place?.name ?: stringResource(R.string.shelf_no_place),
        onClick = { choosesPlace = true },
    )
    Spacer(Modifier.height(ShkSpacing.Small))
    OwnTextField(
        field = ShelfText.SPOT,
        value = form.fields.spot,
        onValueChange = model::onSpotChange,
        label = stringResource(R.string.shelf_spot),
        problem = form.problems.spot?.let { format.textProblem(ShelfText.SPOT, it) },
        place = places.spot,
        help = stringResource(R.string.shelf_spot_help),
    )
    Spacer(Modifier.height(ShkSpacing.Large))
    ShkTextField(
        value = form.fields.pieces,
        onValueChange = model::onPiecesChange,
        label = stringResource(R.string.shelf_how_many),
        modifier = Modifier.bringIntoViewRequester(places.pieces),
        errorText = if (form.problems.pieces) format.wrongNumber() else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
    )

    PhotosSection(
        photos = screen.photos,
        canAdd = screen.photos.canAdd && !form.isSaving,
        words = photosSectionWords(format),
        images = models.images,
        fileKeysUsable = models.fileKeysUsable,
        actions = actions,
        onOpen = model::openPhoto,
        onRemove = model::removePhoto,
        onNotShown = model::checkPhotos,
    )

    Spacer(Modifier.height(ShkSpacing.Large))
    OwnTextField(
        field = ShelfText.NOTE,
        value = form.fields.note,
        onValueChange = model::onNoteChange,
        label = stringResource(R.string.shelf_note),
        problem = form.problems.note?.let { format.textProblem(ShelfText.NOTE, it) },
        place = places.note,
    )
    FormEnd(form, screen, model, format, visible)

    if (choosesPlace && !closing) PlaceChooser(screen, model, onClose = { choosesPlace = false })
}

/** Where the fields that can be wrong are, so that a refused Save can go to one that is out of sight. */
private class FieldPlaces {
    val name = BringIntoViewRequester()
    val spot = BringIntoViewRequester()
    val pieces = BringIntoViewRequester()
    val note = BringIntoViewRequester()

    /** The place of the first wrong field of [problems], from the top of the form, or null. */
    fun firstWrong(problems: ItemProblems): BringIntoViewRequester? = when {
        problems.name != null -> name
        problems.spot != null -> spot
        problems.pieces -> pieces
        problems.note != null -> note
        else -> null
    }
}

/** The [field] for the user's own words, with the words of its [problem], or its [help]. A note has as many lines as it needs. */
@Composable
private fun OwnTextField(
    field: ShelfText,
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    problem: String?,
    place: BringIntoViewRequester,
    help: String? = null,
) {
    val isNote = field == ShelfText.NOTE
    ShkTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = Modifier.bringIntoViewRequester(place),
        singleLine = !isNote,
        supportingText = help,
        errorText = problem,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = if (isNote) ImeAction.Default else ImeAction.Next,
        ),
        // Your own words: the keyboard is asked not to learn them (spec, "The item form", point 7).
        keyboardLearns = false,
    )
}

/** The end of the form: why the last Save wrote nothing, and the buttons. **Save** is off while a photo is on the way. */
@Composable
private fun FormEnd(form: ItemForm, screen: ItemFormScreen, model: ItemFormViewModel, format: ShelfFormat, visible: Boolean) {
    // A form that comes back, because its Save wrote nothing after its sheet had gone, starts at its top. After a quick
    // Keep editing it stands where it was, but the snackbar takes its room from it again. The words come into sight
    // together with the buttons: alone they would stop at the window's edge, under the navigation bar.
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(form.saveProblem, visible) { if (visible && form.saveProblem != null) place.bringIntoView() }
    Column(Modifier.bringIntoViewRequester(place)) {
        form.saveProblem?.let { problem ->
            Spacer(Modifier.height(ShkSpacing.Small))
            ShkErrorLine(format.saveProblem(problem))
        }
        Spacer(Modifier.height(ShkSpacing.Large))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, alignment = Alignment.End),
            verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
        ) {
            if (form.itemId != null) ShkTextButton(text = stringResource(R.string.shelf_delete), onClick = model::delete)
            ShkTextButton(text = stringResource(R.string.shelf_cancel), onClick = model::cancel)
            ShkFilledButton(text = stringResource(R.string.shelf_save), onClick = model::save, enabled = !form.isSaving && !screen.photos.isAdding)
        }
        Spacer(Modifier.height(ShkSpacing.Large))
    }
}

/**
 * The dialog "Place" of the form: No place and every shown place, by name.
 * A tap on one chooses it and closes the dialog. **New place** opens the
 * place dialog, and the new place is chosen once it is saved. Back, a tap
 * outside and **Cancel** change nothing.
 *
 * There can be 500 places, so the list builds only the rows in view, and it
 * opens at the place that is chosen. It takes at most half of the window:
 * the title and the buttons stay in reach.
 */
@Composable
private fun PlaceChooser(screen: ItemFormScreen, model: ItemFormViewModel, onClose: () -> Unit) {
    val chosen = screen.place?.id ?: NO_PLACE
    val mostHeight = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height / 2).toDp() }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = remember { screen.places.indexOfFirst { it.id == chosen } + 1 })
    val choose = { id: String ->
        model.onPlaceChange(id)
        onClose()
    }
    ShkDialog(
        title = stringResource(R.string.shelf_place),
        confirmAction = ShkDialogAction(text = stringResource(R.string.shelf_new_place), onClick = model::newPlace),
        dismissAction = ShkDialogAction(text = stringResource(R.string.shelf_cancel), onClick = {}),
        onDismissRequest = onClose,
    ) {
        LazyColumn(Modifier.heightIn(max = mostHeight).selectableGroup(), state = list) {
            item(key = NO_PLACE_KEY) {
                ShkRadioButton(stringResource(R.string.shelf_no_place), selected = chosen == NO_PLACE, onClick = { choose(NO_PLACE) })
            }
            items(screen.places, key = { it.id }) { place ->
                ShkRadioButton(place.name, selected = place.id == chosen, onClick = { choose(place.id) })
            }
        }
    }
}

/**
 * "Discard your changes?", with **Discard** and **Keep editing**, when a
 * changed form is closed by Back, a swipe down or a tap outside. Back and a
 * tap outside the dialog keep editing.
 */
@Composable
internal fun DiscardDialog(model: ItemFormViewModel) {
    ShkDialog(
        title = stringResource(R.string.shelf_discard_question),
        confirmAction = ShkDialogAction(text = stringResource(R.string.shelf_discard), onClick = model::discard, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.shelf_keep_editing), onClick = model::keepEditing),
        onDismissRequest = model::keepEditing,
    )
}
