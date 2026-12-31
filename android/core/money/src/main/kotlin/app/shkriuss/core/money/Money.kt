package app.shkriuss.core.money

import android.icu.number.FormattedNumber
import android.icu.number.NumberFormatter
import android.icu.number.Precision
import android.icu.text.CurrencyPluralInfo
import android.icu.text.DecimalFormatSymbols
import android.icu.text.PluralRules
import android.icu.util.ULocale
import java.math.BigDecimal
import java.math.BigInteger
import java.text.Normalizer
import java.util.Currency
import java.util.Locale

/** An amount: a whole number of minor units of one currency (ADR 0048). */
data class Money(
    /** The amount in minor units. Each app sets the limits of its amounts. */
    val minor: Long,
    /** The ISO 4217 code of a currency of the table ([Currencies]). */
    val currency: String,
)

/**
 * The table of currencies of every app with money (ADR 0048,
 * docs/apps/budget/spec.md, "Money", points 2 to 4): each currency of ISO
 * 4217's list of current currencies, with its decimal places as ISO 4217
 * gives them. It leaves out the funds codes, the precious metals, the
 * units of the bond markets, the units of account XDR, XSU, XUA and XAD,
 * the test code XTS and "no currency", XXX. So every currency in it has
 * 0, 2 or 3 decimal places.
 *
 * The decimal places come from here, never from Android. A code is never
 * taken out, and the decimal places of a code never change once an app
 * ships it, so a stored amount always means what it meant. Only a new
 * code changes the table, and it raises the data version of every app
 * that uses it.
 */
object Currencies {
    /** The codes with no decimal places. */
    private const val NO_PLACES = "BIF CLP DJF GNF ISK JPY KMF KRW PYG RWF UGX VND VUV XAF XOF XPF"

    /** The codes with three decimal places. */
    private const val THREE_PLACES = "BHD IQD JOD KWD LYD OMR TND"

    /** The codes with two decimal places. */
    private const val TWO_PLACES =
        "AED AFN ALL AMD AOA ARS AUD AWG AZN BAM BBD BDT BMD BND BOB BRL BSD BTN BWP BYN BZD CAD CDF CHF CNY " +
            "COP CRC CUP CVE CZK DKK DOP DZD EGP ERN ETB EUR FJD FKP GBP GEL GHS GIP GMD GTQ GYD HKD HNL HTG HUF " +
            "IDR ILS INR IRR JMD KES KGS KHR KPW KYD KZT LAK LBP LKR LRD LSL MAD MDL MGA MKD MMK MNT MOP MRU MUR " +
            "MVR MWK MXN MYR MZN NAD NGN NIO NOK NPR NZD PAB PEN PGK PHP PKR PLN QAR RON RSD RUB SAR SBD SCR SDG " +
            "SEK SGD SHP SLE SOS SRD SSP STN SVC SYP SZL THB TJS TMT TOP TRY TTD TWD TZS UAH USD UYU UZS VED VES " +
            "WST XCD XCG YER ZAR ZMW ZWG"

    /** The currency when the phone's region has none of the table. */
    const val FALLBACK: String = "USD"

    private val places: Map<String, Int> = buildMap {
        NO_PLACES.split(' ').forEach { put(it, 0) }
        TWO_PLACES.split(' ').forEach { put(it, 2) }
        THREE_PLACES.split(' ').forEach { put(it, 3) }
    }

    /** Every code of the table, from A to Z. */
    val codes: List<String> = places.keys.sorted()

    /** True if [code] is a code of the table. */
    fun isCode(code: String): Boolean = code in places

    /** The decimal places of [code]: 0, 2 or 3. Throws [IllegalArgumentException] for a code that is not in the table. */
    fun placesOf(code: String): Int = requireNotNull(places[code]) { "Not a currency of the table" }

    /**
     * The currency of the region of [locale], if the table has it, else
     * [FALLBACK] (docs/apps/budget/spec.md, "Table `settings`"): the
     * currency an app starts in while the user has chosen none.
     */
    fun defaultFor(locale: Locale): String {
        val code = try {
            Currency.getInstance(locale)?.currencyCode
        } catch (_: IllegalArgumentException) {
            // A locale with no region, or a region that is not a country.
            null
        }
        return code?.takeIf(::isCode) ?: FALLBACK
    }
}

/** Why a typed amount is refused: the words under the field (docs/apps/budget/spec.md, "The entry form", rule 1). */
enum class AmountProblem {
    /** "Enter an amount." */
    EMPTY,

    /** "Enter the amount in digits, such as 12.50." */
    NOT_DIGITS,

    /** "Enter an amount above zero." */
    ZERO,

    /** "GEL has 2 decimal places.", or for a currency with none, "JPY has no decimal places." */
    TOO_MANY_PLACES,

    /** "An amount is at most 9,999,999,999.99 GEL.", with the most that the app takes. */
    TOO_LARGE,
}

/** What a typed amount is: a number of minor units, or why it is refused. */
sealed interface TypedAmount {
    /** The amount, in minor units, within its limits. */
    data class Amount(val minor: Long) : TypedAmount

    /** Why it is refused. */
    data class Refused(val problem: AmountProblem) : TypedAmount
}

/**
 * The phone's decimal mark, and its grouping mark, which a typed amount
 * never holds (docs/apps/budget/spec.md, "Money", point 5).
 */
data class DecimalMarks(
    /** The phone's decimal separator: "." in English, "," in Georgian. */
    val decimal: Char,
    /** The phone's grouping separator. */
    val grouping: Char,
) {
    /** True if [char] is taken as the decimal mark: the phone's own, or a full stop or a comma that the phone does not group with. */
    fun isDecimalMark(char: Char): Boolean = char == decimal || (char == '.' && grouping != '.') || (char == ',' && grouping != ',')

    /** The marks of a locale. */
    companion object {
        /** The marks of [locale], from ICU, as the amounts on the screens show them. */
        fun of(locale: Locale): DecimalMarks {
            val symbols = DecimalFormatSymbols.getInstance(locale)
            return DecimalMarks(symbols.decimalSeparator, symbols.groupingSeparator)
        }
    }
}

/**
 * Reads and writes the text of an amount field, with integer arithmetic
 * only (docs/apps/budget/spec.md, "Money", points 1, 5 and 6, and "The
 * entry form", point 2).
 */
object AmountText {
    /**
     * What [typed] is in [currency], with the decimal [marks]. The digits 0
     * to 9 with at most one decimal mark: no grouping, sign, space or
     * other character. The digits before the mark are whole units, those
     * after it minor units, filled with zeros to the currency's decimal
     * places: in GEL, "12.5" is 1250 and "12" is 1200. A currency with no
     * decimal places takes no mark at all. An amount is from 1 to [most]
     * minor units: each app gives its own limit (ADR 0048, Decision 1).
     */
    fun read(typed: String, currency: String, marks: DecimalMarks, most: Long): TypedAmount {
        if (typed.isEmpty()) return TypedAmount.Refused(AmountProblem.EMPTY)
        var mark = -1
        typed.forEachIndexed { index, char ->
            when {
                char in '0'..'9' -> Unit
                mark < 0 && marks.isDecimalMark(char) -> mark = index
                else -> return TypedAmount.Refused(AmountProblem.NOT_DIGITS)
            }
        }
        val whole = if (mark < 0) typed else typed.substring(0, mark)
        val fraction = if (mark < 0) "" else typed.substring(mark + 1)
        if (whole.isEmpty() && fraction.isEmpty()) return TypedAmount.Refused(AmountProblem.NOT_DIGITS)
        val places = Currencies.placesOf(currency)
        if ((mark >= 0 && places == 0) || fraction.length > places) return TypedAmount.Refused(AmountProblem.TOO_MANY_PLACES)
        val minor = BigInteger(whole.ifEmpty { "0" }).multiply(BigInteger.TEN.pow(places)) +
            BigInteger(fraction.padEnd(places, '0').ifEmpty { "0" })
        return when {
            minor.signum() == 0 -> TypedAmount.Refused(AmountProblem.ZERO)
            minor > BigInteger.valueOf(most) -> TypedAmount.Refused(AmountProblem.TOO_LARGE)
            else -> TypedAmount.Amount(minor.toLong())
        }
    }

    /**
     * The text of [minor] units of [currency] for the field of a form that
     * edits it: the digits, the phone's decimal mark and exactly the
     * currency's decimal places, with no grouping, "1240.50". So [read]
     * gives [minor] back for it.
     */
    fun of(minor: Long, currency: String, marks: DecimalMarks): String {
        val places = Currencies.placesOf(currency)
        if (places == 0) return minor.toString()
        val unit = BigInteger.TEN.pow(places).toLong()
        return "${minor / unit}${marks.decimal}${(minor % unit).toString().padStart(places, '0')}"
    }
}

/**
 * Shows amounts and totals in the phone's number format, with grouping
 * and exactly the currency's decimal places, then a space and the code:
 * "1,240.50 GEL", "12,500 JPY" (docs/apps/budget/spec.md, "Money", point
 * 7). The number comes from the exact value through ICU's
 * `NumberFormatter`, never through a floating-point number.
 */
object MoneyFormat {
    /** [minor] units of [currency] as the phone writes the number, without the code: "1,240.50". */
    fun number(minor: BigInteger, currency: String, locale: Locale): String = formatted(minor, currency, locale).toString()

    /** [minor] units of [currency] with its code: "1,240.50 GEL". */
    fun amount(minor: BigInteger, currency: String, locale: Locale): String = "${number(minor, currency, locale)} $currency"

    /** [money] with its code: "12.50 GEL". */
    fun amount(money: Money, locale: Locale): String = amount(BigInteger.valueOf(money.minor), money.currency, locale)

    /**
     * [minor] units of [currency] as TalkBack reads them: the number that
     * [number] gives, with the currency's full name in the plural that
     * goes with it, in the language of [locale], "1,240.50 Georgian laris"
     * (docs/apps/budget/spec.md, "TalkBack", point 1). When Android has no
     * name, the code stands in its place.
     */
    fun spoken(minor: BigInteger, currency: String, locale: Locale): String = spoken(formatted(minor, currency, locale), currency, locale)

    /**
     * [price], such as that of one share, as TalkBack reads it, as
     * [spoken] an amount: "100.00 US dollars", "1.08345 US dollars". A
     * price can be finer than an amount: it has at least the decimal
     * places of [currency], and more, up to [mostPlaces], only as needed.
     */
    fun spokenPrice(price: BigDecimal, currency: String, mostPlaces: Int, locale: Locale): String =
        spoken(formatted(price, Precision.minMaxFraction(Currencies.placesOf(currency), mostPlaces), locale), currency, locale)

    /**
     * [number] with the full name of [currency].
     *
     * Android's plural pattern joins the two here. `NumberFormatter` with
     * `UnitWidth.FULL_NAME` would join them by itself, but it throws an
     * `AssertionError` in every language and region with a format of its
     * own for a currency, such as English in Germany, or Turkish.
     */
    private fun spoken(number: FormattedNumber, currency: String, locale: Locale): String {
        val unit = try {
            android.icu.util.Currency.getInstance(currency)
        } catch (_: IllegalArgumentException) {
            return "$number $currency"
        }
        val language = ULocale.forLocale(locale)
        val plural = PluralRules.forLocale(language).select(number)
        val name = unit.getName(language, android.icu.util.Currency.PLURAL_LONG_NAME, plural, null)
        return CurrencyPluralInfo.getInstance(language).getCurrencyPluralPattern(plural)
            .replace(PATTERN_NUMBER) { number.toString() }
            .replace(PATTERN_NAME, name)
    }

    /** [minor] units of [currency], from the exact value, with exactly the table's decimal places. */
    private fun formatted(minor: BigInteger, currency: String, locale: Locale): FormattedNumber {
        val places = Currencies.placesOf(currency)
        return formatted(BigDecimal(minor, places), Precision.fixedFraction(places), locale)
    }

    private fun formatted(value: BigDecimal, precision: Precision, locale: Locale): FormattedNumber =
        NumberFormatter.withLocale(locale).precision(precision).format(value)

    /** Where the number stands in a plural pattern of ICU, "#,##0.00 ¤¤¤". */
    private val PATTERN_NUMBER = Regex("[#0](?:[#0.,]*[#0])?")

    /** Where the currency's full name stands in it. */
    private const val PATTERN_NAME = "¤¤¤"
}

/**
 * The names of currencies, from Android, in the phone's language
 * (docs/apps/budget/spec.md, "Money", point 8), and the search of the
 * currency dialog.
 */
object CurrencyNames {
    /** The name of [code] in the language of [locale]: "Georgian lari". Null when Android has none: then the code stands in its place. */
    fun nameOf(code: String, locale: Locale): String? {
        val name = try {
            android.icu.util.Currency.getInstance(code).getDisplayName(locale)
        } catch (_: IllegalArgumentException) {
            null
        }
        return name?.takeIf { it.isNotBlank() && it != code }
    }

    /**
     * True if the code or the [name] of [code] holds [typed], with case
     * and accents ignored (docs/apps/budget/spec.md, "The currency dialog", point 3). An
     * empty search keeps every row.
     */
    fun matches(typed: String, code: String, name: String?): Boolean {
        val search = fold(typed.trim())
        if (search.isEmpty()) return true
        return fold(code).contains(search) || (name != null && fold(name).contains(search))
    }

    /** [text] without its accents, in lower case, for a search that ignores both. */
    private fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(COMBINING_MARKS, "").lowercase(Locale.ROOT)

    private val COMBINING_MARKS = Regex("\\p{Mn}+")
}
