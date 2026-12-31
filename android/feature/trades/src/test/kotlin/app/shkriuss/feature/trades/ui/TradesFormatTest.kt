package app.shkriuss.feature.trades.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.money.Money
import app.shkriuss.feature.trades.BOUGHT
import app.shkriuss.feature.trades.ClosedRow
import app.shkriuss.feature.trades.CurrencyCard
import app.shkriuss.feature.trades.FillContent
import app.shkriuss.feature.trades.MonthResult
import app.shkriuss.feature.trades.MonthRow
import app.shkriuss.feature.trades.OpenRow
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.SOLD
import app.shkriuss.feature.trades.TradeSums
import app.shkriuss.feature.trades.asFill
import app.shkriuss.feature.trades.buy
import app.shkriuss.feature.trades.sell
import app.shkriuss.feature.trades.units
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * How Trades' screens write results, prices, quantities, dates and counts,
 * and what TalkBack reads for them (docs/apps/trades/spec.md, "Screens" and
 * "TalkBack"), in British English, whose dates are those of the spec's
 * examples.
 */
@RunWith(RobolectricTestRunner::class)
class TradesFormatTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val format = TradesFormat(resources, Locale.UK, is24Hour = true)

    @Test
    fun aDateHasItsYearAndATimeFollowsThePhonesClock() {
        assertEquals("Wed, 16 Dec 2026", format.date(LocalDate.of(2026, 12, 16)))
        assertEquals("December 2026", format.month(YearMonth.of(2026, 12)))
        assertEquals("2026", format.year(2026))
        assertEquals("14:05", format.time(LocalTime.of(14, 5)))
        val twelveHours = TradesFormat(resources, Locale.US, is24Hour = false).time(LocalTime.of(14, 5))
        assertEquals("2:05 PM", twelveHours.replace('\u202F', ' '))
    }

    @Test
    fun aResultHasItsSignAndTalkBackReadsItInWords() {
        assertEquals("+1,240.50 USD", format.result(124_050.toBigInteger(), "USD"))
        assertEquals("\u221235.00 USD", format.result((-3_500).toBigInteger(), "USD"))
        assertEquals("0.00 USD", format.result(BigInteger.ZERO, "USD"))
        assertEquals("+1,250 JPY", format.result(1_250.toBigInteger(), "JPY"))

        assertSpoken("gain of 1,240.50 US dollars", format.resultSpoken(124_050.toBigInteger(), "USD"))
        assertSpoken("loss of 35.00 US dollars", format.resultSpoken((-3_500).toBigInteger(), "USD"))
        assertSpoken("even, 0.00 US dollars", format.resultSpoken(BigInteger.ZERO, "USD"))
    }

    @Test
    fun anOpenTradeSaysWhatItHoldsOrIsShortOfAndSinceWhen() {
        val since = LocalDate.of(2026, 11, 12)
        val holds = OpenRow("a", "AAPL", units("10").toBigInteger(), since)
        assertEquals("Holds 10 · since Thu, 12 Nov 2026", format.openLine(holds))
        assertSpoken("AAPL, holds 10 since Thursday, 12 November 2026", format.openSpoken(holds))

        val short = holds.copy(held = -units("1234.5").toBigInteger())
        assertEquals("Short 1,234.5 · since Thu, 12 Nov 2026", format.openLine(short))
        assertSpoken("AAPL, short 1,234.5 since Thursday, 12 November 2026", format.openSpoken(short))

        val none = OpenRow("a", "AAPL", BigInteger.ZERO, since = null)
        assertEquals("No buys or sells yet", format.openLine(none))
        assertSpoken("AAPL, no buys or sells yet", format.openSpoken(none))
    }

    @Test
    fun aClosedTradeIsReadWithItsDayAndItsResult() {
        val row = ClosedRow("a", "AAPL", LocalDate.of(2026, 12, 16), 12_050.toBigInteger(), "USD")
        assertEquals("Closed Wed, 16 Dec 2026", format.closedOn(row.closedOn))
        assertSpoken("AAPL, closed Wednesday, 16 December 2026, gain of 120.50 US dollars", format.closedSpoken(row))
    }

    @Test
    fun theCardOfAClosedTradeSaysItsResultFirst() {
        val sums = sums(BOUGHT, SOLD)
        assertEquals("Result +120.50 USD", format.cardTitle(sums))
        assertEquals(
            listOf("Closed Wed, 16 Dec 2026", "Bought 10 for 1,000.00 USD", "Sold 10 for 1,122.50 USD", "Fees 2.00 USD"),
            format.cardLines(sums),
        )
        assertSpoken(
            "Result, gain of 120.50 US dollars, closed Wednesday, 16 December 2026, bought 10 for 1,000.00 US dollars, " +
                "sold 10 for 1,122.50 US dollars, fees 2.00 US dollars",
            format.cardSpoken(sums),
        )
    }

    @Test
    fun theCardOfAnOpenTradeSaysWhatIsOpenAndThatTheResultComesLater() {
        val holds = sums(buy("10", "100"))
        assertEquals("Holds 10", format.cardTitle(holds))
        assertEquals(
            listOf("The result shows once the trade is closed.", "Bought 10 for 1,000.00 USD", "Nothing sold", "No fees"),
            format.cardLines(holds),
        )
        assertSpoken(
            "Holds 10, the result shows once the trade is closed, bought 10 for 1,000.00 US dollars, nothing sold, no fees",
            format.cardSpoken(holds),
        )

        val short = sums(sell("0.25", "98000", feeMinor = 990))
        assertEquals("Short 0.25", format.cardTitle(short))
        assertEquals(listOf("Nothing bought", "Sold 0.25 for 24,500.00 USD", "Fees 9.90 USD"), format.cardLines(short).drop(1))
        assertSpoken(
            "Short 0.25, the result shows once the trade is closed, nothing bought, sold 0.25 for 24,500.00 US dollars, fees 9.90 US dollars",
            format.cardSpoken(short),
        )

        val none = sums()
        assertEquals("No buys or sells yet", format.cardTitle(none))
        assertEquals(emptyList<String>(), format.cardLines(none))
        assertEquals("No buys or sells yet", format.cardSpoken(none))
    }

    @Test
    fun aBuyOrSellSaysItsPriceItsTimeItsFeeAndItsValue() {
        val bought = BOUGHT.asFill()
        assertEquals("Bought 10 at 100.00 USD", format.fillTitle(bought, "USD"))
        assertEquals("Thu, 12 Nov 2026, 14:05 · Fee 1.00 USD", format.fillLine(bought, "USD"))
        assertEquals("1,000.00 USD", format.fillValue(bought, "USD"))
        assertSpoken(
            "Bought 10 at 100.00 US dollars, Thursday, 12 November 2026, 14:05, fee 1.00 US dollars, value 1,000.00 US dollars",
            format.fillSpoken(bought, "USD"),
        )

        // A price has more decimal places than its currency only as needed, and a fee of 0 is none.
        val sold = sell("1000", "1.08345").asFill()
        assertEquals("Sold 1,000 at 1.08345 USD", format.fillTitle(sold, "USD"))
        assertEquals("Wed, 16 Dec 2026, 10:30", format.fillLine(sold, "USD"))
        assertSpoken(
            "Sold 1,000 at 1.08345 US dollars, Wednesday, 16 December 2026, 10:30, value 1,083.45 US dollars",
            format.fillSpoken(sold, "USD"),
        )
        assertEquals("Sold 1,000 at 1.08345 JPY", format.fillTitle(sold, "JPY"))
        assertEquals("1,083 JPY", format.fillValue(sold, "JPY"))
    }

    @Test
    fun theQuestionOfDeleteTradeCountsItsBuysAndSells() {
        assertEquals("Delete the trade AAPL?", format.deleteQuestion("AAPL"))
        assertEquals("It has no buys or sells.", format.deleteText(0))
        assertEquals("Its 1 buy or sell is deleted too.", format.deleteText(1))
        assertEquals("Its 2 buys and sells are deleted too.", format.deleteText(2))
        // A name is no pattern.
        assertEquals("Delete the trade 100% %1\$s?", format.deleteQuestion("100% %1\$s"))
    }

    @Test
    fun aCardOfResultsCountsWonLostAndEven() {
        val card = CurrencyCard("USD", 124_050.toBigInteger(), won = 7, lost = 4, even = 1, feesMinor = 3_500.toBigInteger())
        assertEquals("Result +1,240.50 USD", format.cardResult(card))
        assertEquals("12 closed trades: 7 won, 4 lost, 1 even", format.outcomes(card))
        assertEquals("Fees 35.00 USD", format.fees(card.feesMinor, "USD"))
        assertEquals("No fees", format.fees(BigInteger.ZERO, "USD"))
        assertSpoken(
            "US dollar, gain of 1,240.50 US dollars, 12 closed trades, 7 won, 4 lost, 1 even, fees 35.00 US dollars",
            format.cardSpoken(card),
        )
        assertEquals("1 closed trade: 0 won, 1 lost, 0 even", format.outcomes(card.copy(won = 0, lost = 1, even = 0)))
    }

    @Test
    fun aMonthHasTheResultOfEachCurrency() {
        val row = MonthRow(
            YearMonth.of(2026, 12),
            closed = 5,
            listOf(MonthResult("USD", 32_000.toBigInteger()), MonthResult("EUR", (-1_200).toBigInteger())),
        )
        assertEquals(listOf("5 closed trades", "+320.00 USD · \u221212.00 EUR"), format.monthLines(row))
        assertSpoken("December 2026, 5 closed trades, gain of 320.00 US dollars, loss of 12.00 euros", format.monthSpoken(row))
        assertEquals("No closed trades in 2026.", format.noneClosed(2026))
        assertNull(format.openNotCounted(0))
        assertEquals("1 open trade is not counted.", format.openNotCounted(1))
        assertEquals("2 open trades are not counted.", format.openNotCounted(2))
    }

    @Test
    fun aFormSaysWhatIsOpenAndTheValue() {
        assertEquals("Holds 10 now.", format.heldNow(units("10").toBigInteger()))
        assertEquals("Short 0.00000001 now.", format.heldNow((-1).toBigInteger()))
        assertEquals("Nothing is open now.", format.heldNow(BigInteger.ZERO))
        assertEquals("Value 1,000.00 USD", format.value(Money(100_000, "USD")))
        assertSpoken("Value 1,000.00 US dollars", format.valueSpoken(Money(100_000, "USD")))
        assertEquals("Trades keeps 10,000 trades. Delete some to add more.", format.counted(R.plurals.trades_too_many_trades, 10_000))
    }

    @Test
    fun withAnotherRegionEveryNumberHasItsMarks() {
        val inGermany = TradesFormat(resources, Locale.Builder().setLanguage("en").setRegion("DE").build(), is24Hour = true)
        assertEquals("+1.240,50 USD", inGermany.result(124_050.toBigInteger(), "USD"))
        assertEquals("Bought 1.234,5 at 1,08345 USD", inGermany.fillTitle(buy("1234.5", "1.08345").asFill(), "USD"))
        assertEquals("Trades keeps 10.000 trades. Delete some to add more.", inGermany.counted(R.plurals.trades_too_many_trades, 10_000))
    }

    /** A language tag with another calendar, or a language whose pattern `java.time` cannot read, closes no screen (docs/development/design-system.md, rule 8). */
    @Test
    fun noLanguageMakesADateFail() {
        listOf("tok", "en-u-ca-chinese", "ar-EG", "fa-IR", "th-TH-u-ca-buddhist").map(Locale::forLanguageTag).forEach { locale ->
            val here = TradesFormat(resources, locale, is24Hour = false)
            val written = listOf(here.date(LocalDate.of(2026, 12, 16)), here.month(YearMonth.of(2026, 12)), here.year(2026), here.fillLine(BOUGHT.asFill(), "USD"))
            assertEquals("$locale: $written", 0, written.count { it.isBlank() })
        }
    }

    private fun sums(vararg fills: FillContent) = TradeSums.of(fills.mapIndexed { index, fill -> fill.asFill(id = "$index") }, "USD")

    /** The same words, whatever the case of a currency's name: Android and the test's Java write it differently. */
    private fun assertSpoken(expected: String, spoken: String) = assertEquals(expected.lowercase(), spoken.lowercase())
}
