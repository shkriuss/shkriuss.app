package app.shkriuss.feature.trades

import java.time.LocalDateTime

/** What a buy or sell holds: what Save writes of a new one, and what a form of a stored one compares with. */
data class FillContent(
    /** The side, the quantity and the price. */
    val dealing: Dealing,
    /** The day and time, to the minute. */
    val time: LocalDateTime,
    /** The fee, in minor units of the trade's currency. */
    val feeMinor: Long,
)

/** What Save writes of a new trade. Its lesson comes later. */
data class NewTrade(
    /** The asset's name. */
    val asset: String,
    /** The currency of its prices and fees. */
    val currency: String,
    /** Why it is opened, or empty. */
    val reason: String,
    /** Its first buy or sell. */
    val first: FillContent,
)

/**
 * What a Save of a trade changes. Null leaves a value as it is stored
 * then, so that it never brings back one that sync changed meanwhile
 * (docs/apps/trades/spec.md, "Rules of the three forms", rule 7).
 */
data class TradeEdit(
    /** The new name of the asset. */
    val asset: String? = null,
    /** The new currency. One with other decimal places than the stored one is not written: every stored fee would mean something else. */
    val currency: String? = null,
    /** The new reason. */
    val reason: String? = null,
    /** The new lesson. */
    val lesson: String? = null,
)

/** What a Save of a buy or sell changes, as for [TradeEdit]. The side, the quantity and the price are one, and so are the day and the time. */
data class FillEdit(
    /** The new side, quantity and price. */
    val dealing: Dealing? = null,
    /** The new day and time. */
    val time: LocalDateTime? = null,
    /** The new fee. */
    val feeMinor: Long? = null,
)

/** What a write of the repository did. */
enum class Written {
    /** It is written. */
    WRITTEN,

    /** It would have changed nothing, so nothing is written. */
    NO_CHANGE,

    /** The trade is deleted or not stored. Nothing is written. */
    TRADE_IS_GONE,

    /** The buy or sell is deleted or not stored. Nothing is written, not to its trade either. */
    FILL_IS_GONE,
}

/** How many trades and how many buys and sells are shown, for the limits of [TradesLimits]. */
data class ShownCounts(
    /** The shown trades. */
    val trades: Int,
    /** The shown buys and sells, of every trade. */
    val fills: Int,
) {
    /** Why no form of a new trade opens, or null if one does. It brings its first buy or sell. */
    val refusalOfATrade: TradesMessage?
        get() = if (trades >= TradesLimits.MOST_TRADES) TradesMessage.TooManyTrades else refusalOfAFill

    /** Why no form of a new buy or sell opens, or null if one does. */
    val refusalOfAFill: TradesMessage?
        get() = TradesMessage.TooManyFills.takeIf { fills >= TradesLimits.MOST_FILLS }
}
