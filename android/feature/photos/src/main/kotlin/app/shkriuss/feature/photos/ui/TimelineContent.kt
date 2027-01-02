package app.shkriuss.feature.photos.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkMenu
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.feature.photos.R

/** **Photos**, the timeline (docs/apps/photos/spec.md, "Photos, the timeline"): every shown photo under its day. [addPhotos] opens the picker. */
@Composable
internal fun TimelineContent(models: PhotosModels, addPhotos: () -> Unit, format: PhotosFormat, snackbar: ShkSnackbarHostState?) {
    val shown by models.timeline.state.collectAsState()
    PhotosByDay(
        shown = shown,
        chooser = models.timeline,
        models = models,
        format = format,
        snackbar = snackbar,
        topBar = { onGoToDate -> PhotosBar(stringResource(R.string.photos_photos), shown, models.timeline, models, format, onGoToDate) },
        empty = { ShkEmptyState(title = stringResource(R.string.photos_no_photos_yet), body = stringResource(R.string.photos_no_photos_yet_body), modifier = it) },
        button = { AddButton(addPhotos, it) },
    )
}

/** The floating button **Add**, with its menu. */
@Composable
private fun AddButton(addPhotos: () -> Unit, modifier: Modifier) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        ShkExtendedFloatingActionButton(
            text = stringResource(R.string.photos_add),
            icon = painterResource(R.drawable.photos_icon_add),
            onClick = { menuOpen = true },
            modifier = modifier,
        )
        ShkMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            items = listOf(ShkMenuItem(text = stringResource(R.string.photos_add_photos), onClick = addPhotos)),
        )
    }
}
