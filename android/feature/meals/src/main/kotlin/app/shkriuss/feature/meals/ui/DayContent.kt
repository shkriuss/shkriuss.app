package app.shkriuss.feature.meals.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkListDetailScaffold
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkWindowWidth
import app.shkriuss.core.design.shkListItemImageSide
import app.shkriuss.feature.meals.DayScreen
import app.shkriuss.feature.meals.DaySummary
import app.shkriuss.feature.meals.DayViewModel
import app.shkriuss.feature.meals.HistoryScreen
import app.shkriuss.feature.meals.MealRow
import app.shkriuss.feature.meals.R
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/**
 * Today (docs/apps/meals/spec.md, "Today"): the meals of today, in the
 * order of the day, and the floating button **Add a meal**. One list at
 * every width; the form opens over it. At midnight it moves to the new
 * day. The [snackbar] shows on it, or null while it shows elsewhere.
 */
@Composable
internal fun TodayContent(models: MealsModels, snackbar: ShkSnackbarHostState?) {
    DayPane(models.today, models, snackbar, onBack = null)
}

/**
 * History and one day open (docs/apps/meals/spec.md, "History" and "A
 * day"), by the width of the window:
 *
 * - Under 840dp, History alone, and a tapped day in its place, with Back.
 * - From 840dp, `ShkListDetailScaffold`: History, 360dp wide, with the
 *   open day marked, and the open day beside it, or "Choose a day."
 *
 * The [snackbar] shows on the screen in front: the open day, or History
 * once it closes, and beside History from 840dp. It is null while it
 * shows elsewhere.
 */
@Composable
internal fun HistoryContent(models: MealsModels, snackbar: ShkSnackbarHostState?, windowWidth: ShkWindowWidth = ShkWindowWidth.current) {
    val screen by models.history.state.collectAsState()
    val twoPanes = windowWidth == ShkWindowWidth.Expanded
    val openDay = screen.openDay
    ShkListDetailScaffold(
        detailOpen = openDay != null,
        onCloseDetail = models.history::closeDay,
        list = {
            HistoryPane(
                screen = screen,
                models = models,
                openDay = openDay.takeIf { twoPanes },
                // In one pane, History shows only while no day is open, and has the snackbar then.
                snackbar = snackbar.takeIf { !twoPanes },
            )
        },
        detail = { onBack ->
            // Each day opens at its top, with a state of its own. A string, so the saved state outlives the process.
            key(openDay?.toString()) {
                if (openDay == null) {
                    ShkScreen(snackbarHostState = snackbar) {
                        ShkEmptyState(title = stringResource(R.string.meals_choose_day), modifier = Modifier.weight(1f))
                    }
                } else {
                    DayPane(models.dayModel(openDay), models, snackbar, onBack)
                }
            }
        },
        windowWidth = windowWidth,
    )
}

/**
 * History: one row per day with a shown meal, newest first. A row has the
 * first photo of the day's first meal that has one, the day, and under it
 * "3 meals · 2 photos". A tap opens the day. From 840dp the day open
 * beside it, [openDay], is marked.
 */
@Composable
private fun HistoryPane(screen: HistoryScreen, models: MealsModels, openDay: LocalDate?, snackbar: ShkSnackbarHostState?) {
    val format = rememberMealsFormat()
    ShkScreen(
        topBar = { ShkTopBar(title = stringResource(R.string.meals_history)) },
        snackbarHostState = snackbar,
    ) {
        when {
            !screen.loaded -> Unit
            screen.failed -> ShkErrorState(title = stringResource(R.string.meals_could_not_open), modifier = Modifier.weight(1f))
            screen.days.isEmpty() -> ShkEmptyState(
                title = stringResource(R.string.meals_no_meals_yet),
                body = stringResource(R.string.meals_no_meals_yet_body),
                modifier = Modifier.weight(1f),
            )
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(screen.days, key = { it.day.toString() }) { summary ->
                    DayItem(
                        summary = summary,
                        screen = screen,
                        models = models,
                        format = format,
                        selected = summary.day == openDay,
                    )
                }
            }
        }
    }
}

/**
 * One day of History: "Yesterday", "3 meals · 2 photos". TalkBack reads it
 * as one item, "Yesterday, 3 meals, 2 photos". Its image has no label. It
 * reads its photo again after each write, since the first photo of a day
 * can change while its counts stay, and decodes it again only when it is
 * another photo, or when it has no image and a stream moved in since.
 */
@Composable
private fun DayItem(summary: DaySummary, screen: HistoryScreen, models: MealsModels, format: MealsFormat, selected: Boolean) {
    val side = imageSide()
    val movedIn by models.reader.streamsMovedIn.collectAsState()
    val image by produceState<DayImage?>(null, summary.day, summary.photos, screen.reads, side, movedIn) {
        if (summary.photos == 0) {
            value = null
            return@produceState
        }
        val photo = models.history.firstPhotoOn(summary.day)
        val shown = value
        if (photo == null) {
            value = null
        } else if (shown == null || shown.photoId != photo.id || (shown.image == null && shown.movedIn != movedIn)) {
            value = DayImage(photo.id, movedIn, decodeSquare(models, photo.id, photo.size, side))
        }
    }
    val spoken = format.daySpoken(summary, screen.today)
    ShkListItem(
        headline = format.historyDay(summary.day, screen.today),
        supportingText = format.dayLine(summary),
        image = rememberPainter(image?.image),
        onClick = { models.history.openDay(summary.day) },
        selected = selected,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/**
 * Today, or one day open in History: its title, "Today" or "Thursday, 12
 * November 2026", its meals in the order of the day, and the floating
 * button **Add a meal**, which opens the form on that day. [onBack]
 * closes an open day, under 840dp.
 */
@Composable
private fun DayPane(model: DayViewModel, models: MealsModels, snackbar: ShkSnackbarHostState?, onBack: (() -> Unit)?) {
    val screen by model.state.collectAsState()
    val format = rememberMealsFormat()
    var buttonHeight by remember { mutableIntStateOf(0) }
    val isTodayScreen = model.addDay == null
    ShkScreen(
        topBar = {
            ShkTopBar(
                title = if (screen.isToday) stringResource(R.string.meals_today) else format.fullDate(screen.day),
                onBack = onBack,
            )
        },
        floatingActionButton = {
            ShkExtendedFloatingActionButton(
                text = stringResource(R.string.meals_add_meal),
                icon = painterResource(R.drawable.meals_icon_add),
                onClick = { models.form.openNew(model.addDay) },
                modifier = Modifier.onSizeChanged { buttonHeight = it.height },
            )
        },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        // A state ends above the floating button, so that its words, scrolled to, are not under it.
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        when {
            !screen.loaded -> Unit
            screen.failed -> ShkErrorState(title = stringResource(R.string.meals_could_not_open), modifier = stateSpace)
            screen.rows.isEmpty() -> ShkEmptyState(
                title = stringResource(if (isTodayScreen) R.string.meals_no_meals_today else R.string.meals_no_meals_on_day),
                modifier = stateSpace,
            )
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                mealRows(screen, models, format)
                roomForButton(room)
            }
        }
    }
}

/** The rows of the meals of [screen]. A tap opens the form on the meal. */
private fun LazyListScope.mealRows(screen: DayScreen, models: MealsModels, format: MealsFormat) {
    items(screen.rows, key = { it.meal.id }) { row ->
        MealItem(row, models, format, onEdit = { models.form.openEdit(row.meal) })
    }
}

/**
 * One meal: its first photo at the start, decoded at the size of the row,
 * or no image; what you ate, or the kind; under it "Lunch · 13:05 · 2
 * photos". TalkBack reads it as one item, "Khachapuri, lunch at 13:05, 2
 * photos", and offers "Edit". Its photo has no label. While it has no
 * image, such as before sync brought the photo's stream, it decodes the
 * photo again after each stream that moved in.
 */
@Composable
private fun MealItem(row: MealRow, models: MealsModels, format: MealsFormat, onEdit: () -> Unit) {
    val side = imageSide()
    val photo = row.photos.firstOrNull()
    val image by produceState<ImageBitmap?>(null, photo?.id, side) {
        value = null
        if (photo == null) return@produceState
        models.reader.streamsMovedIn.collect {
            if (value == null) value = decodeSquare(models, photo.id, photo.size, side)
        }
    }
    val spoken = format.mealSpoken(row.meal, row.photos.size)
    val edit = stringResource(R.string.meals_edit)
    ShkListItem(
        headline = format.mealTitle(row.meal),
        supportingText = format.mealLine(row.meal, row.photos.size),
        image = rememberPainter(image),
        onClick = onEdit,
        modifier = Modifier.semantics {
            contentDescription = spoken
            onClick(label = edit) {
                onEdit()
                true
            }
        },
    )
}

/**
 * The image of a row or of a square of the form: the photo [id] of [size]
 * bytes decoded in memory to cover a square of [side] pixels, once Meals
 * is on the screen and its gate is open. Null when it cannot be shown:
 * the row shows no image then.
 */
internal suspend fun decodeSquare(models: MealsModels, id: String, size: Long, side: Int): ImageBitmap? {
    models.fileKeysUsable.first { it }
    return models.reader.decode(id, size, side, side, cover = true)?.asImageBitmap()
}

/** The image of a day of History: its photo, how many streams had moved in when it was decoded, and the image, null if it could not be shown. */
private class DayImage(val photoId: String, val movedIn: Long, val image: ImageBitmap?)

/** The side, in pixels, of the image of a row, which grows with the font size so it is never stretched. */
@Composable
private fun imageSide(): Int {
    val shown: Dp = shkListItemImageSide()
    return with(LocalDensity.current) { shown.roundToPx() }
}

/** [image] as a painter, the same one while the image stays. */
@Composable
internal fun rememberPainter(image: ImageBitmap?): Painter? = image?.let { remember(it) { BitmapPainter(it) } }

/** Room under the last row of a list, so it can scroll clear of the floating button. */
private fun LazyListScope.roomForButton(height: Dp) {
    item(key = ROOM_FOR_BUTTON) { Spacer(Modifier.height(height)) }
}

/** The key of the room under the last row. No meal has it as its `id`. */
private const val ROOM_FOR_BUTTON = "room-for-button"
