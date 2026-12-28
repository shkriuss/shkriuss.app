package app.shkriuss.feature.trades

import android.os.Bundle

/** Of a typed text, Android keeps the first so many characters while Trades waits in the background (docs/apps/trades/spec.md, "On this phone only"). */
private const val MOST_KEPT = 10_000

/** What Android keeps of this typed text: its start, in whole characters. Android stops an app that gives it too much to keep. */
internal fun String.start(): String =
    if (codePointCount(0, length) <= MOST_KEPT) this else substring(0, offsetByCodePoints(0, MOST_KEPT))

/** These fields, for Android to keep. */
internal fun FillFields.toBundle(): Bundle = Bundle().also {
    it.putInt(SIDE, side.code)
    it.putString(QUANTITY, quantity.start())
    it.putString(PRICE, price.start())
    it.putString(FEE, fee.start())
    it.putInt(DAY, time.storedDay)
    it.putInt(MINUTE, time.storedMinute)
}

/** The fields that [toBundle] kept, or null if they are not all there. */
internal fun Bundle.toFillFields(): FillFields? {
    if (!containsKey(DAY) || !containsKey(MINUTE)) return null
    return FillFields(
        side = Side.ofCode(getInt(SIDE, -1)) ?: return null,
        quantity = getString(QUANTITY) ?: return null,
        price = getString(PRICE) ?: return null,
        fee = getString(FEE) ?: return null,
        time = timeOf(getInt(DAY), getInt(MINUTE)),
    )
}

/** What a stored buy or sell held when its form opened, for Android to keep. */
internal fun FillContent.toBundle(): Bundle = Bundle().also {
    it.putInt(SIDE, dealing.side.code)
    it.putLong(QUANTITY, dealing.quantity)
    it.putLong(PRICE, dealing.price)
    it.putLong(FEE, feeMinor)
    it.putInt(DAY, time.storedDay)
    it.putInt(MINUTE, time.storedMinute)
}

/** The content that [toBundle] kept. */
internal fun Bundle.toFillContent(): FillContent? {
    val side = Side.ofCode(getInt(SIDE, -1)) ?: return null
    return FillContent(Dealing(side, getLong(QUANTITY), getLong(PRICE)), timeOf(getInt(DAY), getInt(MINUTE)), getLong(FEE))
}

private const val SIDE = "side"
private const val QUANTITY = "quantity"
private const val PRICE = "price"
private const val FEE = "fee"
private const val DAY = "day"
private const val MINUTE = "minute"
