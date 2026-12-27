package app.shkriuss.feature.budget

import app.shkriuss.core.data.AppUndo
import app.shkriuss.core.data.UndoSnackbars
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope

/** The snackbars of Budget (docs/apps/budget/spec.md, "Screens" and "A write fails"). */
sealed interface BudgetMessage {
    /** "Entry deleted", with **Undo**. */
    data class EntryDeleted(val undo: Undo) : BudgetMessage

    /** "Category deleted", with **Undo**. */
    data class CategoryDeleted(val undo: Undo) : BudgetMessage

    /** "Entry added". */
    data object EntryAdded : BudgetMessage

    /** "Could not change your budget. Try again.": a delete or an Undo that the database refused. */
    data object CouldNotChange : BudgetMessage

    /**
     * "Could not change your budget. Try again.", with **Undo**: the
     * database refused the write of a pressed Undo. Its Undo stays open in
     * this snackbar, so it can be pressed again, and nothing is wiped
     * until this snackbar goes, as in Notes.
     */
    data class UndoFailed(val undo: Undo) : BudgetMessage

    /**
     * "December 2026 has ended. Nothing was changed.": the limit dialog of
     * [month] was saved after that month ended (spec, "The limit dialog").
     */
    data class MonthEnded(val month: Int) : BudgetMessage

    /** "Could not save the currency. Try again.": the choice in Settings that the database refused. */
    data object CurrencyNotSaved : BudgetMessage
}

/** The [Undo] of a snackbar that offers it, or null. */
val BudgetMessage.offeredUndo: Undo?
    get() = when (this) {
        is BudgetMessage.EntryDeleted -> undo
        is BudgetMessage.CategoryDeleted -> undo
        is BudgetMessage.UndoFailed -> undo
        else -> null
    }

/**
 * The one snackbar of Budget, which every screen shares, and the end of
 * its **Undo** (docs/apps/budget/spec.md, "Deleting and the wipe", point
 * 3). When and how that wipes is in [UndoSnackbars].
 */
typealias BudgetSnackbars = UndoSnackbars<BudgetMessage, Undo>

/** The [BudgetSnackbars] on [repository]. Its writes run in [scope], on [work]. */
fun BudgetSnackbars(repository: BudgetRepository, scope: CoroutineScope, work: CoroutineContext): BudgetSnackbars =
    UndoSnackbars(BudgetUndo(repository), scope, work)

/** What Budget itself knows of its **Undo**. */
private class BudgetUndo(private val repository: BudgetRepository) : AppUndo<BudgetMessage, Undo> {
    override fun undoOf(message: BudgetMessage): Undo? = message.offeredUndo

    override fun idsOf(undo: Undo): Set<String> = undo.ids

    override fun couldNotUndo(undo: Undo): BudgetMessage = BudgetMessage.UndoFailed(undo)

    override val couldNotChange: BudgetMessage = BudgetMessage.CouldNotChange

    override suspend fun undo(undo: Undo) {
        repository.undo(undo)
    }

    override suspend fun wipe(undo: Undo, whenWiped: () -> Unit) {
        repository.wipe(undo, whenWiped)
    }

    /** Budget stores no files, so no move of the file keys waits for the end of an Undo. */
    override suspend fun afterUndo(undo: Undo) = Unit

    /** docs/apps/budget/spec.md, "A write fails", the wipe. */
    override val wipesAgainAtNextUndo: Boolean = true
}
