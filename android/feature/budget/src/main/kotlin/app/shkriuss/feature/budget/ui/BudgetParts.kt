package app.shkriuss.feature.budget.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkTopBarAction
import app.shkriuss.feature.budget.EntryRow
import app.shkriuss.feature.budget.MonthBar
import app.shkriuss.feature.budget.R

/**
 * The top bar of Month and Entries (docs/apps/budget/spec.md, "The month
 * bar"): the shown month with its year, "December 2026", and the actions
 * **Previous month** and **Next month**, each off at its end of the
 * months. TalkBack announces the new month after a move. [bar] is null
 * while the database cannot be read: the bar keeps the month it showed,
 * or else [title], and the actions do not show. [menuItems] go in its
 * menu.
 */
@Composable
internal fun MonthTopBar(
    bar: MonthBar?,
    title: String,
    format: BudgetFormat,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    menuItems: List<ShkMenuItem> = emptyList(),
) {
    // While the database cannot be read, the top bar keeps the month it showed.
    var shown by remember { mutableStateOf(bar) }
    if (bar != null) shown = bar
    val actions = if (bar == null) {
        emptyList()
    } else {
        listOf(
            ShkTopBarAction(
                icon = painterResource(R.drawable.budget_icon_previous),
                label = stringResource(R.string.budget_previous_month),
                onClick = onPrevious,
                enabled = bar.hasPrevious,
            ),
            ShkTopBarAction(
                icon = painterResource(R.drawable.budget_icon_next),
                label = stringResource(R.string.budget_next_month),
                onClick = onNext,
                enabled = bar.hasNext,
            ),
        )
    }
    ShkTopBar(
        title = shown?.let { format.month(it.month) } ?: title,
        actions = actions,
        menuItems = menuItems,
        announceTitle = true,
    )
}

/** The text button **This month**, under the top bar while another month shows. */
@Composable
internal fun ThisMonthButton(bar: MonthBar?, onClick: () -> Unit) {
    if (bar == null || bar.isThisMonth) return
    ShkTextButton(text = stringResource(R.string.budget_this_month), onClick = onClick)
}

/**
 * One entry, on Entries or in a category (docs/apps/budget/spec.md,
 * "Entries", point 3, and "A category", point 4): [headline], the
 * category's name or the date, with the note under it and the amount at
 * the end, "12.50 GEL" or "+3,000.00 GEL". A tap calls [onEdit].
 *
 * TalkBack reads it as one item, [spokenFirst] then the note and the
 * amount, "Food, Lunch, spent 12.50 Georgian laris", and offers "Edit".
 */
@Composable
internal fun EntryItem(headline: String, spokenFirst: String, row: EntryRow, format: BudgetFormat, onEdit: () -> Unit) {
    val entry = row.entry
    val spoken = format.entrySpoken(spokenFirst, entry)
    val edit = stringResource(R.string.budget_edit)
    ShkListItem(
        headline = headline,
        supportingText = entry.note.takeIf { it.isNotEmpty() },
        trailingText = format.entryAmount(entry),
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

/** One field of the form, or a setting, with its [value] under its [name]. TalkBack reads both: "Category, Food". */
@Composable
internal fun FieldItem(name: String, value: String, onClick: (() -> Unit)?, spokenValue: String = value) {
    val spoken = stringResource(R.string.budget_field_spoken, name, spokenValue)
    ShkListItem(
        headline = name,
        supportingText = value,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/** Words that refuse a field, or say that a save failed, in the error colour. A live region, so TalkBack announces them when they appear. */
@Composable
internal fun ErrorLine(text: String) {
    ShkText(
        text = text,
        color = ShkTheme.colors.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Room under the last row of a list, so it can scroll clear of the floating button. */
internal fun LazyListScope.roomForButton(height: Dp) {
    item(key = ROOM_FOR_BUTTON) { Spacer(Modifier.height(height)) }
}

/** The key of the room under the last row. No record has it as its `id`. */
private const val ROOM_FOR_BUTTON = "room-for-button"
