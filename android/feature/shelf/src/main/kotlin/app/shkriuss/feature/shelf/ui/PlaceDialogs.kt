package app.shkriuss.feature.shelf.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.feature.shelf.PlaceDialog
import app.shkriuss.feature.shelf.R

/**
 * "New place" or "Rename place" while [dialog] is open
 * (docs/apps/shelf/spec.md, "The place dialog"): the field **Name**, with
 * **Save** and **Cancel**. Save leaves it open when the name is refused, and
 * the words show under the field. Back and a tap outside are as **Cancel**.
 * The keyboard opens with it: there is nothing else to do in it.
 */
@Composable
internal fun PlaceDialogs(dialog: PlaceDialog) {
    val screen = dialog.state.collectAsState().value ?: return
    val format = rememberShelfFormat()
    val field = remember { FocusRequester() }
    ShkDialog(
        title = stringResource(if (screen.place == null) R.string.shelf_new_place else R.string.shelf_rename_place),
        confirmAction = ShkDialogAction(
            text = stringResource(R.string.shelf_save),
            onClick = dialog::save,
            enabled = !screen.isSaving,
            closesDialog = false,
        ),
        dismissAction = ShkDialogAction(text = stringResource(R.string.shelf_cancel), onClick = {}),
        onDismissRequest = dialog::cancel,
    ) {
        ShkTextField(
            value = screen.name,
            onValueChange = dialog::onNameChange,
            label = stringResource(R.string.shelf_name),
            modifier = Modifier.focusRequester(field),
            errorText = screen.problem?.let(format::placeProblem),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { dialog.save() }),
            // The name of a place is the user's own text: the keyboard is asked not to learn it.
            keyboardLearns = false,
        )
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}
