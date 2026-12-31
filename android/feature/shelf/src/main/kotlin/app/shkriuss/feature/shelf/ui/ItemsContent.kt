package app.shkriuss.feature.shelf.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.shelf.Loading
import app.shkriuss.feature.shelf.R

/**
 * **Items** (docs/apps/shelf/spec.md, "Items" and "Search"): the field
 * **Search items**, every item by name, or those that match, and the
 * floating button **Add an item**. One list at every width. Back with text
 * in the field clears it. The [snackbar] shows on it, or null while it
 * shows elsewhere.
 */
@Composable
internal fun ItemsContent(models: ShelfModels, snackbar: ShkSnackbarHostState?) {
    val model = models.items
    val screen by model.state.collectAsState()
    val format = rememberShelfFormat()
    BackHandler(enabled = screen.typed.isNotEmpty()) { model.clearSearch() }
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = stringResource(R.string.shelf_items)) },
        floatingActionButton = { AddButton(R.string.shelf_add_item, onClick = models.form::openNew, onHeight = { buttonHeight = it }) },
        snackbarHostState = snackbar,
    ) {
        ShkTextField(
            value = screen.typed,
            onValueChange = model::search,
            label = stringResource(R.string.shelf_search),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // What is searched is the user's own text: the keyboard is asked not to learn it (spec, "Search", point 5).
            keyboardLearns = false,
        )
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        // A state ends above the floating button, so that the end of a long search, scrolled to, is not under it.
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        when {
            screen.loading == Loading.WAITS -> Unit
            screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.shelf_could_not_open), modifier = stateSpace)
            screen.hasNoMatch -> ShkEmptyState(
                title = stringResource(R.string.shelf_no_match, screen.search),
                modifier = stateSpace,
                announce = true,
            )
            screen.hasNoItems -> ShkEmptyState(
                title = stringResource(R.string.shelf_no_items_yet),
                body = stringResource(R.string.shelf_no_items_yet_body),
                modifier = stateSpace,
            )
            // Another search starts at its first match, wherever the list was.
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(top = ShkSpacing.Small),
                state = rememberSaveable(screen.search, saver = LazyListState.Saver) { LazyListState() },
            ) {
                items(screen.rows, key = { it.id }) { row -> ItemListRow(row, format.itemLine(row), format.itemSpoken(row), models) }
                roomForButton(room)
            }
        }
    }
}
