package app.shkriuss.feature.trades

import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth

/** A row under **Open** (docs/apps/trades/spec.md, "Trades", point 2). */
data class OpenRow(
    /** The `id` of the trade. */
    val id: String,
    /** The asset's name. */
    val asset: String,
    /** What is open, in hundred-millionths: "Holds 10" above zero, "Short 10" below it. */
    val held: BigInteger,
    /** The day of its first buy or sell, or null: "No buys or sells yet". */
    val since: LocalDate?,
)

/** A row under **Closed** (docs/apps/trades/spec.md, "Trades", point 3). */
data class ClosedRow(
    /** The `id` of the trade. */
    val id: String,
    /** The asset's name. */
    val asset: String,
    /** "Closed Wed, 16 Dec 2026": the day of its last buy or sell. */
    val closedOn: LocalDate,
    /** The result, in minor units of [currency]. */
    val resultMinor: BigInteger,
    /** The trade's currency. */
    val currency: String,
)

/** The trades that closed in one month, under its heading "December 2026". */
data class ClosedMonth(
    /** The month. */
    val month: YearMonth,
    /** Its trades, the newest first. Never empty. */
    val rows: List<ClosedRow>,
)

/** The rows of Trades (docs/apps/trades/spec.md, "Trades"). A part with no row does not show. */
data class TradesRows(
    /** Under **Open**. */
    val open: List<OpenRow> = emptyList(),
    /** Under **Closed**, the newest month first. */
    val closed: List<ClosedMonth> = emptyList(),
) {
    /** True with no trade at all: "No trades yet. Tap New trade to start." */
    val isEmpty: Boolean
        get() = open.isEmpty() && closed.isEmpty()

    /** How the rows are made. */
    companion object {
        /** The rows of [trades]: by their last buy or sell, the newest first, and an open trade with none before the others. */
        fun of(trades: List<TradeLine>): TradesRows {
            val (closed, open) = trades.sortedWith(NEWEST_FIRST).partition { it.sums.isClosed }
            return TradesRows(
                open = open.map { OpenRow(it.id, it.asset, it.sums.held, it.sums.since) },
                closed = closed.mapNotNull(::closedRowOf).groupBy { YearMonth.from(it.closedOn) }.map { (month, rows) -> ClosedMonth(month, rows) },
            )
        }

        private fun closedRowOf(trade: TradeLine): ClosedRow? {
            val closedOn = trade.sums.closedOn ?: return null
            val result = trade.sums.resultMinor ?: return null
            return ClosedRow(trade.id, trade.asset, closedOn, result, trade.sums.currency)
        }

        /** By the last buy or sell in the order of a trade. Trades with none go by when they were added, then by `id`. */
        private val NEWEST_FIRST: Comparator<TradeLine> =
            compareByDescending(nullsLast(Fill.ORDER)) { trade: TradeLine -> trade.sums.last }
                .thenByDescending { it.createdAt }
                .thenBy { it.id }
    }
}

/** The card of one currency in Results (docs/apps/trades/spec.md, "Results", point 2). */
data class CurrencyCard(
    /** The currency of its amounts. */
    val currency: String,
    /** "Result +1,240.50 USD": the results of its closed trades, in minor units. */
    val resultMinor: BigInteger,
    /** "7 won". */
    val won: Int,
    /** "4 lost". */
    val lost: Int,
    /** "1 even". */
    val even: Int,
    /** "Fees 35.00 USD", in minor units. They are in the result already. */
    val feesMinor: BigInteger,
) {
    /** "12 closed trades". */
    val closed: Int
        get() = won + lost + even
}

/** The result of one currency in one month. */
data class MonthResult(
    /** The currency. */
    val currency: String,
    /** The results of the trades that closed in the month, in minor units. */
    val resultMinor: BigInteger,
)

/** A row under **Months** (docs/apps/trades/spec.md, "Results", point 3). */
data class MonthRow(
    /** "December 2026". */
    val month: YearMonth,
    /** "5 closed trades", of every currency. */
    val closed: Int,
    /** The result of each currency that closed a trade in it, in the order of the cards. */
    val results: List<MonthResult>,
)

/** What Results shows of one year. */
data class YearResults(
    /** A card for each currency with a closed trade: the settings currency first, then by code. None: "No closed trades in 2026." */
    val cards: List<CurrencyCard> = emptyList(),
    /** A row for each month with a closed trade, the latest first. */
    val months: List<MonthRow> = emptyList(),
    /** "2 open trades are not counted.": every open trade, whatever the year. */
    val open: Int = 0,
) {
    /** How the results of a year are made. */
    companion object {
        /** The results of [year] in [journal]. A closed trade counts whole in the month of its last buy or sell. */
        fun of(journal: Journal, year: Int): YearResults {
            val (closed, open) = journal.trades.map { it.sums }.partition { it.isClosed }
            val ofYear = closed.filter { it.closedOn?.year == year }
            val byCurrency = ofYear.groupBy { it.currency }.toSortedMap(compareBy({ it != journal.currency }, { it }))
            val byMonth = ofYear.groupBy { YearMonth.from(it.closedOn) }.toSortedMap(reverseOrder())
            return YearResults(
                cards = byCurrency.map { (currency, trades) -> cardOf(currency, trades) },
                months = byMonth.map { (month, trades) ->
                    MonthRow(
                        month,
                        closed = trades.size,
                        results = byCurrency.keys.mapNotNull { currency ->
                            trades.filter { it.currency == currency }.takeIf { it.isNotEmpty() }?.let { MonthResult(currency, resultOf(it)) }
                        },
                    )
                },
                open = open.size,
            )
        }

        private fun cardOf(currency: String, trades: List<TradeSums>): CurrencyCard {
            val outcomes = trades.mapNotNull { it.resultMinor?.let(Outcome::of) }.groupingBy { it }.eachCount()
            return CurrencyCard(
                currency,
                resultMinor = resultOf(trades),
                won = outcomes[Outcome.WON] ?: 0,
                lost = outcomes[Outcome.LOST] ?: 0,
                even = outcomes[Outcome.EVEN] ?: 0,
                feesMinor = trades.fold(BigInteger.ZERO) { sum, trade -> sum + trade.feesMinor },
            )
        }

        private fun resultOf(trades: List<TradeSums>): BigInteger =
            trades.mapNotNull { it.resultMinor }.fold(BigInteger.ZERO, BigInteger::add)
    }
}
