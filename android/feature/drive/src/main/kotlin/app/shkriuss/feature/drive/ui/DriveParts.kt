package app.shkriuss.feature.drive.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.shkriuss.core.design.ShkIconButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkMenu
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.feature.drive.DriveItem
import app.shkriuss.feature.drive.FileKind
import app.shkriuss.feature.drive.FileStateNow
import app.shkriuss.feature.drive.R
import app.shkriuss.core.design.R as DesignR

/** One thing that the menu of a row does. */
internal class RowAction(val text: String, val destructive: Boolean = false, val onClick: () -> Unit)

/** Whether rows are being chosen, and this one, and what a tap then does ([ItemRow]). */
internal class Choosing(val isOn: Boolean, val isChosen: Boolean, val onChoose: () -> Unit)

/**
 * One row of **Files** or **Trash** (docs/apps/drive/spec.md, "Files",
 * points 3 to 6, and "Trash", points 2 and 4): the icon, the [name], with
 * [bold] parts, and [line] under it, and at its end a button with the menu
 * of [actions]. A tap calls [onOpen], or opens the menu if that is null. A
 * long press chooses the row. While rows are chosen, each has a tick box in
 * place of the menu, and a tap chooses it or leaves it out.
 *
 * TalkBack reads it as one item, [spoken], with its actions and "Choose".
 * So the button is no item of its own.
 */
@Composable
internal fun ItemRow(
    name: String,
    line: String,
    spoken: String,
    @DrawableRes icon: Int,
    actions: List<RowAction>,
    choosing: Choosing,
    onOpen: (() -> Unit)?,
    bold: List<IntRange> = emptyList(),
    isOpen: Boolean = false,
) {
    val choose = stringResource(R.string.drive_choose)
    if (choosing.isOn) {
        ShkListItem(
            headline = name,
            supportingText = line,
            icon = painterResource(icon),
            bold = bold,
            onClick = choosing.onChoose,
            checked = choosing.isChosen,
            onCheckedChange = { choosing.onChoose() },
            checkedDescription = stringResource(if (choosing.isChosen) R.string.drive_is_chosen else R.string.drive_is_not_chosen),
            checkActionLabel = if (choosing.isChosen) stringResource(R.string.drive_leave_out) else choose,
            modifier = Modifier.semantics { contentDescription = spoken },
        )
        return
    }
    var menuOpen by remember { mutableStateOf(false) }
    val spokenActions = actions.map { CustomAccessibilityAction(it.text) { it.onClick().let { true } } } +
        CustomAccessibilityAction(choose) { choosing.onChoose().let { true } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ShkListItem(
            headline = name,
            supportingText = line,
            icon = painterResource(icon),
            bold = bold,
            onClick = onOpen ?: { menuOpen = true },
            onLongClick = choosing.onChoose,
            longClickLabel = choose,
            selected = isOpen,
            modifier = Modifier
                .weight(1f)
                .semantics {
                    contentDescription = spoken
                    customActions = spokenActions
                },
        )
        Box {
            ShkIconButton(
                icon = painterResource(DesignR.drawable.shk_icon_more),
                contentDescription = stringResource(R.string.drive_more),
                onClick = { menuOpen = true },
                // TalkBack offers its actions on the row, which it reads as one item.
                modifier = Modifier.semantics { hideFromAccessibility() },
            )
            ShkMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, items = actions.map { it.asMenuItem() })
        }
    }
}

/** This action as a row of a menu. */
internal fun RowAction.asMenuItem(): ShkMenuItem = ShkMenuItem(text = text, onClick = onClick, destructive = destructive)

/** The menu of [item], on its row and in its top bar. **Save a copy** is there for a file that [canCopy]. */
@Composable
internal fun itemActions(item: DriveItem, canCopy: Boolean, models: DriveModels, documents: DriveDocuments): List<RowAction> = buildList {
    if (canCopy) add(RowAction(stringResource(R.string.drive_save_copy)) { documents.saveCopy(item) })
    add(RowAction(stringResource(R.string.drive_rename)) { models.actions.names.openRename(item) })
    add(RowAction(stringResource(R.string.drive_move)) { models.actions.moving.open(listOf(item)) })
    add(RowAction(stringResource(R.string.drive_details)) { models.actions.showDetails(item.id) })
    add(RowAction(stringResource(R.string.drive_move_to_trash), destructive = true) { models.actions.moveToTrash(setOf(item.id)) })
}

/** The state of the file [item] while its row or its view shows, or null until it is known, and for a folder. */
@Composable
internal fun fileStateOf(item: DriveItem, models: DriveModels): State<FileStateNow?> = produceState<FileStateNow?>(null, item.id, item.size) {
    value = null
    if (!item.isFolder) models.states.of(item.id, item.size).collect { value = it }
}

/** The icon of a file of [kind], or of a folder. */
@DrawableRes
internal fun iconOf(kind: FileKind?): Int = when (kind) {
    null -> R.drawable.drive_icon_files
    FileKind.PICTURE -> R.drawable.drive_icon_picture
    FileKind.VIDEO -> R.drawable.drive_icon_video
    FileKind.SOUND -> R.drawable.drive_icon_sound
    FileKind.TEXT -> R.drawable.drive_icon_text
    FileKind.PDF -> R.drawable.drive_icon_pdf
    FileKind.OTHER -> R.drawable.drive_icon_file
}

/** Room under the last row of a list, so it can scroll clear of the floating button. */
internal fun LazyListScope.roomForButton(height: Dp) {
    item(key = ROOM_FOR_BUTTON) { Spacer(Modifier.height(height)) }
}

/** The key of the room under the last row. No record has it as its `id`. */
private const val ROOM_FOR_BUTTON = "room-for-button"

/** The screen stays on while this shows, for work that can take minutes (docs/architecture/large-files.md, "Long work"). */
@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
