package app.shkriuss.feature.trades.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkTopBarAction
import app.shkriuss.feature.trades.Loading
import app.shkriuss.feature.trades.MonthRow
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.ResultsViewModel
import app.shkriuss.feature.trades.YearBar
import app.shkriuss.feature.trades.YearResults

/**
 * Results (docs/apps/trades/spec.md, "Results"): the shown year in the top
 * bar, a card for each currency with a closed trade in it, a row for each
 * month with one, and how many open trades are not counted. One column at
 * every width. The top bar stays while the database cannot be read: a move
 * reads again.
 */
@Composable
internal fun ResultsContent(model: ResultsViewModel, snackbar: ShkSnackbarHostState?) {
    val screen by model.state.collectAsState()
    val format = rememberTradesFormat()
    ShkScreen(topBar = { YearTopBar(screen.bar, model, format) }, snackbarHostState = snackbar) {
        if (!screen.bar.isThisYear) ShkTextButton(text = stringResource(R.string.trades_this_year), onClick = model::thisYear)
        val results = screen.results
        when (screen.loading) {
            Loading.WAITS -> Unit
            Loading.FAILED -> ShkErrorState(title = stringResource(R.string.trades_could_not_open), modifier = Modifier.weight(1f))
            Loading.DONE -> if (results.cards.isEmpty()) {
                ShkEmptyState(
                    title = format.noneClosed(screen.bar.year),
                    body = format.openNotCounted(results.open),
                    modifier = Modifier.weight(1f),
                )
            } else {
                YearColumn(results, format, Modifier.weight(1f))
            }
        }
    }
}

/** The shown year, "2026", which TalkBack announces after a move, and **Previous year** and **Next year**, each off at its end of the years. */
@Composable
private fun YearTopBar(bar: YearBar, model: ResultsViewModel, format: TradesFormat) {
    ShkTopBar(
        title = format.year(bar.year),
        actions = listOf(
            ShkTopBarAction(
                icon = painterResource(R.drawable.trades_icon_previous),
                label = stringResource(R.string.trades_previous_year),
                onClick = model::previous,
                enabled = bar.hasPrevious,
            ),
            ShkTopBarAction(
                icon = painterResource(R.drawable.trades_icon_next),
                label = stringResource(R.string.trades_next_year),
                onClick = model::next,
                enabled = bar.hasNext,
            ),
        ),
        announceTitle = true,
    )
}

/** The cards, the months and the count of open trades of a year with a closed trade. */
@Composable
private fun YearColumn(results: YearResults, format: TradesFormat, modifier: Modifier) {
    val months = stringResource(R.string.trades_months)
    LazyColumn(modifier.fillMaxWidth()) {
        items(results.cards, key = { "card-${it.currency}" }) { card ->
            SumsCard(
                title = format.cardResult(card),
                lines = listOf(format.outcomes(card), format.fees(card.feesMinor, card.currency)),
                spoken = format.cardSpoken(card),
            )
        }
        item(key = "months") { ShkSectionHeader(months) }
        items(results.months, key = { it.month.toString() }) { MonthItem(it, format) }
        format.openNotCounted(results.open)?.let { line ->
            item(key = "open") {
                ShkText(line, color = ShkTheme.colors.textSecondary, modifier = Modifier.padding(vertical = ShkSpacing.Large))
            }
        }
    }
}

/** One month: "December 2026", "5 closed trades" and "+320.00 USD · −12.00 EUR". A tap on it does nothing. */
@Composable
private fun MonthItem(row: MonthRow, format: TradesFormat) {
    val spoken = format.monthSpoken(row)
    ShkListItem(
        headline = format.month(row.month),
        supportingText = format.monthLines(row).joinToString("\n"),
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}
