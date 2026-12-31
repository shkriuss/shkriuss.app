package app.shkriuss.feature.shelf.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListDetailScaffold
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkWindowWidth
import app.shkriuss.feature.shelf.Loading
import app.shkriuss.feature.shelf.NO_PLACE
import app.shkriuss.feature.shelf.Place
import app.shkriuss.feature.shelf.PlaceScreen
import app.shkriuss.feature.shelf.PlacesScreen
import app.shkriuss.feature.shelf.R

/**
 * **Places** and one place open (docs/apps/shelf/spec.md, "Places" and "A
 * place"), by the width of the window:
 *
 * - Under 840dp, the list alone, and a tapped place in its place, with
 *   Back.
 * - From 840dp, `ShkListDetailScaffold`: the list, 360dp wide, with the
 *   open place marked, and the open place beside it, or "Choose a place."
 *
 * The question of **Delete place** is drawn over both. The [snackbar] shows
 * on the screen in front: the open place, or the list once it closes, and
 * beside the list from 840dp. It is null while it shows elsewhere.
 */
@Composable
internal fun PlacesContent(models: ShelfModels, snackbar: ShkSnackbarHostState?, windowWidth: ShkWindowWidth = ShkWindowWidth.current) {
    val list by models.places.state.collectAsState()
    val open by models.place.state.collectAsState()
    val format = rememberShelfFormat()
    val twoPanes = windowWidth == ShkWindowWidth.Expanded
    ShkListDetailScaffold(
        detailOpen = open != null,
        onCloseDetail = models.place::close,
        list = {
            PlacesPane(
                screen = list,
                models = models,
                format = format,
                openId = open?.id.takeIf { twoPanes },
                // In one pane, the list shows only while no place is open, and has the snackbar then.
                snackbar = snackbar.takeIf { !twoPanes },
            )
        },
        detail = { onBack ->
            // Each place opens at its top, with a state of its own.
            key(open?.id) { PlacePane(open, models, format, snackbar, onBack) }
        },
        windowWidth = windowWidth,
    )
    DeletePlaceDialog(open, models, format)
}

/** The list: every place by name, then **No place** if an item is in it, and the floating button **New place**. From 840dp the open place, [openId], is marked. */
@Composable
private fun PlacesPane(screen: PlacesScreen, models: ShelfModels, format: ShelfFormat, openId: String?, snackbar: ShkSnackbarHostState?) {
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = stringResource(R.string.shelf_places)) },
        floatingActionButton = {
            AddButton(R.string.shelf_new_place, onClick = { models.places.dialog.openNew() }, onHeight = { buttonHeight = it })
        },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        // A state ends above the floating button, so that its words, scrolled to, are not under it.
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        when {
            screen.loading == Loading.WAITS -> Unit
            screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.shelf_could_not_open), modifier = stateSpace)
            screen.rows.isEmpty -> ShkEmptyState(
                title = stringResource(R.string.shelf_no_places_yet),
                body = stringResource(R.string.shelf_no_places_yet_body),
                modifier = stateSpace,
            )
            else -> {
                val noPlace = stringResource(R.string.shelf_no_place)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(screen.rows.places, key = { it.id }) { row ->
                        PlaceListRow(row.name, row.items, format, selected = row.id == openId, onOpen = { models.place.open(row.id) })
                    }
                    if (screen.rows.inNoPlace > 0) {
                        item(key = NO_PLACE_KEY) {
                            PlaceListRow(noPlace, screen.rows.inNoPlace, format, selected = openId == NO_PLACE, onOpen = { models.place.open(NO_PLACE) })
                        }
                    }
                    roomForButton(room)
                }
            }
        }
    }
}

/** The row of a place: its [name], and at its end "12 items". TalkBack reads it as one item: "Storage room, 12 items". */
@Composable
private fun PlaceListRow(name: String, items: Int, format: ShelfFormat, selected: Boolean, onOpen: () -> Unit) {
    val spoken = format.placeSpoken(name, items)
    ShkListItem(
        headline = name,
        trailingText = format.itemCount(items),
        onClick = onOpen,
        selected = selected,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/**
 * One place, or "Choose a place." beside the list while none is open
 * (docs/apps/shelf/spec.md, "A place"): its name in the top bar, with
 * **Rename** and **Delete place** in the menu, its items by name, and the
 * floating button **Add an item**, for an item in this place. No place has
 * no menu. [onBack] closes it, under 840dp.
 */
@Composable
private fun PlacePane(screen: PlaceScreen?, models: ShelfModels, format: ShelfFormat, snackbar: ShkSnackbarHostState?, onBack: (() -> Unit)?) {
    if (screen == null) {
        ShkScreen(snackbarHostState = snackbar) {
            ShkEmptyState(title = stringResource(R.string.shelf_choose_place), modifier = Modifier.weight(1f))
        }
        return
    }
    val place = screen.place
    // While the database cannot be read, the top bar keeps the name it showed.
    var name by remember { mutableStateOf("") }
    if (place != null) name = place.name
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = {
            ShkTopBar(
                title = if (screen.id == NO_PLACE) stringResource(R.string.shelf_no_place) else name,
                onBack = onBack,
                menuItems = if (place == null) emptyList() else placeMenu(place, models),
            )
        },
        floatingActionButton = {
            AddButton(R.string.shelf_add_item, onClick = { models.form.openNew(screen.id) }, onHeight = { buttonHeight = it })
        },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        when {
            screen.loading == Loading.WAITS -> Unit
            screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.shelf_could_not_open), modifier = stateSpace)
            screen.rows.isEmpty() -> ShkEmptyState(title = stringResource(R.string.shelf_no_items_here), modifier = stateSpace)
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(screen.rows, key = { it.id }) { row -> ItemListRow(row, format.itemLineInPlace(row), format.itemSpokenInPlace(row), models) }
                roomForButton(room)
            }
        }
    }
}

/** The menu of a place: **Rename** and **Delete place**. */
@Composable
private fun placeMenu(place: Place, models: ShelfModels): List<ShkMenuItem> = listOf(
    ShkMenuItem(text = stringResource(R.string.shelf_rename), onClick = { models.places.dialog.openRename(place) }),
    ShkMenuItem(text = stringResource(R.string.shelf_delete_place), onClick = models.place::delete, destructive = true),
)

/**
 * The question of **Delete place**, "Delete the place Storage room?", with
 * "Its 12 items stay, under No place." or "It has no items.", and
 * **Delete** and **Cancel**. Delete closes it at the first press.
 */
@Composable
private fun DeletePlaceDialog(screen: PlaceScreen?, models: ShelfModels, format: ShelfFormat) {
    val place = screen?.place?.takeIf { screen.asksDelete } ?: return
    ShkDialog(
        title = format.deleteQuestion(place.name),
        text = format.deleteText(screen.rows.size),
        confirmAction = ShkDialogAction(text = stringResource(R.string.shelf_delete), onClick = models.place::confirmDelete, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.shelf_cancel), onClick = models.place::keep),
        onDismissRequest = models.place::keep,
    )
}
