package app.shkriuss.feature.trades

/**
 * What an **Undo** acts on: the records of one delete, each with the change
 * number that the delete gave it (docs/apps/trades/spec.md, "Deleting and
 * the wipe"). A record that changed since then has another change number,
 * and neither the Undo nor its wipe touches it. Each counts on its own.
 */
class Undo internal constructor(
    /** What was deleted: the words of the snackbar. */
    val deleted: Deleted,
    /** The `id` of the trade that the records belong to. */
    internal val tradeId: String,
    /** The change number of the deleted trade, or null if only a buy or sell of it was deleted. */
    internal val tradeChange: Long?,
    /** The change number of each deleted buy and sell, by its `id`. */
    internal val fillChanges: Map<String, Long>,
) {
    /** The three snackbars of a delete. */
    enum class Deleted {
        /** "Trade deleted". */
        TRADE,

        /** "Buy deleted". */
        BUY,

        /** "Sell deleted". */
        SELL,
    }

    /** The `id` of every deleted record. A sweep leaves them alone while the Undo is open. */
    val ids: Set<String>
        get() = if (tradeChange == null) fillChanges.keys else fillChanges.keys + tradeId
}
