package app.shkriuss.feature.trades.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.trades.R

/** The words of Trades about its damaged file, for the question in place of its screens and for Settings. */
val TradesDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.trades_damaged_title,
    body = R.string.trades_damaged_body,
    startEmpty = R.string.trades_damaged_start_empty,
    delete = R.string.trades_damaged_delete,
    lost = mapOf(
        Remains.CHANGES to DamagedFileWords(
            title = R.string.trades_lost_title,
            body = R.string.trades_lost_body,
            startEmpty = R.string.trades_lost_start_empty,
            delete = R.string.trades_lost_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.trades_lost_title,
            body = R.string.trades_lost_nothing_body,
            startEmpty = R.string.trades_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)
