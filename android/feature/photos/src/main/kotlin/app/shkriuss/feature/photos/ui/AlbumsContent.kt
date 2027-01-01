package app.shkriuss.feature.photos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkSquare
import app.shkriuss.core.design.ShkSquareGrid
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.photos.AlbumScreen
import app.shkriuss.feature.photos.AlbumsScreen
import app.shkriuss.feature.photos.Loading
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.SquareLook
import app.shkriuss.feature.photos.data.AlbumSquare
import app.shkriuss.feature.photos.data.NameOfAlbum

/**
 * **Albums** (docs/apps/photos/spec.md, "Albums"): every album as a square
 * with its newest photo, or the open one in place of them. The list keeps
 * its place while an album is open. [addPhotos] opens the picker for the
 * album whose `id` it gets.
 */
@Composable
internal fun AlbumsContent(models: PhotosModels, addPhotos: (albumId: String) -> Unit, format: PhotosFormat, snackbar: ShkSnackbarHostState?) {
    val screen by models.albums.state.collectAsState()
    val place = rememberLazyGridState()
    // Each opening begins at the top.
    when (val album = screen.open) {
        null -> AlbumList(screen, place, models, format, snackbar)
        else -> key(album.id) { AlbumContent(album, models, { addPhotos(album.id) }, format, snackbar) }
    }
}

/** The albums by name, and the floating button **New album**. */
@Composable
private fun AlbumList(screen: AlbumsScreen, place: LazyGridState, models: PhotosModels, format: PhotosFormat, snackbar: ShkSnackbarHostState?) {
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = stringResource(R.string.photos_albums)) },
        floatingActionButton = {
            ShkExtendedFloatingActionButton(
                text = stringResource(R.string.photos_new_album),
                icon = painterResource(R.drawable.photos_icon_add),
                onClick = { models.actions.names.openNew() },
                modifier = Modifier.onSizeChanged { buttonHeight = it.height },
            )
        },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        val spaceOfWords = Modifier.weight(1f).padding(bottom = room)
        when {
            screen.loading == Loading.WAITS -> Unit
            screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.photos_could_not_open), modifier = spaceOfWords)
            screen.albums.isEmpty() -> ShkEmptyState(
                title = stringResource(R.string.photos_no_albums_yet),
                body = stringResource(R.string.photos_no_albums_yet_body),
                modifier = spaceOfWords,
            )
            else -> ShkSquareGrid(Modifier.weight(1f), state = place, minSquareSize = ALBUM_SIZE, spacing = ShkSpacing.Small) {
                items(screen.albums, key = { it.id }) { Album(it, models, format) }
                roomForButton(room)
            }
        }
    }
}

/** One album: the thumbnail of its newest photo, its name, and how many photos it shows. */
@Composable
private fun Album(album: AlbumSquare, models: PhotosModels, format: PhotosFormat) {
    val look = album.newest?.let { lookOf(it.id, it.size, it.mimeType, models).value } ?: SquareLook(hasNoImage = true)
    ShkSquare(
        spoken = format.spoken(album),
        onClick = { models.albums.open(album) },
        image = look.painter(),
        icon = look.icon(),
        title = album.name,
        line = format.photosIn(album),
    )
}

/** An open album: its photos as in the timeline, and what can be done with it in the menu. Back goes to the list. */
@Composable
private fun AlbumContent(album: AlbumScreen, models: PhotosModels, addPhotos: () -> Unit, format: PhotosFormat, snackbar: ShkSnackbarHostState?) {
    // The Back that ends the choosing comes after this one, and so before it.
    BackHandler(onBack = models.albums::close)
    PhotosByDay(
        shown = album.shown,
        chooser = models.albums,
        models = models,
        format = format,
        snackbar = snackbar,
        topBar = { onGoToDate -> AlbumBar(album, models, format, onGoToDate) },
        empty = { ShkEmptyState(title = stringResource(R.string.photos_album_is_empty), modifier = it) },
        button = {
            ShkExtendedFloatingActionButton(
                text = stringResource(R.string.photos_add_photos),
                icon = painterResource(R.drawable.photos_icon_add),
                onClick = addPhotos,
                modifier = it,
            )
        },
    )
}

/** Back, the name of the album, and its menu with **Rename** and **Delete album** once it is read. While photos are chosen, **Remove from album** is there too. */
@Composable
private fun AlbumBar(album: AlbumScreen, models: PhotosModels, format: PhotosFormat, onGoToDate: () -> Unit) {
    val rename = ShkMenuItem(text = stringResource(R.string.photos_rename), onClick = { models.actions.names.openRename(NameOfAlbum(album.id, album.name)) })
    val delete = ShkMenuItem(text = stringResource(R.string.photos_delete_album), onClick = { models.actions.askDelete(album) }, destructive = true)
    val remove = ShkMenuItem(
        text = stringResource(R.string.photos_remove_from_album),
        onClick = {
            models.albums.endChoosing()
            models.actions.removeFromAlbum(album.id, album.shown.chosen)
        },
    )
    PhotosBar(
        title = album.name,
        shown = album.shown,
        chooser = models.albums,
        models = models,
        format = format,
        onGoToDate = onGoToDate,
        onBack = models.albums::close,
        menu = if (album.shown.loading == Loading.DONE) listOf(rename, delete) else emptyList(),
        menuOfChosen = listOf(remove),
    )
}

/** The smallest square of an album: two fit on a phone. */
private val ALBUM_SIZE = 160.dp
