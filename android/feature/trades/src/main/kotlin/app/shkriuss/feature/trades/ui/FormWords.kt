package app.shkriuss.feature.trades.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.AmountText
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.DecimalMarks
import app.shkriuss.core.money.MoneyFormat
import app.shkriuss.core.money.MoneyWords
import app.shkriuss.feature.trades.FillValue
import app.shkriuss.feature.trades.HundredMillionths
import app.shkriuss.feature.trades.NumberFormat
import app.shkriuss.feature.trades.NumberProblem
import app.shkriuss.feature.trades.NumberText
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.TextProblem
import app.shkriuss.feature.trades.TradeText
import app.shkriuss.feature.trades.TradesLimits
import java.math.BigInteger
import java.util.Locale

/**
 * The words under a wrong field of the three forms
 * (docs/apps/trades/spec.md, "Rules of the three forms"), and the line of
 * the currency dialog that says which currencies a trade can take. The
 * examples are numbers as the user would type them on this phone.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class FormWords(private val resources: Resources, private val locale: Locale) {
    private val numbers = java.text.NumberFormat.getIntegerInstance(locale)
    private val marks = DecimalMarks.of(locale)

    /** The words under **Quantity**: "Enter a quantity above zero." */
    fun quantityProblem(problem: NumberProblem): String = when (problem) {
        NumberProblem.EMPTY -> text(R.string.trades_quantity_empty)
        NumberProblem.NOT_DIGITS -> text(R.string.trades_quantity_not_digits, NumberText.ofQuantity(EXAMPLE, marks))
        NumberProblem.ZERO -> text(R.string.trades_quantity_zero)
        NumberProblem.TOO_MANY_PLACES -> counted(R.plurals.trades_quantity_places, HundredMillionths.PLACES)
        // The words of the product stand under the price only (FillReading).
        NumberProblem.TOO_LARGE, NumberProblem.VALUE_TOO_LARGE ->
            text(R.string.trades_quantity_too_large, NumberFormat.quantity(BigInteger.valueOf(HundredMillionths.MOST), locale))
    }

    /** The words under **Price** in [currency]: "Quantity times price is at most 999,999,999,999 USD." */
    fun priceProblem(problem: NumberProblem, currency: String): String = when (problem) {
        // A price may be zero, so nothing refuses it for that.
        NumberProblem.EMPTY, NumberProblem.ZERO -> text(R.string.trades_price_empty)
        NumberProblem.NOT_DIGITS -> text(R.string.trades_price_not_digits, NumberText.ofPrice(EXAMPLE, currency, marks))
        NumberProblem.TOO_MANY_PLACES -> counted(R.plurals.trades_price_places, HundredMillionths.PLACES)
        NumberProblem.TOO_LARGE -> text(R.string.trades_price_too_large, NumberFormat.price(HundredMillionths.MOST, currency, locale))
        NumberProblem.VALUE_TOO_LARGE -> text(R.string.trades_value_too_large, numbers.format(FillValue.MOST_UNITS), currency)
    }

    /** The words under **Fee** in [currency]: "USD has 2 decimal places." An empty fee and one of zero are no fee, and never refused. */
    fun feeProblem(problem: AmountProblem, currency: String): String? = when (problem) {
        AmountProblem.EMPTY, AmountProblem.ZERO -> null
        AmountProblem.NOT_DIGITS -> text(R.string.trades_fee_not_digits, AmountText.of(exampleFee(currency), currency, marks))
        // These words name no field, so they are the ones that every app shares.
        AmountProblem.TOO_MANY_PLACES -> MoneyWords(resources, locale).amountProblem(problem, currency, TradesLimits.MOST_FEE_MINOR)
        AmountProblem.TOO_LARGE ->
            text(R.string.trades_fee_too_large, MoneyFormat.amount(BigInteger.valueOf(TradesLimits.MOST_FEE_MINOR), currency, locale))
    }

    /** The words under **Asset**, **Reason** or **Lesson**: "An asset has at most 40 characters." */
    fun textProblem(field: TradeText, problem: TextProblem): String = when (problem) {
        // Only the asset may not be empty.
        TextProblem.EMPTY -> text(R.string.trades_asset_empty)
        TextProblem.TOO_LONG -> counted(
            when (field) {
                TradeText.ASSET -> R.plurals.trades_asset_too_long
                TradeText.REASON -> R.plurals.trades_reason_too_long
                TradeText.LESSON -> R.plurals.trades_lesson_too_long
            },
            field.most,
        )
    }

    /** Above the lists of the currency dialog, for a trade in [currency]: "Only currencies with 2 decimal places, as USD has, so that the fees stay right." */
    fun onlyCurrencies(currency: String): String {
        val places = Currencies.placesOf(currency)
        if (places == 0) return text(R.string.trades_only_currencies_without, currency)
        return resources.getQuantityString(R.plurals.trades_only_currencies_with, places, numbers.format(places.toLong()), currency)
    }

    /** One and a half in [currency], "1.50" in USD and "1.500" in KWD, or 150 in one with no decimal places. */
    private fun exampleFee(currency: String): Long {
        val places = Currencies.placesOf(currency)
        return if (places == 0) 150 else BigInteger.TEN.pow(places - 1).toLong() * 15
    }

    private fun counted(@PluralsRes plural: Int, count: Int): String = resources.getQuantityString(plural, count, numbers.format(count.toLong()))

    private fun text(@StringRes id: Int, vararg values: String): String = resources.getString(id, *values)

    private companion object {
        /** Twelve and a half, in hundred-millionths: the example of a quantity, "12.5", and of a price, "12.50". */
        const val EXAMPLE = 1_250_000_000L
    }
}

/** The [FormWords] of the screen: the phone's language. */
@Composable
internal fun rememberFormWords(): FormWords {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    return remember(resources, locale) { FormWords(resources, locale) }
}
