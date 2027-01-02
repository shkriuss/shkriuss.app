package app.shkriuss.feature.drive.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkTopBarAction
import app.shkriuss.feature.drive.FileKind
import app.shkriuss.feature.drive.Loading
import app.shkriuss.feature.drive.R
import app.shkriuss.feature.drive.TrashRow
import app.shkriuss.feature.drive.TrashScreen
import app.shkriuss.feature.drive.TrashViewModel

/**
 * **Trash** (docs/apps/drive/spec.md, "Trash"): each item that was moved
 * there itself, the latest first. A tap opens its menu: nothing here opens.
 * Several can be chosen, as in **Files**. Back ends that.
 */
@Composable
internal fun TrashContent(model: TrashViewModel, format: DriveFormat, snackbar: ShkSnackbarHostState?) {
    val screen by model.state.collectAsState()
    BackHandler(enabled = screen.isChoosing, onBack = model::endChoosing)
    ShkScreen(topBar = { TrashBar(screen, model, format) }, snackbarHostState = snackbar) {
        ShkText(format.trashNote(), color = ShkTheme.colors.textSecondary)
        when {
            screen.loading == Loading.WAITS -> Unit
            screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.drive_could_not_open), modifier = Modifier.weight(1f))
            screen.rows.isEmpty() -> ShkEmptyState(title = stringResource(R.string.drive_trash_is_empty), modifier = Modifier.weight(1f))
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = ShkSpacing.Small)) {
                items(screen.rows, key = { it.item.id }) { TrashedRow(it, screen, model, format) }
            }
        }
    }
    EraseDialog(screen, model, format)
}

@Composable
private fun TrashedRow(row: TrashRow, screen: TrashScreen, model: TrashViewModel, format: DriveFormat) {
    val id = row.item.id
    ItemRow(
        name = row.item.name,
        line = format.line(row),
        spoken = format.spoken(row),
        icon = iconOf(row.item.mimeType?.let(FileKind::of)),
        actions = listOf(
            RowAction(stringResource(R.string.drive_restore)) { model.restore(setOf(id)) },
            RowAction(stringResource(R.string.drive_erase_now), destructive = true) { model.askErase(setOf(id)) },
        ),
        choosing = Choosing(screen.isChoosing, id in screen.chosen) { model.choose(id) },
        onOpen = null,
    )
}

/** "Trash", with **Empty trash** while something is there, or "3 chosen" with what can be done with them. */
@Composable
private fun TrashBar(screen: TrashScreen, model: TrashViewModel, format: DriveFormat) {
    val actions = listOf(
        ShkTopBarAction(painterResource(R.drawable.drive_icon_restore), stringResource(R.string.drive_restore), { model.restore(screen.chosen) }),
        ShkTopBarAction(painterResource(R.drawable.drive_icon_trash), stringResource(R.string.drive_erase_now), { model.askErase(screen.chosen) }),
    )
    val emptyTrash = ShkMenuItem(text = stringResource(R.string.drive_empty_trash), onClick = model::askEmpty, destructive = true)
    ShkTopBar(
        title = if (screen.isChoosing) format.chosen(screen.chosen.size) else stringResource(R.string.drive_trash),
        onCancel = model::endChoosing.takeIf { screen.isChoosing },
        actions = if (screen.isChoosing) actions else emptyList(),
        menuItems = when {
            screen.isChoosing -> listOf(chooseAll(model::chooseAll))
            screen.rows.isEmpty() -> emptyList()
            else -> listOf(emptyTrash)
        },
        announceTitle = true,
    )
}

/** "Erase 3 items?", with how many files go for good. **Erase** closes it at the first press. */
@Composable
private fun EraseDialog(screen: TrashScreen, model: TrashViewModel, format: DriveFormat) {
    val question = screen.erasing ?: return
    ShkDialog(
        title = format.eraseTitle(question),
        text = format.eraseText(question),
        confirmAction = ShkDialogAction(text = stringResource(R.string.drive_erase), onClick = model::erase, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.drive_cancel), onClick = {}),
        onDismissRequest = model::keep,
    )
}
