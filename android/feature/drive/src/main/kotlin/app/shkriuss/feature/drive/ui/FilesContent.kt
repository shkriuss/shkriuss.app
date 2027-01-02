package app.shkriuss.feature.drive.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkListDetailScaffold
import app.shkriuss.core.design.ShkMenu
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkRadioButton
import app.shkriuss.core.design.ShkRadioGroup
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkTopBarAction
import app.shkriuss.core.design.ShkWindowWidth
import app.shkriuss.feature.drive.AddingViewModel
import app.shkriuss.feature.drive.DriveItem
import app.shkriuss.feature.drive.FIRST_LEVEL
import app.shkriuss.feature.drive.FilesScreen
import app.shkriuss.feature.drive.ListOrder
import app.shkriuss.feature.drive.Loading
import app.shkriuss.feature.drive.R
import app.shkriuss.feature.drive.Search
import app.shkriuss.feature.drive.goesBack

/**
 * **Files** and one file open (docs/apps/drive/spec.md, "Files" and "A
 * file"), by the width of the window:
 *
 * - Under 840dp, the open folder alone, and a tapped file in its place,
 *   with Back.
 * - From 840dp, `ShkListDetailScaffold`: the folder, 360dp wide, with the
 *   open file marked, and the open file beside it, or "Choose a file."
 *
 * The [snackbar] shows on the screen in front: the open file, or the list,
 * and beside the list from 840dp.
 */
@Composable
internal fun FilesContent(
    models: DriveModels,
    documents: DriveDocuments,
    format: DriveFormat,
    snackbar: ShkSnackbarHostState?,
    windowWidth: ShkWindowWidth = ShkWindowWidth.current,
) {
    val screen by models.files.state.collectAsState()
    val open by models.file.state.collectAsState()
    val twoPanes = windowWidth == ShkWindowWidth.Expanded
    // Before the scaffold: its own Back, which closes an open file that covers the list, comes first.
    BackHandler(enabled = screen.goesBack, onBack = models::back)
    ShkListDetailScaffold(
        detailOpen = open != null,
        onCloseDetail = models.file::close,
        list = { FilesPane(screen, models, documents, format, openId = open?.id.takeIf { twoPanes }, snackbar = snackbar.takeIf { !twoPanes }) },
        // Each file opens with a state of its own.
        detail = { onBack -> key(open?.id) { FilePane(open, models, documents, format, snackbar, onBack) } },
        windowWidth = windowWidth,
    )
}

/** The open folder, or what a search found: the top bar, the line of adding, the field, the rows and the floating button. */
@Composable
private fun FilesPane(
    screen: FilesScreen,
    models: DriveModels,
    documents: DriveDocuments,
    format: DriveFormat,
    openId: String?,
    snackbar: ShkSnackbarHostState?,
) {
    var buttonHeight by remember { mutableIntStateOf(0) }
    var isSorting by rememberSaveable { mutableStateOf(false) }
    val places = placesOfFolders(screen)
    ShkScreen(
        topBar = { FilesBar(screen, models, documents, format, onSort = { isSorting = true }) },
        floatingActionButton = if (screen.isChoosing) null else ({ AddButton(screen, models, documents, onHeight = { buttonHeight = it }) }),
        snackbarHostState = snackbar,
    ) {
        // In a low window "Adding 3 of 12" would leave no room for the rows, so it goes up with them. Words that stay until
        // Close never do: out of sight, they would not say that a file was not added.
        val lineGoesUp = isLowWindow() && screen.rows.isNotEmpty() && onlyCounts(models.adding)
        if (!lineGoesUp) AddingLine(models.adding, format, isInList = false)
        ShkTextField(
            value = screen.typed,
            onValueChange = models.files::search,
            label = stringResource(R.string.drive_search),
            // The rows that are chosen must not change under the choosing.
            enabled = !screen.isChoosing,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // What is searched is the user's own text: the keyboard is asked not to learn it.
            keyboardLearns = false,
        )
        val room = if (screen.isChoosing) ShkSpacing.Large else with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        FilesRows(screen, models, documents, format, openId, places, room) { if (lineGoesUp) AddingLine(models.adding, format, isInList = true) }
    }
    if (isSorting) SortDialog(screen.order, onChoose = models.files::sortBy, onClose = { isSorting = false })
}

/** The rows under [top], or why there are none. Words end above the floating button, with [room] for it. */
@Composable
private fun ColumnScope.FilesRows(
    screen: FilesScreen,
    models: DriveModels,
    documents: DriveDocuments,
    format: DriveFormat,
    openId: String?,
    places: SaveableStateHolder,
    room: Dp,
    top: @Composable () -> Unit,
) {
    val stateSpace = Modifier.weight(1f).padding(bottom = room)
    when {
        screen.loading == Loading.WAITS -> Unit
        screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.drive_could_not_open), modifier = stateSpace)
        screen.hasNoMatch -> ShkEmptyState(title = stringResource(R.string.drive_no_match, screen.search), modifier = stateSpace, announce = true)
        screen.hasNothing && screen.folder != FIRST_LEVEL -> ShkEmptyState(title = stringResource(R.string.drive_folder_is_empty), modifier = stateSpace)
        screen.hasNothing -> ShkEmptyState(
            title = stringResource(R.string.drive_no_files_yet),
            body = stringResource(R.string.drive_no_files_yet_body),
            modifier = stateSpace,
        )
        else -> {
            val search = remember(screen.search) { Search(screen.search) }
            val space = Modifier.weight(1f).fillMaxWidth().padding(top = ShkSpacing.Small)
            places.SaveableStateProvider(screen.folder) {
                // Another search and another order start at the top, wherever the list was.
                val place = rememberSaveable(screen.search, screen.order, saver = LazyListState.Saver) { LazyListState() }
                LazyColumn(space, state = place) {
                    // Always there: a list at its top stays there when a file, or the line of adding, comes in above the rows.
                    // Never without height, or the list would begin with the first row.
                    item(key = TOP) { Box(Modifier.heightIn(min = 1.dp)) { top() } }
                    items(screen.rows, key = { it.id }) { FilesRow(it, screen, search, models, documents, format, isOpen = it.id == openId) }
                    roomForButton(room)
                }
            }
        }
    }
}

/**
 * Where the list of each folder is scrolled to. A folder keeps its place
 * while one in it is open, so Back finds it as it was. One that is opened
 * anew starts at its top.
 */
@Composable
private fun placesOfFolders(screen: FilesScreen): SaveableStateHolder {
    val places = rememberSaveableStateHolder()
    val path = screen.path.map { it.id } + FIRST_LEVEL
    val visited = remember { mutableSetOf<String>() }
    LaunchedEffect(path) {
        (visited - path.toSet()).forEach(places::removeState)
        visited.retainAll(path.toSet())
        visited += path
    }
    return places
}

/** True while the line of adding says "Adding 3 of 12" and nothing that stays until **Close**. */
@Composable
private fun onlyCounts(model: AddingViewModel): Boolean {
    val line = model.line.collectAsState()
    // The bar moves many times a second, and this only when a pick begins or ends.
    val onlyCounts by remember(line) { derivedStateOf { line.value.let { it?.now != null && it.interrupted == 0 } } }
    return onlyCounts
}

/** True in a window under 480dp high, such as a phone held sideways. */
@Composable
private fun isLowWindow(): Boolean = shareOfWindow(1f) < 480.dp

/** One item, with what its tap, its menu and its long press do. The match of a [search] is bold, and the place is under the name. */
@Composable
private fun FilesRow(
    item: DriveItem,
    screen: FilesScreen,
    search: Search,
    models: DriveModels,
    documents: DriveDocuments,
    format: DriveFormat,
    isOpen: Boolean,
) {
    val state by fileStateOf(item, models)
    val line = format.line(item, state?.state)
    ItemRow(
        name = item.name,
        line = item.path?.let { stringResource(R.string.drive_two_lines, format.path(it), line) } ?: line,
        spoken = format.spoken(item, state?.state),
        icon = iconOf(item.kind),
        actions = itemActions(item, canCopy = state?.canCopy == true, models, documents),
        choosing = Choosing(screen.isChoosing, item.id in screen.chosen) { models.files.choose(item.id) },
        onOpen = { models.open(item) },
        bold = search.matchesIn(item.name),
        isOpen = isOpen,
    )
}

/**
 * The top bar: "Files", or the name of the open folder with Back, and its
 * menu. While rows are chosen: "3 chosen", **Cancel**, **Move**, **Move to
 * trash** and **Choose all**. It is one bar, so that TalkBack says each
 * change of its title: a folder that opens, and how many rows are chosen.
 */
@Composable
private fun FilesBar(screen: FilesScreen, models: DriveModels, documents: DriveDocuments, format: DriveFormat, onSort: () -> Unit) {
    val folder = screen.folderItem
    val menuOfFolder = listOf(ShkMenuItem(text = stringResource(R.string.drive_sort_by), onClick = onSort)) +
        folder?.let { itemActions(it, canCopy = false, models, documents) }.orEmpty().map { it.asMenuItem() }
    ShkTopBar(
        title = if (screen.isChoosing) format.chosen(screen.chosen.size) else folder?.name ?: stringResource(R.string.drive_files),
        onBack = models::back.takeIf { screen.folder != FIRST_LEVEL },
        onCancel = models.files::endChoosing.takeIf { screen.isChoosing },
        actions = if (screen.isChoosing) choosingActions(screen, models) else emptyList(),
        menuItems = if (screen.isChoosing) listOf(chooseAll(models.files::chooseAll)) else menuOfFolder,
        announceTitle = true,
    )
}

/** **Move** and **Move to trash** of the chosen rows. */
@Composable
private fun choosingActions(screen: FilesScreen, models: DriveModels): List<ShkTopBarAction> = listOf(
    ShkTopBarAction(
        icon = painterResource(R.drawable.drive_icon_move),
        label = stringResource(R.string.drive_move),
        onClick = { models.actions.moving.open(screen.rows.filter { it.id in screen.chosen }, onMoved = models.files::endChoosing) },
    ),
    ShkTopBarAction(
        icon = painterResource(R.drawable.drive_icon_trash),
        label = stringResource(R.string.drive_move_to_trash),
        onClick = {
            models.files.endChoosing()
            models.actions.moveToTrash(screen.chosen)
        },
    ),
)

/** **Choose all**, in the menu while rows are chosen. */
@Composable
internal fun chooseAll(onClick: () -> Unit): ShkMenuItem = ShkMenuItem(text = stringResource(R.string.drive_choose_all), onClick = onClick)

/**
 * The floating button **Add**, with its menu: **Add files** and **New
 * folder**, both for the folder that shows. The dialog about the originals
 * comes before the first picker. [onHeight] gets the height of the button,
 * so that the end of a list can scroll clear of it.
 */
@Composable
private fun AddButton(screen: FilesScreen, models: DriveModels, documents: DriveDocuments, onHeight: (Int) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    var tellsOfOriginals by rememberSaveable { mutableStateOf(false) }
    Box {
        ShkExtendedFloatingActionButton(
            text = stringResource(R.string.drive_add),
            icon = painterResource(R.drawable.drive_icon_add),
            onClick = { menuOpen = true },
            modifier = Modifier.onSizeChanged { onHeight(it.height) },
        )
        ShkMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            items = listOf(
                ShkMenuItem(
                    text = stringResource(R.string.drive_add_files),
                    onClick = { if (models.adding.mustTellOfOriginals()) tellsOfOriginals = true else documents.addFiles(screen.folder) },
                ),
                ShkMenuItem(text = stringResource(R.string.drive_new_folder), onClick = { models.actions.names.openNew(screen.folder) }),
            ),
        )
    }
    if (tellsOfOriginals) {
        OriginalsDialog(
            onContinue = {
                models.adding.toldOfOriginals()
                documents.addFiles(screen.folder)
            },
            onClose = { tellsOfOriginals = false },
        )
    }
}

/** **Sort by**: a tap on an order sorts every folder by it and closes the dialog. */
@Composable
private fun SortDialog(order: ListOrder, onChoose: (ListOrder) -> Unit, onClose: () -> Unit) {
    ShkDialog(
        title = stringResource(R.string.drive_sort_by),
        confirmAction = ShkDialogAction(text = stringResource(R.string.drive_cancel), onClick = {}),
        onDismissRequest = onClose,
    ) {
        ShkRadioGroup {
            ListOrder.entries.forEach { one ->
                ShkRadioButton(
                    text = stringResource(if (one == ListOrder.NAME) R.string.drive_by_name else R.string.drive_newest_first),
                    selected = one == order,
                    onClick = {
                        onChoose(one)
                        onClose()
                    },
                )
            }
        }
    }
}

/** The key of what stands above the rows. No row has it: theirs are `id`s. */
private const val TOP = "top"
