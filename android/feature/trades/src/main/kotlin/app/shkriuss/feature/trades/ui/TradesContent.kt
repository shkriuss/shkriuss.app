package app.shkriuss.feature.trades.ui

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListDetailScaffold
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkWindowWidth
import app.shkriuss.feature.trades.ClosedRow
import app.shkriuss.feature.trades.Loading
import app.shkriuss.feature.trades.OpenRow
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.TradesRows
import app.shkriuss.feature.trades.TradesScreen

/**
 * The list of trades and one trade open (docs/apps/trades/spec.md, "Trades"
 * and "A trade"), by the width of the window:
 *
 * - Under 840dp, the list alone, and a tapped trade in its place, with
 *   Back.
 * - From 840dp, `ShkListDetailScaffold`: the list, 360dp wide, with the
 *   open trade marked, and the open trade beside it, or "Choose a trade."
 *
 * The question of **Delete trade** is drawn over both. The [snackbar]
 * shows on the screen in front: the open trade, or the list once it
 * closes, and beside the list from 840dp. It is null while a sheet has it.
 */
@Composable
internal fun TradesContent(models: TradesModels, snackbar: ShkSnackbarHostState?, windowWidth: ShkWindowWidth = ShkWindowWidth.current) {
    val list by models.trades.state.collectAsState()
    val open by models.trade.state.collectAsState()
    val format = rememberTradesFormat()
    val twoPanes = windowWidth == ShkWindowWidth.Expanded
    ShkListDetailScaffold(
        detailOpen = open != null,
        onCloseDetail = models.trade::close,
        list = {
            ListPane(
                screen = list,
                models = models,
                format = format,
                openId = open?.id.takeIf { twoPanes },
                // In one pane, the list shows only while no trade is open, and has the snackbar then.
                snackbar = snackbar?.takeIf { !twoPanes },
            )
        },
        detail = { onBack ->
            // Each trade opens at its top, with a state of its own.
            key(open?.id) { TradePane(open, models, format, snackbar, onBack) }
        },
        windowWidth = windowWidth,
    )
    open?.trade?.takeIf { open?.asksDelete == true }?.let { DeleteTradeDialog(it, models.trade, format) }
}

/**
 * The list: the parts **Open** and **Closed**, the closed trades by month,
 * and the floating button **New trade**. A part with no trade is left out.
 * From 840dp the trade open beside it, [openId], is marked.
 */
@Composable
private fun ListPane(screen: TradesScreen, models: TradesModels, format: TradesFormat, openId: String?, snackbar: ShkSnackbarHostState?) {
    var buttonHeight by remember { mutableIntStateOf(0) }
    ShkScreen(
        topBar = { ShkTopBar(title = stringResource(R.string.trades_trades)) },
        floatingActionButton = { AddButton(R.string.trades_new_trade, onClick = models::openNewTrade, onHeight = { buttonHeight = it }) },
        snackbarHostState = snackbar,
    ) {
        val room = with(LocalDensity.current) { buttonHeight.toDp() } + ShkSpacing.Large
        // A state ends above the floating button, so that its words, scrolled to, are not under it.
        val stateSpace = Modifier.weight(1f).padding(bottom = room)
        when (screen.loading) {
            Loading.WAITS -> Unit
            Loading.FAILED -> ShkErrorState(title = stringResource(R.string.trades_could_not_open), modifier = stateSpace)
            Loading.DONE -> if (screen.rows.isEmpty) {
                ShkEmptyState(
                    title = stringResource(R.string.trades_empty_title),
                    body = stringResource(R.string.trades_empty_body),
                    modifier = stateSpace,
                )
            } else {
                val openHeading = stringResource(R.string.trades_open)
                val closedHeading = stringResource(R.string.trades_closed)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    tradesRows(screen.rows, openHeading, closedHeading, format, openId, models.trade::open)
                    roomForButton(room)
                }
            }
        }
    }
}

/** The rows of the list, each part and each month under its heading. */
private fun LazyListScope.tradesRows(
    rows: TradesRows,
    openHeading: String,
    closedHeading: String,
    format: TradesFormat,
    openId: String?,
    onOpen: (String) -> Unit,
) {
    if (rows.open.isNotEmpty()) {
        item(key = OPEN_KEY) { ShkSectionHeader(openHeading) }
        items(rows.open, key = { it.id }) { row -> OpenItem(row, format, selected = row.id == openId, onOpen = { onOpen(row.id) }) }
    }
    if (rows.closed.isNotEmpty()) {
        item(key = CLOSED_KEY) { ShkSectionHeader(closedHeading) }
        rows.closed.forEach { month ->
            item(key = month.month.toString()) { MonthHeading(format.month(month.month)) }
            items(month.rows, key = { it.id }) { row -> ClosedItem(row, format, selected = row.id == openId, onOpen = { onOpen(row.id) }) }
        }
    }
}

/** An open trade: its asset, and under it "Holds 10 · since Thu, 12 Nov 2026". */
@Composable
private fun OpenItem(row: OpenRow, format: TradesFormat, selected: Boolean, onOpen: () -> Unit) {
    ShkListItem(
        headline = row.asset,
        supportingText = format.openLine(row),
        onClick = onOpen,
        selected = selected,
        modifier = Modifier.spokenRow(format.openSpoken(row), stringResource(R.string.trades_open_action), onOpen),
    )
}

/** A closed trade: its asset, under it "Closed Wed, 16 Dec 2026", and at the end its result, "+120.50 USD". */
@Composable
private fun ClosedItem(row: ClosedRow, format: TradesFormat, selected: Boolean, onOpen: () -> Unit) {
    ShkListItem(
        headline = row.asset,
        supportingText = format.closedOn(row.closedOn),
        trailingText = format.result(row.resultMinor, row.currency),
        onClick = onOpen,
        selected = selected,
        modifier = Modifier.spokenRow(format.closedSpoken(row), stringResource(R.string.trades_open_action), onOpen),
    )
}

/** The heading of a month under **Closed**, "December 2026". It is smaller than that of its part, and TalkBack reads it as a heading too. */
@Composable
private fun MonthHeading(month: String) {
    ShkText(
        text = month,
        style = ShkTextStyle.Label,
        color = ShkTheme.colors.textSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = ShkSpacing.Small, bottom = ShkSpacing.ExtraSmall)
            .semantics { heading() },
    )
}

/** The keys of the headings of the two parts. No trade has them as its `id`, and no month looks like them. */
private const val OPEN_KEY = "open"
private const val CLOSED_KEY = "closed"
