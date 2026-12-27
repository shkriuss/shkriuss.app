package app.shkriuss.core.money

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import java.math.BigInteger
import java.text.NumberFormat
import java.util.Locale

/**
 * The words about money that apps share: a currency's name, its row, and
 * what stands under a field called **Amount** for a wrong one
 * (docs/apps/budget/spec.md, "Money", point 8, and "The entry form", rule
 * 1). Every other word around an amount is the app's own, also those under
 * a field with another name.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class MoneyWords(private val resources: Resources, private val locale: Locale) {
    /** The name of [code] in the phone's language, "Georgian lari", or the code when Android has none. */
    fun currencyName(code: String): String = CurrencyNames.nameOf(code, locale) ?: code

    /** A row of a currency: "Georgian lari (GEL)", or the code alone when Android has no name. */
    fun currencyRow(code: String, name: String? = CurrencyNames.nameOf(code, locale)): String =
        name?.let { resources.getString(R.string.money_currency_name, it, code) } ?: code

    /**
     * The words under the field of an amount for [problem] in [currency],
     * with the phone's decimal mark: "Enter an amount.", "Enter the
     * amount in digits, such as 12.50.", "Enter an amount above zero.",
     * "GEL has 2 decimal places.", "JPY has no decimal places." or "An
     * amount is at most 9,999,999,999.99 GEL." [most] is the largest
     * amount of the app, in minor units, as [AmountText.read] got it.
     */
    fun amountProblem(problem: AmountProblem, currency: String, most: Long): String = when (problem) {
        AmountProblem.EMPTY -> resources.getString(R.string.money_amount_empty)
        AmountProblem.NOT_DIGITS -> resources.getString(R.string.money_amount_not_digits, example(currency))
        AmountProblem.ZERO -> resources.getString(R.string.money_amount_zero)
        AmountProblem.TOO_MANY_PLACES -> {
            val places = Currencies.placesOf(currency)
            if (places == 0) {
                resources.getString(R.string.money_amount_no_places, currency)
            } else {
                val number = NumberFormat.getIntegerInstance(locale).format(places.toLong())
                resources.getQuantityString(R.plurals.money_amount_places, places, currency, number)
            }
        }
        AmountProblem.TOO_LARGE -> resources.getString(
            R.string.money_amount_too_large,
            MoneyFormat.amount(BigInteger.valueOf(most), currency, locale),
        )
    }

    /** Twelve and a half in [currency], as it is typed: "12.50" in GEL, "12" in JPY, "12.500" in KWD. */
    private fun example(currency: String): String {
        val places = Currencies.placesOf(currency)
        val minor = if (places == 0) EXAMPLE_WHOLE else (EXAMPLE_WHOLE * 10 + 5) * BigInteger.TEN.pow(places - 1).toLong()
        return AmountText.of(minor, currency, DecimalMarks.of(locale))
    }

    private companion object {
        /** The whole units of the example amount. */
        const val EXAMPLE_WHOLE = 12L
    }
}

/** The [MoneyWords] of the screen: the phone's language. */
@Composable
internal fun rememberMoneyWords(): MoneyWords {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    return remember(resources, locale) { MoneyWords(resources, locale) }
}
