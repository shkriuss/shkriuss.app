package app.shkriuss.feature.budget.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.design.ShkCard
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkListDetailScaffold
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkWindowWidth
import app.shkriuss.feature.budget.CategoryKey
import app.shkriuss.feature.budget.CategoryLine
import app.shkriuss.feature.budget.CategoryRow
import app.shkriuss.feature.budget.CategoryScreen
import app.shkriuss.feature.budget.CategoryViewModel
import app.shkriuss.feature.budget.CurrencyCard
import app.shkriuss.feature.budget.DeleteCategoryQuestion
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.MonthScreen
import app.shkriuss.feature.budget.NO_CATEGORY
import app.shkriuss.feature.budget.Progress
import app.shkriuss.feature.budget.R

/**
 * Month and one category open (docs/apps/budget/spec.md, "Month" and "A
 * category"), by the width of the window:
 *
 * - Under 840dp, Month alone, and a tapped category in its place, with
 *   Back.
 * - From 840dp, `ShkListDetailScaffold`: Month, 360dp wide, with the open
 *   category marked, and the open category beside it, or "Choose a
 *   category."
 *
 * The question of **Delete category** is drawn over both. The [snackbar]
 * shows on the screen in front: the open category, or Month once it
 * closes, and beside Month from 840dp.
 */
@Composable
internal fun MonthContent(models: BudgetModels, snackbar: ShkSnackbarHostState, windowWidth: ShkWindowWidth = ShkWindowWidth.current) {
    val month by models.month.state.collectAsState()
    val category by models.category.state.collectAsState()
    val format = rememberBudgetFormat()
    val twoPanes = windowWidth == ShkWindowWidth.Expanded
    ShkListDetailScaffold(
        detailOpen = category.key != null,
        onCloseDetail = models.category::close,
        list = {
            MonthPane(
                screen = month,
                models = models,
                format = format,
                openKey = category.key.takeIf { twoPanes },
                // In one pane, Month shows only while no category is open, and has the snackbar then.
                snackbar = snackbar.takeIf { !twoPanes },
            )
        },
        detail = { onBack ->
            // Each category opens at its top, with a state of its own. A string, so the saved state outlives the process.
            key(category.key?.let { "${it.kind.name}/${it.id}" }) { CategoryPane(category, models, format, snackbar, onBack) }
        },
        windowWidth = windowWidth,
    )
    category.question?.let { DeleteCategoryDialog(it, models.category, format) }
}

/**
 * Month: the month bar, a card for each currency, the sections
 * **Spending** and **Income**, and the floating button **Add an entry**.
 * A section with no row does not show (the owner's decision). From 840dp
 * the category open beside it, [openKey], is marked.
 */
@Composable
private fun MonthPane(
    screen: MonthScreen,
    models: BudgetModels,
    format: BudgetFormat,
    openKey: CategoryKey?,
    snackbar: ShkSnackbarHostState?,
) {
    val month = models.month
    var buttonHeight by remember { mutableIntStateOf(0) }
    val newCategory = stringResource(R.string.budget_new_category)
    ShkScreen(
        topBar = {
            MonthTopBar(
                bar = screen.bar,
                title = stringResource(R.string.budget_month),
                format = format,
                onPrevious = month::previousMonth,
                onNext = month::nextMonth,
                menuItems = listOf(ShkMenuItem(text = newCategory, onClick = models.categoryDialog::openNew)),
            )
        },
        floatingActionButton = {
            AddEntryButton(onClick = { screen.newEntry?.let(models.form::openNew) }, onHeight = { buttonHeight = it })
        },
        snackbarHostState = snackbar,
    ) {
        ThisMonthButton(screen.bar, month::thisMonth)
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        // A state ends above the floating button, so that its words, scrolled to, are not under it.
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        val bar = screen.bar
        when {
            !screen.loaded -> Unit
            screen.failed || bar == null -> ShkErrorState(title = stringResource(R.string.budget_could_not_open), modifier = stateSpace)
            screen.isEmpty -> ShkEmptyState(
                title = stringResource(R.string.budget_month_empty_title, format.month(bar.month)),
                body = stringResource(R.string.budget_month_empty_body),
                modifier = stateSpace,
            )
            else -> {
                val spending = stringResource(R.string.budget_spending)
                val income = stringResource(R.string.budget_income)
                val noCategory = stringResource(R.string.budget_no_category)
                val item: @Composable (CategoryRow) -> Unit = { row ->
                    CategoryItem(
                        row = row,
                        noCategory = noCategory,
                        format = format,
                        selected = openKey?.id == row.categoryId && openKey.kind == row.kind,
                        onOpen = { models.category.open(CategoryKey(row.categoryId, row.kind)) },
                    )
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(screen.cards, key = { "card-${it.currency}" }) { card -> CurrencyCardItem(card, format) }
                    categorySection(spending, Kind.SPENDING, screen.sections.spending, item)
                    categorySection(income, Kind.INCOME, screen.sections.income, item)
                    roomForButton(room)
                }
            }
        }
    }
}

/**
 * A section of Month under its [heading]: [rows], each a [CategoryItem].
 * With no row, none at all (the owner's decision). The keys hold the
 * [kind], because No category can be in both sections.
 */
private fun LazyListScope.categorySection(heading: String, kind: Kind, rows: List<CategoryRow>, item: @Composable (CategoryRow) -> Unit) {
    if (rows.isEmpty()) return
    item(key = "section-${kind.name}") { ShkSectionHeader(heading) }
    items(rows, key = { "${kind.name}-${it.categoryId}" }) { item(it) }
}

/**
 * The card of one currency: "Spent 1,240.50 GEL" and "Income 3,000.00
 * GEL", or "Nothing spent" and "Nothing received". TalkBack reads it as
 * one item: "Georgian lari, spent 1,240.50 Georgian laris, received
 * 3,000.00 Georgian laris".
 */
@Composable
private fun CurrencyCardItem(card: CurrencyCard, format: BudgetFormat) {
    val spoken = format.cardSpoken(card)
    ShkCard(
        modifier = Modifier
            .padding(top = ShkSpacing.Small)
            .clearAndSetSemantics { contentDescription = spoken },
    ) {
        ShkText(text = format.cardSpent(card), style = ShkTextStyle.Subtitle)
        ShkText(text = format.cardIncome(card), color = ShkTheme.colors.textSecondary)
    }
}

/**
 * One row of a section: the category's name, or "No category", with its
 * line under it and, against a limit, the bar, full when over. TalkBack
 * reads it as one item, "Food, spent 320.50 of 500.00 Georgian laris,
 * 179.50 left", and the bar is not a second one.
 */
@Composable
private fun CategoryItem(row: CategoryRow, noCategory: String, format: BudgetFormat, selected: Boolean, onOpen: () -> Unit) {
    val name = row.category?.name ?: noCategory
    val spoken = format.lineSpoken(name, row.line, row.kind)
    ShkListItem(
        headline = name,
        supportingText = format.line(row.line, row.kind),
        onClick = onOpen,
        selected = selected,
        progress = progressOf(row.line),
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/** The bar of a line against a limit, from 0 to 1, or null for a line without one. */
private fun progressOf(line: CategoryLine): Float? = (line as? CategoryLine.AgainstLimit)?.let { it.progress.toFloat() / Progress.FULL }

/**
 * One category, or No category, or "Choose a category." beside Month
 * while none is open: its name in the top bar, with **Rename** and
 * **Delete category** in its menu except on No category; its line and
 * bar; for a spending category the row **Limit**; its entries of the
 * shown month, the latest day first; and the floating button **Add an
 * entry**, which opens the form of its kind in it. [onBack] closes it,
 * under 840dp.
 */
@Composable
private fun CategoryPane(
    screen: CategoryScreen,
    models: BudgetModels,
    format: BudgetFormat,
    snackbar: ShkSnackbarHostState,
    onBack: (() -> Unit)?,
) {
    val key = screen.key
    if (key == null) {
        ShkScreen(snackbarHostState = snackbar) {
            ShkEmptyState(title = stringResource(R.string.budget_choose_category), modifier = Modifier.weight(1f))
        }
        return
    }
    // While the database cannot be read, the top bar keeps the name it showed.
    var title by remember(key) { mutableStateOf("") }
    screen.category?.let { title = it.name }
    if (key.id == NO_CATEGORY) title = stringResource(R.string.budget_no_category)
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = title, onBack = onBack, menuItems = categoryMenu(screen, models)) },
        floatingActionButton = {
            AddEntryButton(onClick = { screen.newEntry?.let(models.form::openNew) }, onHeight = { buttonHeight = it })
        },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        val line = screen.line
        when {
            !screen.loaded -> Unit
            screen.failed || line == null -> ShkErrorState(
                title = stringResource(R.string.budget_could_not_open),
                modifier = Modifier.weight(1f).padding(bottom = room),
            )
            else -> {
                val clock by models.now.reading.collectAsState()
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    item(key = HEAD_KEY) {
                        ShkListItem(
                            headline = format.line(line, key.kind),
                            progress = progressOf(line),
                            modifier = Modifier.semantics { contentDescription = format.lineSpoken(title, line, key.kind) },
                        )
                    }
                    val category = screen.category
                    val limit = screen.limit
                    if (category != null && limit != null) {
                        item(key = LIMIT_KEY) {
                            val open = { models.limitDialog.open(category, screen.month, limit.money, screen.currency) }
                            val spoken = format.limitSpoken(limit)
                            ShkListItem(
                                headline = stringResource(R.string.budget_limit),
                                supportingText = format.limitLines(limit).joinToString("\n"),
                                onClick = open.takeIf { limit.canChange },
                                modifier = Modifier.semantics { contentDescription = spoken },
                            )
                        }
                    }
                    if (screen.days.isEmpty()) {
                        item(key = NO_ENTRIES_KEY) {
                            ShkEmptyState(
                                title = stringResource(R.string.budget_no_entries, format.month(screen.month)),
                                modifier = Modifier.fillMaxWidth().padding(vertical = ShkSpacing.ExtraLarge),
                            )
                        }
                    }
                    val year = clock.today.year
                    screen.days.forEach { day ->
                        items(day.rows, key = { it.entry.id }) { row ->
                            EntryItem(
                                headline = format.shortDay(day.day, year),
                                spokenFirst = format.longDay(day.day, year),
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

/** The menu of a category: **Rename** and **Delete category**, except on No category. */
@Composable
private fun categoryMenu(screen: CategoryScreen, models: BudgetModels): List<ShkMenuItem> {
    val rename = stringResource(R.string.budget_rename)
    val delete = stringResource(R.string.budget_delete_category)
    val category = screen.category?.takeIf { screen.canRenameAndDelete } ?: return emptyList()
    return listOf(
        ShkMenuItem(text = rename, onClick = { models.categoryDialog.openRename(category) }),
        ShkMenuItem(text = delete, onClick = models.category::askDelete, destructive = true),
    )
}

/** The floating button **Add an entry**. [onHeight] gets its height, so the end of a list can scroll clear of it. */
@Composable
internal fun AddEntryButton(onClick: () -> Unit, onHeight: (Int) -> Unit) {
    ShkExtendedFloatingActionButton(
        text = stringResource(R.string.budget_add_entry),
        icon = painterResource(R.drawable.budget_icon_add),
        onClick = onClick,
        modifier = Modifier.onSizeChanged { onHeight(it.height) },
    )
}

/**
 * The question of **Delete category**, "Delete the category Food?", with
 * "Its 23 entries stay, under No category." or "It has no entries.", and
 * **Delete** and **Cancel**. Delete closes it at the first press.
 */
@Composable
private fun DeleteCategoryDialog(question: DeleteCategoryQuestion, model: CategoryViewModel, format: BudgetFormat) {
    val count = question.entryCount
    ShkDialog(
        title = stringResource(R.string.budget_delete_category_question, question.category.name),
        text = if (count == 0) {
            stringResource(R.string.budget_delete_category_none)
        } else {
            pluralStringResource(R.plurals.budget_delete_category_entries, count, format.number(count))
        },
        confirmAction = ShkDialogAction(text = stringResource(R.string.budget_delete), onClick = model::confirmDelete, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.budget_cancel), onClick = model::cancelDelete),
        onDismissRequest = model::cancelDelete,
    )
}

/** The keys of the parts of a category above and among its entries. No entry has them as its `id`. */
private const val HEAD_KEY = "head"
private const val LIMIT_KEY = "limit"
private const val NO_ENTRIES_KEY = "no-entries"
