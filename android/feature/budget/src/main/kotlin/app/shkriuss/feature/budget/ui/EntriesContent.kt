package app.shkriuss.feature.budget.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.feature.budget.R

/**
 * Entries (docs/apps/budget/spec.md, "Entries"): the month bar, and the
 * entries of the shown month, the latest day first, each day under its
 * heading, "Wednesday 16 December", with the year when it is not this
 * year. A row has the category's name or "No category", the note under
 * it and the amount at the end; a tap opens the form. One list at every
 * width, and the floating button **Add an entry**, as on Month. The
 * [snackbar] shows on it.
 */
@Composable
internal fun EntriesContent(models: BudgetModels, snackbar: ShkSnackbarHostState) {
    val screen by models.entries.state.collectAsState()
    val entries = models.entries
    val format = rememberBudgetFormat()
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = {
            MonthTopBar(
                bar = screen.bar,
                title = stringResource(R.string.budget_entries),
                format = format,
                onPrevious = entries::previousMonth,
                onNext = entries::nextMonth,
            )
        },
        floatingActionButton = {
            AddEntryButton(onClick = { screen.newEntry?.let(models.form::openNew) }, onHeight = { buttonHeight = it })
        },
        snackbarHostState = snackbar,
    ) {
        ThisMonthButton(screen.bar, entries::thisMonth)
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        // A state ends above the floating button, so that its words, scrolled to, are not under it.
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        val bar = screen.bar
        when {
            !screen.loaded -> Unit
            screen.failed || bar == null -> ShkErrorState(title = stringResource(R.string.budget_could_not_open), modifier = stateSpace)
            screen.days.isEmpty() -> ShkEmptyState(
                title = stringResource(R.string.budget_no_entries, format.month(bar.month)),
                modifier = stateSpace,
            )
            else -> {
                val noCategory = stringResource(R.string.budget_no_category)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    screen.days.forEach { day ->
                        item(key = day.day.toString()) { ShkSectionHeader(format.longDay(day.day, screen.thisYear)) }
                        items(day.rows, key = { it.entry.id }) { row ->
                            val name = row.category?.name ?: noCategory
                            EntryItem(
                                headline = name,
                                spokenFirst = name,
                                row = row,
                                format = format,
                                onEdit = { models.form.openEdit(row) },
                            )
                        }
                    }
                    roomForButton(room)
                }
            }
        }
    }
}
