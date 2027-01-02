package app.shkriuss.feature.photos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkDatePicker
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkMenu
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkSquare
import app.shkriuss.core.design.ShkSquareGrid
import app.shkriuss.core.design.ShkSquareGridHeading
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkTopBarAction
import app.shkriuss.core.design.shkGridRow
import app.shkriuss.feature.photos.AddingViewModel
import app.shkriuss.feature.photos.Loading
import app.shkriuss.feature.photos.PhotoDays
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.TimelineScreen
import app.shkriuss.feature.photos.data.PhotoSquare
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * **Photos**, the timeline (docs/apps/photos/spec.md, "Photos, the
 * timeline"): every shown photo as a square under its day, the latest
 * first, and above them the line of adding. Several can be chosen, one by
 * one or a whole day at once. Back ends that.
 */
@Composable
internal fun TimelineContent(models: PhotosModels, pick: () -> Unit, format: PhotosFormat, snackbar: ShkSnackbarHostState?) {
    val screen by models.timeline.state.collectAsState()
    val place = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var buttonHeight by remember { mutableIntStateOf(0) }
    var picksDate by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = screen.isChoosing, onBack = models.timeline::endChoosing)
    ShkScreen(
        topBar = { TimelineBar(screen, models, format, onGoToDate = { picksDate = true }) },
        floatingActionButton = if (screen.isChoosing) null else ({ AddButton(models.adding, pick, onHeight = { buttonHeight = it }) }),
        snackbarHostState = snackbar,
    ) {
        // In a low window the line would leave no room for the photos, so it goes up with them while it only counts.
        val lineGoesUp = isLowWindow() && screen.photos.days.isNotEmpty() && onlyCounts(models.adding)
        if (!lineGoesUp) AddingLine(models.adding, format, isInGrid = false)
        val room = if (screen.isChoosing) ShkSpacing.Large else with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        Photos(screen, place, models, format, room) { if (lineGoesUp) AddingLine(models.adding, format, isInGrid = true) }
    }
    if (picksDate && screen.photos.days.isNotEmpty()) {
        GoToDateDialog(
            photos = screen.photos,
            shown = remember { screen.photos.dayAt(place.firstVisibleItemIndex) },
            today = format.today,
            onChosen = { date -> screen.photos.goTo(date)?.let { day -> scope.launch { place.scrollToItem(screen.photos.placeOf(day)) } } },
            onClose = { picksDate = false },
        )
    }
}

/**
 * True while the line of adding says no more than "Adding 3 of 12". Words
 * that stay until **Close**, such as "2 were not added", must be in sight
 * and reach TalkBack wherever the photos are scrolled to: the user may
 * delete the originals next. The steps of its bar do not draw the screen
 * again.
 */
@Composable
private fun onlyCounts(adding: AddingViewModel): Boolean {
    val line = adding.line.collectAsState()
    return remember(line) { derivedStateOf { line.value?.let { it.now != null && it.interrupted == 0 } == true } }.value
}

/** The photos under [top], or why there are none. Words end above the floating button, with [room] for it. */
@Composable
private fun ColumnScope.Photos(
    screen: TimelineScreen,
    place: LazyGridState,
    models: PhotosModels,
    format: PhotosFormat,
    room: Dp,
    top: @Composable () -> Unit,
) {
    val stateSpace = Modifier.weight(1f).padding(bottom = room)
    when {
        screen.loading == Loading.WAITS -> Unit
        screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.photos_could_not_open), modifier = stateSpace)
        screen.photos.days.isEmpty() -> ShkEmptyState(
            title = stringResource(R.string.photos_no_photos_yet),
            body = stringResource(R.string.photos_no_photos_yet_body),
            modifier = stateSpace,
        )
        else -> ShkSquareGrid(Modifier.weight(1f), state = place) {
            // Always there: a grid at its top stays there when a photo, or the line of adding, comes in above.
            // Never without height, or the grid would begin with the first day.
            shkGridRow(key = TOP) { Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) { top() } }
            screen.photos.days.forEach { day ->
                shkGridRow(key = day.date.toString()) {
                    ShkSquareGridHeading(
                        text = format.day(day.date),
                        allDescription = format.allOf(day.date),
                        onChooseAll = { models.timeline.chooseDay(day.date) },
                        allChosen = if (screen.isChoosing) screen.isChosen(day) else null,
                    )
                }
                items(day.photos, key = { it.id }, contentType = { SQUARE }) { Photo(it, screen, models, format) }
            }
            roomForButton(room)
        }
    }
}

/** One photo. A long press chooses it, and a tap too while something is chosen. */
@Composable
private fun Photo(photo: PhotoSquare, screen: TimelineScreen, models: PhotosModels, format: PhotosFormat) {
    val look by lookOf(photo.id, photo.size, photo.mimeType, models)
    ShkSquare(
        spoken = format.spoken(photo, look.state),
        onClick = {},
        image = look.painter(),
        icon = look.icon(),
        sign = signOf(photo.isVideo),
        onChoose = { models.timeline.choose(photo.id) },
        chosen = if (screen.isChoosing) photo.id in screen.chosen else null,
        actions = listOf(
            CustomAccessibilityAction(stringResource(R.string.photos_move_to_trash)) { models.actions.moveToTrash(setOf(photo.id)).let { true } },
        ),
    )
}

/**
 * The top bar: "Photos", with **Go to a date** in its menu while there are
 * photos. While some are chosen: "3 chosen", **Cancel**, **Move to trash**
 * and **Choose all**. It is one bar, so that TalkBack says how many are
 * chosen each time that changes.
 */
@Composable
private fun TimelineBar(screen: TimelineScreen, models: PhotosModels, format: PhotosFormat, onGoToDate: () -> Unit) {
    val moveToTrash = ShkTopBarAction(
        icon = painterResource(R.drawable.photos_icon_trash),
        label = stringResource(R.string.photos_move_to_trash),
        onClick = {
            models.timeline.endChoosing()
            models.actions.moveToTrash(screen.chosen)
        },
    )
    val goToDate = ShkMenuItem(text = stringResource(R.string.photos_go_to_a_date), onClick = onGoToDate)
    ShkTopBar(
        title = if (screen.isChoosing) format.chosen(screen.chosen.size) else stringResource(R.string.photos_photos),
        onCancel = models.timeline::endChoosing.takeIf { screen.isChoosing },
        actions = if (screen.isChoosing) listOf(moveToTrash) else emptyList(),
        menuItems = when {
            screen.isChoosing -> listOf(chooseAll(models.timeline::chooseAll))
            screen.photos.days.isEmpty() -> emptyList()
            else -> listOf(goToDate)
        },
        announceTitle = true,
    )
}

/**
 * The floating button **Add**, with its menu. The dialog about the originals
 * comes before the first picker, which [pick] opens. [onHeight] gets the
 * height of the button, so that the end of the grid can scroll clear of it.
 */
@Composable
private fun AddButton(adding: AddingViewModel, pick: () -> Unit, onHeight: (Int) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    var tellsOfOriginals by rememberSaveable { mutableStateOf(false) }
    Box {
        ShkExtendedFloatingActionButton(
            text = stringResource(R.string.photos_add),
            icon = painterResource(R.drawable.photos_icon_add),
            onClick = { menuOpen = true },
            modifier = Modifier.onSizeChanged { onHeight(it.height) },
        )
        ShkMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            items = listOf(
                ShkMenuItem(
                    text = stringResource(R.string.photos_add_photos),
                    onClick = { if (adding.mustTellOfOriginals()) tellsOfOriginals = true else pick() },
                ),
            ),
        )
    }
    if (tellsOfOriginals) {
        OriginalsDialog(
            onContinue = {
                adding.toldOfOriginals()
                pick()
            },
            onClose = { tellsOfOriginals = false },
        )
    }
}

/** **Go to a date**: opens on the day that is [shown], and offers every day up to today, and up to the latest photo if its day is later. */
@Composable
private fun GoToDateDialog(photos: PhotoDays, shown: LocalDate, today: LocalDate, onChosen: (LocalDate) -> Unit, onClose: () -> Unit) {
    val newest = photos.days.first().date
    val oldest = photos.days.last().date
    ShkDatePicker(
        title = stringResource(R.string.photos_go_to_a_date),
        onDateChosen = onChosen,
        onDismissRequest = onClose,
        selectedDate = shown,
        earliestDate = minOf(oldest, FIRST_DATE),
        latestDate = maxOf(newest, today),
    )
}

/** Where the heading of the day [index] of these days is in the grid: what stands above them all comes first. */
internal fun PhotoDays.placeOf(index: Int): Int = 1 + days.subList(0, index).sumOf { it.photos.size + 1 }

/** The day that the item [place] of the grid belongs to. */
internal fun PhotoDays.dayAt(place: Int): LocalDate {
    var end = 1
    return (days.firstOrNull { day -> place < (end + day.photos.size + 1).also { end = it } } ?: days.last()).date
}

/** The first date that **Go to a date** offers, if no photo is older. */
private val FIRST_DATE = LocalDate.of(1900, 1, 1)

/** The key of what stands above the days. No day and no photo has it: theirs are dates and `id`s. */
private const val TOP = "top"

/** What the squares have in common, so that one that scrolls out lends its parts to the next. */
private const val SQUARE = "square"
