package app.shkriuss.feature.trades

import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rows of the list and of Results (docs/apps/trades/spec.md, "Trades" and "Results"). */
class TradesListTest {
    /** A trade, added at [createdAt], whose [fills] were all added at [filledAt]. */
    private fun trade(id: String, vararg fills: FillContent, currency: String = "USD", createdAt: Long = 0, filledAt: Long = 0): TradeLine =
        TradeLine(id, createdAt, asset = id.uppercase(), TradeSums.of(fills.mapIndexed { index, fill -> fill.asFill("$id$index", filledAt) }, currency))

    /** A trade that closed at [time] with the result [minor]. */
    private fun closed(id: String, time: String, minor: Long, currency: String = "USD", createdAt: Long = 0, filledAt: Long = 0): TradeLine {
        val fee = maxOf(-minor, 0)
        val gain = maxOf(minor, 0).toBigDecimal().movePointLeft(if (currency == "JPY") 0 else 2).toPlainString()
        return trade(id, buy("1", "0", "2020-01-01T00:00", fee), sell("1", gain, time), currency = currency, createdAt = createdAt, filledAt = filledAt)
    }

    private fun big(value: Long) = BigInteger.valueOf(value)

    @Test
    fun openTradesComeByTheirLastBuyOrSellAndThoseWithNoneFirst() {
        val rows = TradesRows.of(
            listOf(
                trade("old", buy("10", "1", "2026-11-12T14:05")),
                trade("new", buy("1", "1", "2026-01-01T00:00"), sell("4", "1", "2026-11-12T14:06")),
                trade("none", createdAt = 5),
                trade("newernone", createdAt = 6),
            ),
        )
        assertEquals(listOf("newernone", "none", "new", "old"), rows.open.map { it.id })
        assertEquals(OpenRow("new", "NEW", big(-units("3")), LocalDate.of(2026, 1, 1)), rows.open[2])
        assertEquals(OpenRow("none", "NONE", BigInteger.ZERO, since = null), rows.open[1])
        assertTrue(rows.closed.isEmpty())
        assertFalse(rows.isEmpty)
        assertTrue(TradesRows.of(emptyList()).isEmpty)
    }

    @Test
    fun closedTradesComeByMonthTheNewestFirst() {
        val rows = TradesRows.of(
            listOf(
                closed("november", "2026-11-30T23:59", 1),
                closed("first", "2026-12-01T00:00", 2),
                closed("last", "2026-12-16T10:30", -300, currency = "EUR"),
                closed("yearbefore", "2025-12-16T10:30", 0),
            ),
        )
        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11), YearMonth.of(2025, 12)), rows.closed.map { it.month })
        assertEquals(listOf("last", "first"), rows.closed.first().rows.map { it.id })
        assertEquals(ClosedRow("last", "LAST", LocalDate.of(2026, 12, 16), big(-300), "EUR"), rows.closed.first().rows.first())
        assertTrue(rows.open.isEmpty())
    }

    @Test
    fun atTheSameMinuteTheBuyOrSellAddedLastComesFirstThenById() {
        val time = "2026-12-16T10:30"
        val rows = TradesRows.of(
            listOf(
                closed("d", time, 1, createdAt = 9, filledAt = 1),
                closed("c", time, 1, createdAt = 2, filledAt = 3),
                closed("b", time, 1, createdAt = 1, filledAt = 3),
                closed("a", time, 1, createdAt = 3, filledAt = 4),
            ),
        )
        assertEquals(listOf("a", "c", "b", "d"), rows.closed.single().rows.map { it.id })
    }

    @Test
    fun tradesWithNoBuyOrSellComeByWhenTheyWereAddedThenById() {
        val rows = TradesRows.of(listOf(trade("b", createdAt = 1), trade("a", createdAt = 1), trade("c", createdAt = 2)))
        assertEquals(listOf("c", "a", "b"), rows.open.map { it.id })
    }

    @Test
    fun aYearHasACardForEachCurrencyTheSettingsCurrencyFirst() {
        val trades = listOf(
            closed("a", "2026-12-16T10:30", 500),
            closed("b", "2026-12-17T10:30", -200),
            closed("c", "2026-03-01T10:30", 0),
            closed("d", "2026-03-01T10:30", 7, currency = "JPY"),
            closed("e", "2026-03-01T10:30", 9, currency = "EUR"),
            closed("f", "2025-12-31T23:59", 1_000_000),
            closed("g", "2027-01-01T00:00", 1_000_000, currency = "GEL"),
            trade("h", buy("1", "1", "2025-01-01T00:00")),
            trade("i"),
        )
        val results = YearResults.of(Journal(trades, currency = "JPY"), 2026)
        assertEquals(listOf("JPY", "EUR", "USD"), results.cards.map { it.currency })
        val usd = CurrencyCard("USD", big(300), won = 1, lost = 1, even = 1, feesMinor = big(200))
        assertEquals(usd, results.cards.last())
        assertEquals(3, usd.closed)
        assertEquals("Open trades count whatever the year", 2, results.open)
        assertEquals("The settings currency has no card of its own", listOf("EUR", "JPY", "USD"), YearResults.of(Journal(trades, "GEL"), 2026).cards.map { it.currency })
    }

    @Test
    fun theMonthsHaveTheResultOfEachCurrencyInTheOrderOfTheCards() {
        val trades = listOf(
            closed("a", "2026-12-16T10:30", 500),
            closed("b", "2026-12-17T10:30", -200, currency = "EUR"),
            closed("c", "2026-12-18T10:30", 100),
            closed("d", "2026-03-01T10:30", 7, currency = "EUR"),
        )
        val months = YearResults.of(Journal(trades, "USD"), 2026).months
        assertEquals(
            listOf(
                MonthRow(YearMonth.of(2026, 12), closed = 3, listOf(MonthResult("USD", big(600)), MonthResult("EUR", big(-200)))),
                MonthRow(YearMonth.of(2026, 3), closed = 1, listOf(MonthResult("EUR", big(7)))),
            ),
            months,
        )
    }

    @Test
    fun aYearWithNoClosedTradeHasOnlyTheCountOfOpenOnes() {
        val results = YearResults.of(Journal(listOf(trade("a", BOUGHT)), "USD"), 2026)
        assertEquals(YearResults(open = 1), results)
    }

    @Test
    fun aTradeCountsWholeWhereItClosedAlsoItsEarlierFees() {
        val results = YearResults.of(Journal(listOf(trade("a", buy("1", "1", "2024-05-05T10:00", 300), sell("1", "10", "2026-01-31T10:00", 50))), "USD"), 2026)
        assertEquals(big(350), results.cards.single().feesMinor)
        assertEquals(big(550), results.cards.single().resultMinor)
        assertEquals(YearMonth.of(2026, 1), results.months.single().month)
        assertTrue(YearResults.of(Journal(listOf(trade("a", BOUGHT, SOLD)), "USD"), 2025).cards.isEmpty())
    }
}
