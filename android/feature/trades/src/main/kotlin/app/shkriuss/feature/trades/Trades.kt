package app.shkriuss.feature.trades

import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.Money
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime

/** Whether something was bought or sold (docs/apps/trades/spec.md, "Table `fill`"). */
enum class Side(
    /** The value of the column `side`. */
    val code: Int,
) {
    /** **Buy**, "Bought". */
    BUY(0),

    /** **Sell**, "Sold". */
    SELL(1),
    ;

    /** The sides by their codes. */
    companion object {
        /** The side with [code], or null: `TradesRules` stores no other. */
        fun ofCode(code: Int): Side? = entries.firstOrNull { it.code == code }
    }
}

/** What a buy or sell says of what was traded. In a form the three count as one (docs/apps/trades/spec.md, "Rules of the three forms", rule 7). */
data class Dealing(
    /** Bought or sold. */
    val side: Side,
    /** How much, in hundred-millionths. */
    val quantity: Long,
    /** The price of one, in hundred-millionths of the trade's currency. */
    val price: Long,
)

/** One time some of an asset was bought or sold. In the code a buy or sell is a fill, as its table is called. */
data class Fill(
    /** The record's `id`. */
    val id: String,
    /** When it was added, in milliseconds since 1970 UTC. It decides only between two with the same [time]. */
    val createdAt: Long,
    /** What was traded. */
    val dealing: Dealing,
    /** The day and time as the clock showed them or as the user set them, to the minute. No moment in UTC. */
    val time: LocalDateTime,
    /** The fee, in minor units of the trade's currency. */
    val feeMinor: Long,
) {
    /** What it holds, for its form. */
    val content: FillContent
        get() = FillContent(dealing, time, feeMinor)

    /** The order of a trade: by day, time, when it was added, and `id` (docs/apps/trades/spec.md, "The result", point 6). */
    companion object {
        /** The earliest first. */
        val ORDER: Comparator<Fill> = compareBy({ it.time }, { it.createdAt }, { it.id })
    }
}

/** The value of a buy or sell: its quantity times its price (docs/apps/trades/spec.md, "The result", point 1). */
object FillValue {
    /** The most of quantity times price: 999,999,999,999 whole units of the currency, before it is rounded. */
    const val MOST_UNITS: Long = 999_999_999_999L

    /** The product of a quantity and a price has twice their decimal places. */
    private const val PRODUCT_PLACES = 2 * HundredMillionths.PLACES

    private val MOST_PRODUCT: BigInteger = BigInteger.valueOf(MOST_UNITS).multiply(BigInteger.TEN.pow(PRODUCT_PLACES))

    /** True if [quantity] times [price] is within the limit. The product can pass 64 bits, so it is exact at any size. */
    fun isAllowed(quantity: Long, price: Long): Boolean = product(quantity, price) <= MOST_PRODUCT

    /** The value in minor units of [currency], worked out exactly and then rounded once. A half goes up: 3 at 0.335 USD is 101. */
    fun minorOf(quantity: Long, price: Long, currency: String): Long =
        BigDecimal(product(quantity, price), PRODUCT_PLACES)
            .setScale(Currencies.placesOf(currency), RoundingMode.HALF_UP)
            .unscaledValue()
            .longValueExact()

    private fun product(quantity: Long, price: Long): BigInteger = BigInteger.valueOf(quantity).multiply(BigInteger.valueOf(price))
}

/** What came of a closed trade. */
enum class Outcome {
    /** Above zero. */
    WON,

    /** Below zero. */
    LOST,

    /** Zero. */
    EVEN,
    ;

    /** The outcomes by their results. */
    companion object {
        /** The outcome of the result [minor]. */
        fun of(minor: BigInteger): Outcome = when (minor.signum()) {
            1 -> WON
            -1 -> LOST
            else -> EVEN
        }
    }
}

/**
 * What the buys and sells of one trade add up to. Nothing of it is stored:
 * it is worked out from them each time (docs/apps/trades/spec.md, "The
 * result", point 5). Every sum is exact at any size.
 */
data class TradeSums(
    /** The currency of every amount here. */
    val currency: String,
    /** The quantity bought, in hundred-millionths. */
    val boughtQuantity: BigInteger,
    /** The quantity sold, in hundred-millionths. */
    val soldQuantity: BigInteger,
    /** The values of the buys, in minor units. */
    val boughtMinor: BigInteger,
    /** The values of the sells, in minor units. */
    val soldMinor: BigInteger,
    /** The fees of all of them, in minor units. */
    val feesMinor: BigInteger,
    /** The earliest buy or sell in [Fill.ORDER], or null if there is none. */
    val first: Fill?,
    /** The latest one, or null. */
    val last: Fill?,
) {
    /** What is open, in hundred-millionths: above zero the trade holds it, below zero it is short of it. */
    val held: BigInteger = boughtQuantity - soldQuantity

    /** True with at least one buy or sell and as much bought as sold. Any other trade is open. */
    val isClosed: Boolean = last != null && held.signum() == 0

    /** The result in minor units: the sells, minus the buys, minus every fee. Null while the trade is open. */
    val resultMinor: BigInteger? = if (isClosed) soldMinor - boughtMinor - feesMinor else null

    /** The day of the first buy or sell: "since". */
    val since: LocalDate?
        get() = first?.time?.toLocalDate()

    /** The day of the last buy or sell of a closed trade: "Closed Wed, 16 Dec 2026". It counts whole in the month and the year of that day. */
    val closedOn: LocalDate?
        get() = if (isClosed) last?.time?.toLocalDate() else null

    /** The sums of a trade. */
    companion object {
        /** The sums of [fills], in any order, of a trade in [currency]. */
        fun of(fills: List<Fill>, currency: String): TradeSums {
            val (buys, sells) = fills.partition { it.dealing.side == Side.BUY }
            return TradeSums(
                currency,
                boughtQuantity = buys.exactSum { it.dealing.quantity },
                soldQuantity = sells.exactSum { it.dealing.quantity },
                boughtMinor = buys.exactSum { it.valueMinor(currency) },
                soldMinor = sells.exactSum { it.valueMinor(currency) },
                feesMinor = fills.exactSum { it.feeMinor },
                first = fills.minWithOrNull(Fill.ORDER),
                last = fills.maxWithOrNull(Fill.ORDER),
            )
        }
    }
}

/** The value of this buy or sell in minor units of [currency], its trade's. */
fun Fill.valueMinor(currency: String): Long = FillValue.minorOf(dealing.quantity, dealing.price, currency)

/** The value of this buy or sell in [currency], its trade's: the amount at the end of its row. */
fun Fill.value(currency: String): Money = Money(valueMinor(currency), currency)

/** What of the asset these buys and sells leave open, in hundred-millionths: [TradeSums.held]. */
fun List<Fill>.held(): BigInteger =
    exactSum { if (it.dealing.side == Side.BUY) it.dealing.quantity else -it.dealing.quantity }

/** The sum of [value] over these, past 64 bits too: ten of the largest quantities already pass them. */
internal fun <T> Iterable<T>.exactSum(value: (T) -> Long): BigInteger = fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(value(item)) }

/** A trade that is shown, with all that its page needs. */
data class Trade(
    /** The record's `id`. */
    val id: String,
    /** The asset's name. */
    val asset: String,
    /** The currency of its prices and fees. */
    val currency: String,
    /** Why it was opened, or empty. */
    val reason: String,
    /** What the user learned, or empty. */
    val lesson: String,
    /** Its buys and sells that are not deleted, the earliest first ([Fill.ORDER]). */
    val fills: List<Fill>,
) {
    /** What they add up to. */
    val sums: TradeSums = TradeSums.of(fills, currency)
}

/** A trade that is shown, as the list and Results count it: without its two texts. */
data class TradeLine(
    /** The record's `id`. */
    val id: String,
    /** When it was added, in milliseconds since 1970 UTC. */
    val createdAt: Long,
    /** The asset's name. */
    val asset: String,
    /** What its buys and sells add up to. */
    val sums: TradeSums,
)

/** Every trade that is shown, in no order, and the settings currency, as one read of the database gave them. */
data class Journal(
    /** The trades. */
    val trades: List<TradeLine>,
    /** The settings currency, which Results shows first. */
    val currency: String,
)
