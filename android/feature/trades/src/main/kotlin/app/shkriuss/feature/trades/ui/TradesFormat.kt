package app.shkriuss.feature.trades.ui

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.core.design.shkDateTimeFormatter
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.MoneyFormat
import app.shkriuss.core.money.MoneyWords
import app.shkriuss.feature.trades.ClosedRow
import app.shkriuss.feature.trades.CurrencyCard
import app.shkriuss.feature.trades.Fill
import app.shkriuss.feature.trades.HundredMillionths
import app.shkriuss.feature.trades.MonthRow
import app.shkriuss.feature.trades.NumberFormat
import app.shkriuss.feature.trades.OpenRow
import app.shkriuss.feature.trades.Outcome
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.Side
import app.shkriuss.feature.trades.TradeSums
import app.shkriuss.feature.trades.value
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Year
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Every amount, price, quantity, date and count that Trades' screens show,
 * and the words TalkBack reads for them (docs/apps/trades/spec.md,
 * "Screens" and "TalkBack"). Numbers and dates are in the phone's language
 * and number format: "+1,240.50 USD", "Thu, 12 Nov 2026, 14:05". TalkBack
 * reads a currency's full name and a result in words: "gain of 1,240.50 US
 * dollars".
 *
 * It is plain code, so the rules are tested without a screen. The words
 * under a wrong field are in [FormWords].
 */
class TradesFormat(private val resources: Resources, private val locale: Locale, is24Hour: Boolean) {
    private val numbers = java.text.NumberFormat.getIntegerInstance(locale)
    private val moneyWords = MoneyWords(resources, locale)
    private val year = pattern("y")
    private val monthAndYear = pattern("MMMMy")
    private val shortDate = pattern("EEEdMMMy")
    private val longDate = pattern("EEEEdMMMMy")
    private val clock = pattern(if (is24Hour) "Hm" else "hm")

    /** [count] in the phone's format: "10,000". */
    fun number(count: Int): String = numbers.format(count.toLong())

    /** The shown year of Results: "2026". */
    fun year(shown: Int): String = year.format(Year.of(shown).atDay(1))

    /** [month] with its year: "December 2026". */
    fun month(month: YearMonth): String = monthAndYear.format(month.atDay(1))

    /** A date, always with its year: "Wed, 16 Dec 2026". */
    fun date(day: LocalDate): String = shortDate.format(day)

    /** A time in the phone's clock: "14:05", or "2:05 PM". */
    fun time(time: LocalTime): String = clock.format(time)

    /** A row of a currency: "US dollar (USD)", or the code alone when Android has no name. */
    fun currencyRow(code: String): String = moneyWords.currencyRow(code)

    /** The name of the currency [code], "US dollar", or the code when Android has none. TalkBack reads it after a price and a fee. */
    fun currencyName(code: String): String = moneyWords.currencyName(code)

    /** A result with its sign: "+120.50 USD", "−35.00 USD", "0.00 USD". */
    fun result(minor: BigInteger, currency: String): String {
        val amount = MoneyFormat.amount(minor.abs(), currency, locale)
        return when (Outcome.of(minor)) {
            Outcome.WON -> text(R.string.trades_gain, amount)
            Outcome.LOST -> text(R.string.trades_loss, amount)
            Outcome.EVEN -> amount
        }
    }

    /** A result in words, never by its sign: "gain of 120.50 US dollars", "loss of 35.00 US dollars", "even, 0.00 US dollars". */
    fun resultSpoken(minor: BigInteger, currency: String): String = text(
        when (Outcome.of(minor)) {
            Outcome.WON -> R.string.trades_gain_spoken
            Outcome.LOST -> R.string.trades_loss_spoken
            Outcome.EVEN -> R.string.trades_even_spoken
        },
        MoneyFormat.spoken(minor.abs(), currency, locale),
    )

    // The list.

    /** Under the asset of an open trade: "Holds 10 · since Thu, 12 Nov 2026", "Short 10 · since …", or "No buys or sells yet". */
    fun openLine(row: OpenRow): String {
        val since = row.since ?: return text(R.string.trades_no_fills)
        return text(R.string.trades_line_parts, held(row.held), text(R.string.trades_since, date(since)))
    }

    /** An open trade as TalkBack reads it: "AAPL, holds 10 since Thursday, 12 November 2026". */
    fun openSpoken(row: OpenRow): String {
        val since = row.since ?: return parts(row.asset, text(R.string.trades_no_fills_spoken))
        val words = if (row.held.signum() < 0) R.string.trades_short_since_spoken else R.string.trades_holds_since_spoken
        return parts(row.asset, text(words, quantity(row.held.abs()), longDate.format(since)))
    }

    /** Under the asset of a closed trade: "Closed Wed, 16 Dec 2026". */
    fun closedOn(day: LocalDate): String = text(R.string.trades_closed_on, date(day))

    /** A closed trade as TalkBack reads it: "AAPL, closed Wednesday, 16 December 2026, gain of 120.50 US dollars". */
    fun closedSpoken(row: ClosedRow): String = parts(row.asset, closedOnSpoken(row.closedOn), resultSpoken(row.resultMinor, row.currency))

    // A trade.

    /** The first line of a trade's card: "Result +120.50 USD", "Holds 10", "Short 10" or "No buys or sells yet". */
    fun cardTitle(sums: TradeSums): String {
        val result = sums.resultMinor
        return when {
            result != null -> text(R.string.trades_result, result(result, sums.currency))
            sums.last == null -> text(R.string.trades_no_fills)
            else -> held(sums.held)
        }
    }

    /** The lines under it: when it closed, or that the result comes later, then what was bought and sold and the fees. None without a buy or sell. */
    fun cardLines(sums: TradeSums): List<String> {
        if (sums.last == null) return emptyList()
        return listOf(
            sums.closedOn?.let(::closedOn) ?: text(R.string.trades_result_later),
            traded(sums.boughtQuantity, sums.boughtMinor, sums.currency, R.string.trades_bought_for, R.string.trades_nothing_bought, ::amount),
            traded(sums.soldQuantity, sums.soldMinor, sums.currency, R.string.trades_sold_for, R.string.trades_nothing_sold, ::amount),
            fees(sums.feesMinor, sums.currency),
        )
    }

    /** The card as TalkBack reads it, one item: "Result, gain of 120.50 US dollars, closed Wednesday, …, bought 10 for 1,000.00 US dollars, …, fees 2.00 US dollars". */
    fun cardSpoken(sums: TradeSums): String {
        if (sums.last == null) return text(R.string.trades_no_fills)
        val result = sums.resultMinor
        return parts(
            if (result == null) held(sums.held) else parts(text(R.string.trades_result_spoken), resultSpoken(result, sums.currency)),
            sums.closedOn?.let(::closedOnSpoken) ?: text(R.string.trades_result_later_spoken),
            traded(sums.boughtQuantity, sums.boughtMinor, sums.currency, R.string.trades_bought_for_spoken, R.string.trades_nothing_bought_spoken, ::spoken),
            traded(sums.soldQuantity, sums.soldMinor, sums.currency, R.string.trades_sold_for_spoken, R.string.trades_nothing_sold_spoken, ::spoken),
            feesSpoken(sums.feesMinor, sums.currency),
        )
    }

    /** What a buy or sell was: "Bought 10 at 100.00 USD". */
    fun fillTitle(fill: Fill, currency: String): String =
        dealt(fill, NumberFormat.price(fill.dealing.price, currency, locale))

    /** Under it: "Thu, 12 Nov 2026, 14:05 · Fee 1.00 USD". With no fee it ends at the time. */
    fun fillLine(fill: Fill, currency: String): String {
        val time = text(R.string.trades_day_and_time, date(fill.time.toLocalDate()), time(fill.time.toLocalTime()))
        if (fill.feeMinor == 0L) return time
        return text(R.string.trades_line_parts, time, text(R.string.trades_fee_of, amount(BigInteger.valueOf(fill.feeMinor), currency)))
    }

    /** At its end, its value: "1,000.00 USD". */
    fun fillValue(fill: Fill, currency: String): String = MoneyFormat.amount(fill.value(currency), locale)

    /** A buy or sell as TalkBack reads it, one item: "Bought 10 at 100.00 US dollars, Thursday, 12 November 2026, 14:05, fee 1.00 US dollars, value 1,000.00 US dollars". */
    fun fillSpoken(fill: Fill, currency: String): String {
        val price = HundredMillionths.decimal(BigInteger.valueOf(fill.dealing.price))
        val fee = fill.feeMinor.takeIf { it != 0L }?.let { text(R.string.trades_fee_spoken, spoken(BigInteger.valueOf(it), currency)) }
        return parts(
            listOfNotNull(
                dealt(fill, MoneyFormat.spokenPrice(price, currency, HundredMillionths.PLACES, locale)),
                timeSpoken(fill.time),
                fee,
                text(R.string.trades_value_spoken, spoken(BigInteger.valueOf(fill.value(currency).minor), currency)),
            ),
        )
    }

    /** The question of **Delete trade**: "Delete the trade AAPL?" */
    fun deleteQuestion(asset: String): String = text(R.string.trades_delete_question, asset)

    /** Under the question: "Its 2 buys and sells are deleted too." or "It has no buys or sells." */
    fun deleteText(fills: Int): String =
        if (fills == 0) text(R.string.trades_delete_no_fills) else counted(R.plurals.trades_delete_fills, fills)

    // Results.

    /** The counts of a card: "12 closed trades: 7 won, 4 lost, 1 even". */
    fun outcomes(card: CurrencyCard): String {
        val (won, lost, even) = outcomesOf(card)
        return text(R.string.trades_outcomes, closedCount(card.closed), won, lost, even)
    }

    /** The fees of a card, or of a trade: "Fees 35.00 USD", or "No fees". */
    fun fees(minor: BigInteger, currency: String): String =
        if (minor.signum() == 0) text(R.string.trades_no_fees) else text(R.string.trades_fees, amount(minor, currency))

    /** The first line of a card: "Result +1,240.50 USD". */
    fun cardResult(card: CurrencyCard): String = text(R.string.trades_result, result(card.resultMinor, card.currency))

    /** A card as TalkBack reads it, one item: "US dollar, gain of 1,240.50 US dollars, 12 closed trades, 7 won, 4 lost, 1 even, fees 35.00 US dollars". */
    fun cardSpoken(card: CurrencyCard): String = parts(
        listOf(currencyName(card.currency), resultSpoken(card.resultMinor, card.currency), closedCount(card.closed)) +
            outcomesOf(card) +
            feesSpoken(card.feesMinor, card.currency),
    )

    /** The two lines under a month: "5 closed trades", and "+320.00 USD · −12.00 EUR". */
    fun monthLines(row: MonthRow): List<String> = listOf(
        closedCount(row.closed),
        row.results.map { result(it.resultMinor, it.currency) }.reduce { line, next -> text(R.string.trades_line_parts, line, next) },
    )

    /** A month as TalkBack reads it, one item: "December 2026, 5 closed trades, gain of 320.00 US dollars, loss of 12.00 euros". */
    fun monthSpoken(row: MonthRow): String =
        parts(listOf(month(row.month), closedCount(row.closed)) + row.results.map { resultSpoken(it.resultMinor, it.currency) })

    /** "No closed trades in 2026." */
    fun noneClosed(shown: Int): String = text(R.string.trades_none_closed, year(shown))

    /** "2 open trades are not counted.", or null with no open trade. */
    fun openNotCounted(open: Int): String? = if (open == 0) null else counted(R.plurals.trades_open_not_counted, open)

    // The forms.

    /** Under **Quantity** in the form of a trade that exists: "Holds 10 now.", "Short 10 now." or "Nothing is open now." */
    fun heldNow(held: BigInteger): String = when (held.signum()) {
        1 -> text(R.string.trades_holds_now, quantity(held))
        -1 -> text(R.string.trades_short_now, quantity(held.abs()))
        else -> text(R.string.trades_nothing_open_now)
    }

    /** The line "Value 1,000.00 USD". */
    fun value(value: Money): String = text(R.string.trades_value, MoneyFormat.amount(value, locale))

    /** The same line as TalkBack reads it when it is reached: "Value 1,000.00 US dollars". */
    fun valueSpoken(value: Money): String = text(R.string.trades_value, spoken(BigInteger.valueOf(value.minor), value.currency))

    /** The words of [plural] for [count], which stands in them in the phone's format: "Trades keeps 10,000 trades. Delete some to add more." */
    fun counted(@PluralsRes plural: Int, count: Int): String = resources.getQuantityString(plural, count, number(count))

    private fun amount(minor: BigInteger, currency: String): String = MoneyFormat.amount(minor, currency, locale)

    private fun spoken(minor: BigInteger, currency: String): String = MoneyFormat.spoken(minor, currency, locale)

    private fun quantity(value: BigInteger): String = NumberFormat.quantity(value, locale)

    /** What an open trade holds or is short of: "Holds 10" or "Short 10". */
    private fun held(held: BigInteger): String =
        text(if (held.signum() < 0) R.string.trades_short else R.string.trades_holds, quantity(held.abs()))

    private fun closedOnSpoken(day: LocalDate): String = text(R.string.trades_closed_on_spoken, longDate.format(day))

    private fun timeSpoken(time: LocalDateTime): String = parts(longDate.format(time), time(time.toLocalTime()))

    private fun feesSpoken(minor: BigInteger, currency: String): String =
        if (minor.signum() == 0) text(R.string.trades_no_fees_spoken) else text(R.string.trades_fees_spoken, spoken(minor, currency))

    /** One side of a trade's card: [words] with the quantity and what it cost or gave, or [nothing]. */
    private fun traded(
        quantity: BigInteger,
        minor: BigInteger,
        currency: String,
        @StringRes words: Int,
        @StringRes nothing: Int,
        amount: (BigInteger, String) -> String,
    ): String = if (quantity.signum() == 0) text(nothing) else text(words, quantity(quantity), amount(minor, currency))

    /** "Bought 10 at 100.00 USD" or "Sold 10 at …". */
    private fun dealt(fill: Fill, price: String): String = text(
        when (fill.dealing.side) {
            Side.BUY -> R.string.trades_bought_at
            Side.SELL -> R.string.trades_sold_at
        },
        quantity(BigInteger.valueOf(fill.dealing.quantity)),
        price,
    )

    private fun closedCount(closed: Int): String = counted(R.plurals.trades_closed_count, closed)

    /** "7 won", "4 lost" and "1 even". */
    private fun outcomesOf(card: CurrencyCard): List<String> = listOf(
        text(R.string.trades_won, number(card.won)),
        text(R.string.trades_lost, number(card.lost)),
        text(R.string.trades_even, number(card.even)),
    )

    /** The parts of what TalkBack reads, one after the other. */
    private fun parts(parts: List<String>): String = parts.reduce { all, next -> text(R.string.trades_spoken_parts, all, next) }

    private fun parts(vararg parts: String): String = parts(parts.asList())

    private fun text(@StringRes id: Int, vararg values: String): String = resources.getString(id, *values)

    private fun pattern(skeleton: String): DateTimeFormatter = shkDateTimeFormatter(locale, skeleton)
}

/** The [TradesFormat] of the screen: the phone's language and its 12- or 24-hour clock. */
@Composable
internal fun rememberTradesFormat(): TradesFormat {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    return remember(resources, locale, is24Hour) { TradesFormat(resources, locale, is24Hour) }
}
