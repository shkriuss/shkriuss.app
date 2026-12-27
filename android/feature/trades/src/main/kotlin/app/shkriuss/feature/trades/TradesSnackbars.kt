package app.shkriuss.feature.trades

import app.shkriuss.core.data.AppUndo
import app.shkriuss.core.data.UndoSnackbars
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope

/** The snackbars of Trades (docs/apps/trades/spec.md, "Screens", "Counts" and "When things go wrong"). */
sealed interface TradesMessage {
    /** A snackbar with **Undo**. */
    sealed interface WithUndo : TradesMessage {
        /** What the button acts on. */
        val undo: Undo
    }

    /** "Trade deleted", "Buy deleted" or "Sell deleted", by [Undo.deleted]. */
    data class Deleted(override val undo: Undo) : WithUndo

    /** "Could not change your trades. Try again.", after an Undo that the database refused. It offers the same Undo again. */
    data class NotUndone(override val undo: Undo) : WithUndo

    /** "Could not change your trades. Try again.": the database refused a delete, or could not be read for a form. */
    data object NotChanged : TradesMessage

    /** "Trade added". */
    data object TradeAdded : TradesMessage

    /** "Could not save the currency. Try again." */
    data object CurrencyNotSaved : TradesMessage

    /** "Trades keeps 10,000 trades. Delete some to add more." */
    data object TooManyTrades : TradesMessage

    /** "Trades keeps 50,000 buys and sells. Delete some to add more." */
    data object TooManyFills : TradesMessage

    /** "The trade was deleted. Nothing was saved." */
    data object TradeWasDeleted : TradesMessage

    /** "The buy was deleted. Nothing was saved." or the same for a sell, by what its form called it. */
    data class FillWasDeleted(val side: Side) : TradesMessage
}

/** The one snackbar of Trades, which every screen shares. When its **Undo** ends, and what follows, is in [UndoSnackbars]. */
typealias TradesSnackbars = UndoSnackbars<TradesMessage, Undo>

/** The [TradesSnackbars] on [repository]. Its writes run in [scope], on [work]. */
fun TradesSnackbars(repository: TradesRepository, scope: CoroutineScope, work: CoroutineContext): TradesSnackbars =
    UndoSnackbars(TradesUndo(repository), scope, work)

/** What Trades itself knows of its **Undo**. */
private class TradesUndo(private val repository: TradesRepository) : AppUndo<TradesMessage, Undo> {
    override fun undoOf(message: TradesMessage): Undo? = (message as? TradesMessage.WithUndo)?.undo

    override fun idsOf(undo: Undo): Set<String> = undo.ids

    override fun couldNotUndo(undo: Undo): TradesMessage = TradesMessage.NotUndone(undo)

    override val couldNotChange: TradesMessage get() = TradesMessage.NotChanged

    override suspend fun undo(undo: Undo) {
        repository.undo(undo)
    }

    override suspend fun wipe(undo: Undo, whenWiped: () -> Unit) = repository.wipe(undo, whenWiped)

    /** The wipe did all there is to do. */
    override suspend fun afterUndo(undo: Undo) = Unit

    /** docs/apps/trades/spec.md, "A write fails", the wipe. */
    override val wipesAgainAtNextUndo: Boolean get() = true
}
