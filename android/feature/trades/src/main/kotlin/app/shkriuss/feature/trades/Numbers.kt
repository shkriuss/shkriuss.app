package app.shkriuss.feature.trades

import android.icu.number.NumberFormatter
import android.icu.number.Precision
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.DecimalMarks
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Locale

/**
 * A price and a quantity are each a whole number of hundred-millionths:
 * 10 shares are 1,000,000,000, and 0.00000001 BTC is 1 (ADR 0052). No
 * floating-point number holds one anywhere.
 */
object HundredMillionths {
    /** The decimal places of every price and quantity, for every currency and asset. */
    const val PLACES: Int = 8

    /** The largest price and quantity: 9,999,999,999.99999999. */
    const val MOST: Long = 999_999_999_999_999_999L

    /** [value] as an exact number: 1,000,000,000 is 10. */
    fun decimal(value: BigInteger): BigDecimal = BigDecimal(value, PLACES)
}

/** Why a typed quantity or price is refused: the words under its field (docs/apps/trades/spec.md, "Rules of the three forms", rule 1). */
enum class NumberProblem {
    /** "Enter a quantity." or "Enter a price." */
    EMPTY,

    /** "Enter the quantity in digits, such as 12.5." or "Enter the price in digits, such as 12.50." */
    NOT_DIGITS,

    /** "Enter a quantity above zero." A price may be 0. */
    ZERO,

    /** "A quantity has at most 8 decimal places." or "A price has at most 8 decimal places." */
    TOO_MANY_PLACES,

    /** "A quantity is at most 9,999,999,999.99999999.", or the same for a price, with the currency. */
    TOO_LARGE,

    /** "Quantity times price is at most 999,999,999,999 USD.", under the price ([FillValue.isAllowed]). */
    VALUE_TOO_LARGE,
}

/** What a typed quantity or price is: a number of hundred-millionths, or why it is refused. */
sealed interface TypedNumber {
    /** The number, in hundred-millionths, within its limits. */
    data class Read(val value: Long) : TypedNumber

    /** Why it is refused. */
    data class Refused(val problem: NumberProblem) : TypedNumber
}

/** The number, or null if it is refused. */
val TypedNumber.valueOrNull: Long?
    get() = (this as? TypedNumber.Read)?.value

/** Why it is refused, or null. */
val TypedNumber.problemOrNull: NumberProblem?
    get() = (this as? TypedNumber.Refused)?.problem

/**
 * The text of a quantity or price field, and what it is
 * (docs/apps/trades/spec.md, "Typing a number" and "The form for a buy or
 * sell").
 */
object NumberText {
    /** The most digits before the decimal mark that can count: those of [HundredMillionths.MOST]. */
    private const val MOST_WHOLE_DIGITS = 10

    /** What [typed] is as a quantity, which is above zero, with the phone's decimal [marks]. */
    fun quantity(typed: String, marks: DecimalMarks): TypedNumber = when (val read = read(typed, marks)) {
        TypedNumber.Read(0) -> TypedNumber.Refused(NumberProblem.ZERO)
        else -> read
    }

    /** What [typed] is as a price, which may be zero, with the phone's decimal [marks]. */
    fun price(typed: String, marks: DecimalMarks): TypedNumber = read(typed, marks)

    /**
     * The digits 0 to 9 with at most one decimal mark, as Budget reads an
     * amount: no grouping, no sign, no space. Up to
     * [HundredMillionths.PLACES] digits after the mark, also zeros.
     */
    private fun read(typed: String, marks: DecimalMarks): TypedNumber {
        if (typed.isEmpty()) return TypedNumber.Refused(NumberProblem.EMPTY)
        val markAt = typed.indexOfFirst(marks::isDecimalMark)
        val whole = if (markAt < 0) typed else typed.take(markAt)
        val part = if (markAt < 0) "" else typed.drop(markAt + 1)
        val digits = whole + part
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return TypedNumber.Refused(NumberProblem.NOT_DIGITS)
        if (part.length > HundredMillionths.PLACES) return TypedNumber.Refused(NumberProblem.TOO_MANY_PLACES)
        val counting = whole.trimStart('0')
        if (counting.length > MOST_WHOLE_DIGITS) return TypedNumber.Refused(NumberProblem.TOO_LARGE)
        // At most 18 digits, so at most HundredMillionths.MOST: it always fits in a Long.
        return TypedNumber.Read((counting + part.padEnd(HundredMillionths.PLACES, '0')).toLong())
    }

    /** The text of the quantity [value] in a field that edits it: the phone's decimal mark, no grouping and no zeros at the end. */
    fun ofQuantity(value: Long, marks: DecimalMarks): String = text(value, leastPlaces = 0, marks)

    /** The text of the price [value] in a field that edits it, as [ofQuantity] but with at least the decimal places of [currency]. */
    fun ofPrice(value: Long, currency: String, marks: DecimalMarks): String = text(value, Currencies.placesOf(currency), marks)

    private fun text(value: Long, leastPlaces: Int, marks: DecimalMarks): String {
        val number = HundredMillionths.decimal(BigInteger.valueOf(value)).stripTrailingZeros()
        return number.setScale(maxOf(number.scale(), leastPlaces)).toPlainString().replace('.', marks.decimal)
    }
}

/**
 * Shows quantities and prices in the phone's number format, with grouping
 * (docs/apps/trades/spec.md, "Prices and quantities", point 5). The number
 * comes from the exact value through ICU's `NumberFormatter`. Amounts are
 * shown by `MoneyFormat` of `core/money`.
 */
object NumberFormat {
    /** [value] hundred-millionths, a quantity or a sum of some, with no zeros at the end: "10", "0.25". */
    fun quantity(value: BigInteger, locale: Locale): String = number(value, leastPlaces = 0, locale)

    /** The price [value] with the code of [currency], at least its decimal places and more only as needed: "100.00 USD", "1.08345 USD", "1,250 JPY". */
    fun price(value: Long, currency: String, locale: Locale): String =
        "${number(BigInteger.valueOf(value), Currencies.placesOf(currency), locale)} $currency"

    private fun number(value: BigInteger, leastPlaces: Int, locale: Locale): String =
        NumberFormatter.withLocale(locale)
            .precision(Precision.minMaxFraction(leastPlaces, HundredMillionths.PLACES))
            .format(HundredMillionths.decimal(value))
            .toString()
}
