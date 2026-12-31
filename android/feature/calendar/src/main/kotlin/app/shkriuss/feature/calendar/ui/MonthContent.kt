package app.shkriuss.feature.calendar.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListDetailScaffold
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkMonthDay
import app.shkriuss.core.design.ShkMonthGrid
import app.shkriuss.core.design.ShkMonthGridMinWidth
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkTopBarAction
import app.shkriuss.core.design.ShkWindowWidth
import app.shkriuss.feature.calendar.DayRows
import app.shkriuss.feature.calendar.FormTarget
import app.shkriuss.feature.calendar.GridDay
import app.shkriuss.feature.calendar.MonthScreen
import app.shkriuss.feature.calendar.MonthViewModel
import app.shkriuss.feature.calendar.Occurrence
import app.shkriuss.feature.calendar.R
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/**
 * Month (docs/apps/calendar/spec.md, "Month"), by the width of the window:
 *
 * - Under 840dp, one pane: the grid, and under it the chosen day. Both
 *   scroll together.
 * - From 840dp, `ShkListDetailScaffold`: the grid, 360dp wide, and the
 *   chosen day beside it, with the floating button.
 * - In a window too narrow for seven days of 48dp, a list of the days of
 *   the month in place of the grid. The chosen day opens under its row.
 *
 * The [snackbar] shows with the floating button; it is null while a sheet
 * has it.
 */
@Composable
internal fun MonthContent(models: CalendarModels, snackbar: ShkSnackbarHostState?, windowWidth: ShkWindowWidth = ShkWindowWidth.current) {
    val screen by models.month.state.collectAsState()
    val format = rememberCalendarFormat()
    val twoPanes = windowWidth == ShkWindowWidth.Expanded
    ShkListDetailScaffold(
        detailOpen = false,
        onCloseDetail = {},
        list = { MonthPane(screen, models, format, snackbar.takeIf { !twoPanes }, showsDay = !twoPanes) },
        detail = { DayPane(screen, models, format, snackbar) },
        windowWidth = windowWidth,
    )
}

/**
 * The month bar with the grid or the list of days, and with [showsDay] the
 * chosen day and the floating button too.
 */
@Composable
private fun MonthPane(screen: MonthScreen, models: CalendarModels, format: CalendarFormat, snackbar: ShkSnackbarHostState?, showsDay: Boolean) {
    val month = models.month
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { MonthTopBar(screen, month, format) },
        floatingActionButton = if (showsDay) {
            { AddEventButton(onClick = { models.form.open(FormTarget.New(screen.days.chosen)) }, onHeight = { buttonHeight = it }) }
        } else {
            null
        },
        snackbarHostState = snackbar,
    ) {
        val room = if (showsDay) with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large else ShkSpacing.Large
        when {
            !screen.loaded -> Unit
            screen.failed -> {
                TodayButton(screen, month)
                // It ends above the floating button, so that its words, scrolled to, are not under it.
                ShkErrorState(title = stringResource(R.string.calendar_could_not_open), modifier = Modifier.weight(1f).padding(bottom = room))
            }
            gridFits() -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                // One item, so that a line or a button that comes above the grid moves it down, and does not stay out of sight.
                item(key = GRID_KEY) {
                    NotificationLine(models.reminders)
                    TodayButton(screen, month)
                    val weeks = remember(screen.weeks, format) { screen.weeks.map { week -> week.map { monthDayOf(it, format, screen.days.today) } } }
                    ShkMonthGrid(weeks, onChoose = month::choose)
                }
                if (showsDay) {
                    screen.chosen?.let { dayItems(it, format, screen.days.today, models.sheet::open) }
                    roomForButton(room)
                }
            }
            else -> {
                val days = screen.weeks.flatten().filter { it.inMonth }
                val list = rememberLazyListState()
                // A chosen day that was not tapped, such as today, comes into sight. The first of a month shows what is above it too.
                LaunchedEffect(screen.days.chosen) {
                    snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > 0 }
                    if (list.layoutInfo.visibleItemsInfo.any { it.key == dayKey(screen.days.chosen) }) return@LaunchedEffect
                    val before = days.indexOfFirst { it.isChosen }
                    list.scrollToItem(if (before == 0) 0 else before + 1)
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
                    item(key = GRID_KEY) {
                        NotificationLine(models.reminders)
                        TodayButton(screen, month)
                    }
                    days.forEach { day ->
                        item(key = dayKey(day.day)) { DayItem(day, format, screen.days.today, onChoose = { month.choose(day.day) }) }
                        if (day.isChosen) screen.chosen?.let { dayItems(it, format, screen.days.today, models.sheet::open) }
                    }
                    roomForButton(room)
                }
            }
        }
    }
}

/**
 * The chosen day beside the grid, from 840dp: its heading in the top bar,
 * its rows, and the floating button. While the database cannot be read,
 * the grid's pane says so.
 */
@Composable
private fun DayPane(screen: MonthScreen, models: CalendarModels, format: CalendarFormat, snackbar: ShkSnackbarHostState?) {
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        // TalkBack announces the heading after a tap on a day.
        topBar = { ShkTopBar(title = format.longDay(screen.days.chosen, screen.days.today), announceTitle = true) },
        floatingActionButton = {
            AddEventButton(onClick = { models.form.open(FormTarget.New(screen.days.chosen)) }, onHeight = { buttonHeight = it })
        },
        snackbarHostState = snackbar,
    ) {
        val day = screen.chosen ?: return@ShkScreen
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        // Each day opens at its top.
        key(day.day) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                rowsOrNothing(day, format, screen.days.today, models.sheet::open)
                roomForButton(room)
            }
        }
    }
}

/**
 * The top bar of Month: the shown month with its year, "November 2026",
 * and **Previous month** and **Next month**, each off at its end of the
 * months. TalkBack announces the new month after a move. The bar stays
 * while the database cannot be read: a move reads again.
 */
@Composable
private fun MonthTopBar(screen: MonthScreen, month: MonthViewModel, format: CalendarFormat) {
    ShkTopBar(
        title = format.month(screen.days.month),
        actions = listOf(
            ShkTopBarAction(
                icon = painterResource(R.drawable.calendar_icon_previous),
                label = stringResource(R.string.calendar_previous_month),
                onClick = month::previousMonth,
                enabled = screen.days.hasPrevious,
            ),
            ShkTopBarAction(
                icon = painterResource(R.drawable.calendar_icon_next),
                label = stringResource(R.string.calendar_next_month),
                onClick = month::nextMonth,
                enabled = screen.days.hasNext,
            ),
        ),
        announceTitle = true,
    )
}

/**
 * The text button **Today**, while another month shows or another day is
 * chosen. Else its place stays empty: if the grid moved up or down as a day
 * is chosen, a second tap would land on another week.
 */
@Composable
private fun TodayButton(screen: MonthScreen, month: MonthViewModel) {
    val shows = screen.showsToday
    ShkTextButton(
        text = stringResource(R.string.calendar_today),
        onClick = month::today,
        enabled = shows,
        modifier = if (shows) Modifier else Modifier.alpha(0f).clearAndSetSemantics {},
    )
}

/** True if seven days of 48dp fit side by side in the window (docs/apps/calendar/spec.md, "Month", point 6). */
@Composable
private fun gridFits(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= ShkMonthGridMinWidth

/** [day] as the grid shows it. */
private fun monthDayOf(day: GridDay, format: CalendarFormat, today: LocalDate): ShkMonthDay = ShkMonthDay(
    day = day.day,
    spoken = format.daySpoken(day, today),
    inMonth = day.inMonth,
    isToday = day.isToday,
    isChosen = day.isChosen,
    marks = day.dots.map { it.mark },
    hasMore = day.events > day.dots.size,
    hasLine = day.holidays.isNotEmpty(),
    enabled = day.canBeChosen,
)

/** One day of the list in a very narrow window: "Mon 16 · 2 events · New Year". TalkBack reads the words of the grid. */
@Composable
private fun DayItem(day: GridDay, format: CalendarFormat, today: LocalDate, onChoose: () -> Unit) {
    val spoken = format.daySpoken(day, today)
    ShkListItem(
        headline = format.dayRow(day),
        onClick = onChoose,
        selected = day.isChosen,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/** The chosen day under the grid or its row: its heading, which TalkBack announces after a tap on a day, and its rows. */
private fun LazyListScope.dayItems(day: DayRows, format: CalendarFormat, today: LocalDate, onOpen: (Occurrence) -> Unit) {
    item(key = HEADING_KEY) {
        ShkSectionHeader(format.longDay(day.day, today), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    rowsOrNothing(day, format, today, onOpen)
}

/** The rows of [day], or "Nothing on this day." */
private fun LazyListScope.rowsOrNothing(day: DayRows, format: CalendarFormat, today: LocalDate, onOpen: (Occurrence) -> Unit) {
    if (day.holidays.isEmpty() && day.events.isEmpty()) {
        item(key = NOTHING_KEY) { QuietLine(stringResource(R.string.calendar_nothing_on_this_day)) }
    } else {
        rowsOf(day, format, today, onOpen)
    }
}

/** What the list knows the row of [day] by. The rows of its events have more after the day. */
private fun dayKey(day: LocalDate): String = day.toString()

/** The keys of the parts above the rows. No day has them as its key. */
private const val GRID_KEY = "grid"
private const val HEADING_KEY = "heading"
private const val NOTHING_KEY = "nothing"
