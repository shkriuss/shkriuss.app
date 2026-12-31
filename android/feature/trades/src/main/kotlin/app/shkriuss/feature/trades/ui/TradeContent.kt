package app.shkriuss.feature.trades.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkCard
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkMenuItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.trades.Fill
import app.shkriuss.feature.trades.Loading
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.Trade
import app.shkriuss.feature.trades.TradeScreen
import app.shkriuss.feature.trades.TradeViewModel

/**
 * One trade, or "Choose a trade." beside the list while none is open
 * (docs/apps/trades/spec.md, "A trade"): its asset in the top bar, with
 * **Edit** and **Delete trade** in the menu; the card with its result or
 * what is open; **Reason** and **Lesson**; its buys and sells, the earliest
 * first; and the floating button **Add a buy or sell**. [onBack] closes
 * it, under 840dp.
 */
@Composable
internal fun TradePane(screen: TradeScreen?, models: TradesModels, format: TradesFormat, snackbar: ShkSnackbarHostState, onBack: (() -> Unit)?) {
    if (screen == null) {
        ShkScreen(snackbarHostState = snackbar) {
            ShkEmptyState(title = stringResource(R.string.trades_choose), modifier = Modifier.weight(1f))
        }
        return
    }
    val trade = screen.trade
    // While the database cannot be read, the top bar keeps the name it showed.
    var title by remember { mutableStateOf("") }
    if (trade != null) title = trade.asset
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = title, onBack = onBack, menuItems = if (trade == null) emptyList() else tradeMenu(trade, models)) },
        floatingActionButton = {
            AddButton(R.string.trades_add_fill, onClick = { models.fillForm.openNew(screen.id) }, onHeight = { buttonHeight = it })
        },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        when {
            screen.loading == Loading.FAILED -> ShkErrorState(
                title = stringResource(R.string.trades_could_not_open),
                modifier = Modifier.weight(1f).padding(bottom = room),
            )
            trade != null -> {
                val edit = { models.tradeForm.open(trade.id) }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    item(key = CARD_KEY) { SumsCard(format.cardTitle(trade.sums), format.cardLines(trade.sums), format.cardSpoken(trade.sums)) }
                    item(key = REASON_KEY) { TradeTextCard(R.string.trades_reason, trade.reason, R.string.trades_no_reason, edit) }
                    item(key = LESSON_KEY) { TradeTextCard(R.string.trades_lesson, trade.lesson, R.string.trades_no_lesson, edit) }
                    // With none, the card says so already.
                    if (trade.fills.isNotEmpty()) item(key = FILLS_KEY) { ShkSectionHeader(stringResource(R.string.trades_fills)) }
                    items(trade.fills, key = { it.id }) { fill ->
                        FillItem(fill, trade.currency, format, onEdit = { models.fillForm.openEdit(trade.id, fill.id) })
                    }
                    roomForButton(room)
                }
            }
        }
    }
}

/** The menu of a trade: **Edit** and **Delete trade**. */
@Composable
private fun tradeMenu(trade: Trade, models: TradesModels): List<ShkMenuItem> = listOf(
    ShkMenuItem(text = stringResource(R.string.trades_edit), onClick = { models.tradeForm.open(trade.id) }),
    ShkMenuItem(text = stringResource(R.string.trades_delete_trade), onClick = models.trade::delete, destructive = true),
)

/** **Reason** or **Lesson**: the [heading], and a card with the [text], or with the words [none] while nothing is written. A tap on it edits the trade. */
@Composable
private fun TradeTextCard(@StringRes heading: Int, text: String, @StringRes none: Int, onEdit: () -> Unit) {
    ShkSectionHeader(stringResource(heading))
    ShkCard(onClick = onEdit, modifier = Modifier.actionName(stringResource(R.string.trades_edit), onEdit)) {
        if (text.isEmpty()) ShkText(stringResource(none), color = ShkTheme.colors.textSecondary) else ShkText(text)
    }
}

/** One buy or sell: "Bought 10 at 100.00 USD", under it "Thu, 12 Nov 2026, 14:05 · Fee 1.00 USD", and its value at the end. A tap edits it. */
@Composable
private fun FillItem(fill: Fill, currency: String, format: TradesFormat, onEdit: () -> Unit) {
    ShkListItem(
        headline = format.fillTitle(fill, currency),
        supportingText = format.fillLine(fill, currency),
        trailingText = format.fillValue(fill, currency),
        onClick = onEdit,
        modifier = Modifier.spokenRow(format.fillSpoken(fill, currency), stringResource(R.string.trades_edit), onEdit),
    )
}

/**
 * The question of **Delete trade**, "Delete the trade AAPL?", with "Its 2
 * buys and sells are deleted too." or "It has no buys or sells.", and
 * **Delete** and **Cancel**. Delete closes it at the first press.
 */
@Composable
internal fun DeleteTradeDialog(trade: Trade, model: TradeViewModel, format: TradesFormat) {
    ShkDialog(
        title = format.deleteQuestion(trade.asset),
        text = format.deleteText(trade.fills.size),
        confirmAction = ShkDialogAction(text = stringResource(R.string.trades_delete), onClick = model::confirmDelete, destructive = true),
        dismissAction = ShkDialogAction(text = stringResource(R.string.trades_cancel), onClick = model::keep),
        onDismissRequest = model::keep,
    )
}

/** The keys of the parts of a trade above its buys and sells. None of them has one as its `id`. */
private const val CARD_KEY = "card"
private const val REASON_KEY = "reason"
private const val LESSON_KEY = "lesson"
private const val FILLS_KEY = "fills"
