package app.shkriuss.feature.photos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkMenu
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkSquare
import app.shkriuss.core.design.ShkSquareGrid
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkTopBarAction
import app.shkriuss.feature.photos.Loading
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.TrashScreen
import app.shkriuss.feature.photos.TrashSquare
import app.shkriuss.feature.photos.TrashViewModel

/**
 * **Trash** (docs/apps/photos/spec.md, "Trash"): each photo that was moved
 * there, the latest first, with the days it has left. A tap opens its menu:
 * nothing here opens. Several can be chosen, as in the timeline. Back ends
 * that.
 */
@Composable
internal fun TrashContent(models: PhotosModels, format: PhotosFormat, snackbar: ShkSnackbarHostState?) {
    val model = models.trash
    val screen by model.state.collectAsState()
    BackHandler(enabled = screen.isChoosing, onBack = model::endChoosing)
    ShkScreen(topBar = { TrashBar(screen, model, format) }, snackbarHostState = snackbar) {
        ShkText(format.trashNote(), color = ShkTheme.colors.textSecondary)
        when {
            screen.loading == Loading.WAITS -> Unit
            screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.photos_could_not_open), modifier = Modifier.weight(1f))
            screen.squares.isEmpty() -> ShkEmptyState(title = stringResource(R.string.photos_trash_is_empty), modifier = Modifier.weight(1f))
            else -> ShkSquareGrid(Modifier.weight(1f).padding(top = ShkSpacing.Medium), spacing = ShkSpacing.ExtraSmall) {
                items(screen.squares, key = { it.photo.id }) { TrashedPhoto(it, screen, models, format) }
            }
        }
    }
    EraseDialog(screen, model, format)
}

/** One photo with its menu: **Restore** and **Erase now**. TalkBack offers both on the photo itself too. */
@Composable
private fun TrashedPhoto(square: TrashSquare, screen: TrashScreen, models: PhotosModels, format: PhotosFormat) {
    val photo = square.photo
    val ids = setOf(photo.id)
    val look by lookOf(photo.id, photo.size, photo.mimeType, models)
    var menuOpen by remember { mutableStateOf(false) }
    val restore = ShkMenuItem(text = stringResource(R.string.photos_restore), onClick = { models.trash.restore(ids) })
    val eraseNow = ShkMenuItem(text = stringResource(R.string.photos_erase_now), onClick = { models.trash.askErase(ids) }, destructive = true)
    Box {
        ShkSquare(
            spoken = format.spoken(square, look.state),
            onClick = { menuOpen = true },
            image = look.painter(),
            icon = look.icon(),
            sign = signOf(photo.isVideo),
            line = format.daysLeft(square.daysLeft),
            onChoose = { models.trash.choose(photo.id) },
            chosen = if (screen.isChoosing) photo.id in screen.chosen else null,
            actions = listOf(restore, eraseNow).map { CustomAccessibilityAction(it.text) { it.onClick().let { true } } },
        )
        ShkMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, items = listOf(restore, eraseNow))
    }
}

/** "Trash", with **Empty trash** while something is there, or "3 chosen" with what can be done with them. */
@Composable
private fun TrashBar(screen: TrashScreen, model: TrashViewModel, format: PhotosFormat) {
    val actions = listOf(
        ShkTopBarAction(painterResource(R.drawable.photos_icon_restore), stringResource(R.string.photos_restore), { model.restore(screen.chosen) }),
        ShkTopBarAction(painterResource(R.drawable.photos_icon_trash), stringResource(R.string.photos_erase_now), { model.askErase(screen.chosen) }),
    )
    val emptyTrash = ShkMenuItem(text = stringResource(R.string.photos_empty_trash), onClick = model::askEmpty, destructive = true)
    ShkTopBar(
        title = if (screen.isChoosing) format.chosen(screen.chosen.size) else stringResource(R.string.photos_trash),
        onCancel = model::endChoosing.takeIf { screen.isChoosing },
        actions = if (screen.isChoosing) actions else emptyList(),
        menuItems = when {
            screen.isChoosing -> listOf(chooseAll(model::chooseAll))
            screen.squares.isEmpty() -> emptyList()
            else -> listOf(emptyTrash)
        },
        announceTitle = true,
    )
}

/** "Erase 3 photos?", with their size. **Erase** closes it at the first press. */
@Composable
private fun EraseDialog(screen: TrashScreen, model: TrashViewModel, format: PhotosFormat) {
    val question = screen.erasing ?: return
    ShkDialog(
        title = format.eraseTitle(question.photos),
        text = format.eraseText(question.photos),
        confirmAction = ShkDialogAction(text = stringResource(R.string.photos_erase), onClick = model::erase, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.photos_cancel), onClick = {}),
        onDismissRequest = model::keep,
    )
}
