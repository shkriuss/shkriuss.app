package app.shkriuss.feature.trades

import app.shkriuss.core.money.CurrencyDialogOpener

/** What opened the currency dialog, which closes with it (docs/apps/trades/spec.md, "The currency dialog"). */
enum class CurrencyOpener : CurrencyDialogOpener {
    /** The form "New trade". */
    NEW_TRADE_FORM,

    /** The form "Edit trade", which offers only some currencies. */
    TRADE_FORM,

    /** The row **Currency** of Settings. */
    SETTINGS,
}
