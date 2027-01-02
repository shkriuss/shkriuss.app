package app.shkriuss.feature.drive.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkBottomSheet
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorLine
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkIconButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.feature.drive.ActionsViewModel
import app.shkriuss.feature.drive.Loading
import app.shkriuss.feature.drive.MoveScreen
import app.shkriuss.feature.drive.MoveSheet
import app.shkriuss.feature.drive.NameDialog
import app.shkriuss.feature.drive.R

/** What the menus of an item open, over whatever shows: the dialog of a name, **Details** and the sheet of **Move**, with the [snackbar] while it is open. */
@Composable
internal fun ItemDialogs(actions: ActionsViewModel, format: DriveFormat, snackbar: ShkSnackbarHostState?) {
    NameDialogs(actions.names, format)
    DetailsDialog(actions, format)
    MoveItemsSheet(actions.moving, format, snackbar)
}

/**
 * "New folder" or "Rename" while [dialog] is open (docs/apps/drive/spec.md,
 * "Naming"): the field **Name**, with **Save** and **Cancel**. Save leaves
 * it open when the name is refused, and the words show under the field. Back
 * and a tap outside are as **Cancel**. The keyboard opens with it.
 */
@Composable
private fun NameDialogs(dialog: NameDialog, format: DriveFormat) {
    val screen = dialog.state.collectAsState().value ?: return
    val field = remember { FocusRequester() }
    ShkDialog(
        title = stringResource(if (screen.item == null) R.string.drive_new_folder else R.string.drive_rename),
        confirmAction = ShkDialogAction(
            text = stringResource(R.string.drive_save),
            onClick = dialog::save,
            enabled = !screen.isSaving,
            closesDialog = false,
        ),
        dismissAction = ShkDialogAction(text = stringResource(R.string.drive_cancel), onClick = {}),
        onDismissRequest = dialog::cancel,
    ) {
        // Nothing is selected again in a name that was typed, when the field starts anew after the app lock. Over a turn of the
        // phone this is kept, as the field keeps its cursor.
        val isAsItWas = rememberSaveable { screen.name == screen.item?.name }
        ShkTextField(
            value = screen.name,
            onValueChange = dialog::onNameChange,
            label = stringResource(R.string.drive_name),
            modifier = Modifier.focusRequester(field),
            errorText = screen.problem?.let(format::nameProblem),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { dialog.save() }),
            // A name is the user's own text: the keyboard is asked not to learn it.
            keyboardLearns = false,
            selectedAtStart = screen.selectedAtStart.takeIf { isAsItWas },
        )
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}

/** **Details** of an item: its name, kind, size, times and place, each on a line of its own. */
@Composable
private fun DetailsDialog(actions: ActionsViewModel, format: DriveFormat) {
    val screen = actions.details.collectAsState().value ?: return
    ShkDialog(
        title = stringResource(R.string.drive_details),
        confirmAction = ShkDialogAction(text = stringResource(R.string.drive_ok), onClick = {}),
        onDismissRequest = actions::closeDetails,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small)) { format.details(screen).forEach { ShkText(it) } }
    }
}

/**
 * The bottom sheet of **Move** (docs/apps/drive/spec.md, "Moving"): "Move 3
 * items", the folders of one level, a tap opens one, and Back goes up, as
 * the button beside the place does. **Move here** is off where all of the
 * items are already.
 *
 * The sheet keeps what it showed last while it slides down.
 */
@Composable
private fun MoveItemsSheet(sheet: MoveSheet, format: DriveFormat, snackbar: ShkSnackbarHostState?) {
    val screen by sheet.state.collectAsState()
    var last by remember { mutableStateOf<MoveScreen?>(null) }
    screen?.let { last = it }
    val shown = screen ?: last
    ShkBottomSheet(
        visible = screen != null,
        onDismissRequest = sheet::cancel,
        title = shown?.let { format.moveTitle(it.items.size) },
        snackbarHostState = snackbar,
        roomForSnackbar = true,
    ) {
        if (shown != null) MoveItems(shown, sheet, format)
    }
}

@Composable
private fun ColumnScope.MoveItems(screen: MoveScreen, sheet: MoveSheet, format: DriveFormat) {
    // Inside the sheet, whose own Back would close it.
    BackHandler(enabled = screen.above != null) { sheet.goUp() }
    // The space around the icon of the button goes past the edge, so that the icon and the words stand above those of the rows.
    Row(Modifier.offset(x = if (screen.above == null) 0.dp else -ShkSpacing.Medium), verticalAlignment = Alignment.CenterVertically) {
        if (screen.above != null) {
            ShkIconButton(
                icon = painterResource(R.drawable.drive_icon_up),
                contentDescription = stringResource(R.string.drive_folder_above),
                onClick = { sheet.goUp() },
            )
        }
        ShkText(
            text = format.path(screen.path.map { it.name }),
            color = ShkTheme.colors.textSecondary,
            // TalkBack says which folder opened.
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    when {
        screen.loading == Loading.WAITS -> Unit
        screen.loading == Loading.FAILED -> ShkErrorLine(stringResource(R.string.drive_could_not_open))
        screen.folders.isEmpty() -> ShkText(stringResource(R.string.drive_no_folders_here), Modifier.padding(vertical = ShkSpacing.Small))
        // Each folder opens at its top. The sheet scrolls too, so the list has a height of its own.
        else -> key(screen.folder) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = shareOfWindow(LIST_SHARE)), state = rememberLazyListState()) {
                items(screen.folders, key = { it.id }) { folder ->
                    ShkListItem(
                        headline = folder.name,
                        icon = painterResource(iconOf(kind = null)),
                        onClick = { sheet.openFolder(folder.id) },
                    )
                }
            }
        }
    }
    MoveEnd(screen, sheet, format)
}

/** Why nothing moved, and the buttons. What is said comes into sight together with them. */
@Composable
private fun MoveEnd(screen: MoveScreen, sheet: MoveSheet, format: DriveFormat) {
    val end = remember { BringIntoViewRequester() }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(end)) {
        screen.problem?.let { ShkErrorLine(format.moveProblem(it), Modifier.padding(top = ShkSpacing.Small)) }
        FlowRow(Modifier.fillMaxWidth().padding(top = ShkSpacing.Large), horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Small, Alignment.End)) {
            ShkTextButton(text = stringResource(R.string.drive_cancel), onClick = sheet::cancel)
            ShkFilledButton(text = stringResource(R.string.drive_move_here), onClick = sheet::moveHere, enabled = screen.canMoveHere)
        }
    }
    LaunchedEffect(screen.problem) { if (screen.problem != null) end.bringIntoView() }
}

/** How much of the window's height the folders take at most. */
private const val LIST_SHARE = 0.5f
