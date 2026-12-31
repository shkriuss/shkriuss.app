package app.shkriuss.feature.trades

import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.AmountText
import app.shkriuss.core.money.DecimalMarks
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.TypedAmount
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * The fields of a buy or sell as the user left them, in its own form and
 * in the one of a new trade (docs/apps/trades/spec.md, "The form for a buy
 * or sell"). [FillReading] says what the numbers are.
 */
data class FillFields(
    /** **Buy** or **Sell**. */
    val side: Side,
    /** **Quantity**, as typed. */
    val quantity: String,
    /** **Price**, as typed. */
    val price: String,
    /** **Fee**, as typed. Empty is no fee. */
    val fee: String,
    /** **Date** and **Time**. */
    val time: LocalDateTime,
) {
    /** With the day [day], held to the days that Trades keeps. The time stays. */
    internal fun on(day: LocalDate): FillFields = copy(time = day.coerceIn(TradeDays.FIRST, TradeDays.LAST).atTime(time.toLocalTime()))

    /** With the clock time [clock], to the minute. The day stays. */
    internal fun at(clock: LocalTime): FillFields = copy(time = time.toLocalDate().atTime(clock.hour, clock.minute))

    /** True if the time is later than [clock] shows: "That time has not come yet." It counts only once the date or the time differs from the [first] fields. */
    internal fun hasNotCome(first: FillFields, clock: TradesClock): Boolean = time != first.time && clock.hasNotCome(time)

    /** How the fields start. */
    internal companion object {
        /** The fields of a form that adds: empty numbers, at the current minute. */
        fun empty(side: Side, clock: TradesClock): FillFields = FillFields(side, quantity = "", price = "", fee = "", clock.minute)

        /** The fields of the form of a stored buy or sell, as the user would type them. So one that is not touched is always right. */
        fun of(content: FillContent, currency: String, marks: DecimalMarks): FillFields = FillFields(
            side = content.dealing.side,
            quantity = NumberText.ofQuantity(content.dealing.quantity, marks),
            price = NumberText.ofPrice(content.dealing.price, currency, marks),
            fee = if (content.feeMinor == 0L) "" else AmountText.of(content.feeMinor, currency, marks),
            time = content.time,
        )
    }
}

/** What the user does in the fields of a buy or sell. The form of one and the form of a new trade show the same fields. */
interface FillInput {
    /** The chip **Buy** or **Sell**. */
    fun onSideChange(side: Side)

    /** The user typed in **Quantity**. */
    fun onQuantityChange(text: String)

    /** The user typed in **Price**. */
    fun onPriceChange(text: String)

    /** The user typed in **Fee**. */
    fun onFeeChange(text: String)

    /** The user picked a **Date**. */
    fun onDateChange(day: LocalDate)

    /** The user picked a **Time**. */
    fun onTimeChange(time: LocalTime)

    /** True if the time picker refuses [time] on the form's day: "That time has not come yet." */
    fun hasNotCome(time: LocalTime): Boolean
}

/**
 * What the numbers in the fields of one form are, in the [currency] of the
 * trade and with the phone's decimal [marks]. A field that still says what
 * it said in the [first] ones is the number that is [stored], also after
 * the phone's language changed, so one that is not touched is always right.
 */
internal class FillReading(
    private val currency: String,
    private val marks: DecimalMarks,
    private val first: FillFields,
    /** The buy or sell that the form edits, or null in a form that adds one. */
    private val stored: FillContent? = null,
) {
    /** What is wrong in [fields] by the clock [clock]. The words of a product that is too large are under the price. */
    fun problems(fields: FillFields, clock: TradesClock): FormProblems {
        val quantity = quantity(fields)
        val price = price(fields)
        val tooMuch = quantity.valueOrNull?.let { q -> price.valueOrNull?.let { p -> !FillValue.isAllowed(q, p) } } == true
        return FormProblems(
            quantity = quantity.problemOrNull,
            price = if (tooMuch) NumberProblem.VALUE_TOO_LARGE else price.problemOrNull,
            fee = (fee(fields) as? TypedAmount.Refused)?.problem,
            time = fields.hasNotCome(first, clock),
        )
    }

    /** The line "Value 1,000.00 USD", or null while the quantity and the price cannot both be read. */
    fun value(fields: FillFields): Money? =
        dealing(fields)?.let { Money(FillValue.minorOf(it.quantity, it.price, currency), currency) }

    /** What Save writes, or null while a number is wrong. */
    fun content(fields: FillFields): FillContent? {
        val fee = fee(fields) as? TypedAmount.Amount ?: return null
        return dealing(fields)?.let { FillContent(it, fields.time, fee.minor) }
    }

    /** The side, the quantity and the price, or null while they cannot be read or their product is too large. */
    private fun dealing(fields: FillFields): Dealing? {
        val quantity = quantity(fields).valueOrNull ?: return null
        val price = price(fields).valueOrNull ?: return null
        return Dealing(fields.side, quantity, price).takeIf { FillValue.isAllowed(quantity, price) }
    }

    private fun quantity(fields: FillFields): TypedNumber =
        stored?.takeIf { fields.quantity == first.quantity }?.let { TypedNumber.Read(it.dealing.quantity) } ?: NumberText.quantity(fields.quantity, marks)

    private fun price(fields: FillFields): TypedNumber =
        stored?.takeIf { fields.price == first.price }?.let { TypedNumber.Read(it.dealing.price) } ?: NumberText.price(fields.price, marks)

    /** The fee. `AmountText` refuses an amount of nothing, which here means no fee: 0. */
    private fun fee(fields: FillFields): TypedAmount {
        if (stored != null && fields.fee == first.fee) return TypedAmount.Amount(stored.feeMinor)
        val read = AmountText.read(fields.fee, currency, marks, TradesLimits.MOST_FEE_MINOR)
        val nothing = read is TypedAmount.Refused && (read.problem == AmountProblem.EMPTY || read.problem == AmountProblem.ZERO)
        return if (nothing) TypedAmount.Amount(0) else read
    }
}
