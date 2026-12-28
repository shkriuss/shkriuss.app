package app.shkriuss.feature.shelf

import app.shkriuss.core.data.AppUndo
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.CopyResult
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope

/** The snackbars of Shelf (docs/apps/shelf/spec.md, "Screens", "Photos" and "A write fails"). */
sealed interface ShelfMessage {
    /** A snackbar with **Undo**. */
    sealed interface WithUndo : ShelfMessage {
        /** What the button acts on. */
        val undo: Undo
    }

    /** "Item deleted" or "Place deleted", by [Undo.deleted]. */
    data class Deleted(override val undo: Undo) : WithUndo

    /** "Could not change your items. Try again.", after an Undo that the database refused. It offers the same Undo again. */
    data class NotUndone(override val undo: Undo) : WithUndo

    /** "Could not change your items. Try again.": the database refused a delete, or could not be read for a form. */
    data object NotChanged : ShelfMessage

    /** "Item added". */
    data object ItemAdded : ShelfMessage

    /** "Shelf keeps 10,000 items. Delete some to add more." */
    data object TooManyItems : ShelfMessage

    /** Why a photo was not added, or the camera did not start. */
    data class PhotoNotAdded(val problem: PhotoProblem) : ShelfMessage

    /** What **Save a copy** did: "Copy saved", or why no copy, or only a part of one, was saved. */
    data class Copied(val result: CopyResult) : ShelfMessage
}

/** The one snackbar of Shelf, which every screen shares. When its **Undo** ends, and what follows, is in [UndoSnackbars]. */
typealias ShelfSnackbars = UndoSnackbars<ShelfMessage, Undo>

/** The [ShelfSnackbars] on [repository]. Its writes run in [scope], on [work]. [afterUndo] runs each time an Undo ended: the move of the file keys goes on. */
fun ShelfSnackbars(repository: ShelfRepository, scope: CoroutineScope, work: CoroutineContext, afterUndo: suspend () -> Unit): ShelfSnackbars =
    UndoSnackbars(ShelfUndo(repository, afterUndo), scope, work)

/** What Shelf itself knows of its **Undo**. */
private class ShelfUndo(private val repository: ShelfRepository, private val afterUndo: suspend () -> Unit) : AppUndo<ShelfMessage, Undo> {
    override fun undoOf(message: ShelfMessage): Undo? = (message as? ShelfMessage.WithUndo)?.undo

    override fun idsOf(undo: Undo): Set<String> = undo.ids

    override fun couldNotUndo(undo: Undo): ShelfMessage = ShelfMessage.NotUndone(undo)

    override val couldNotChange: ShelfMessage get() = ShelfMessage.NotChanged

    override suspend fun undo(undo: Undo) = repository.undo(undo)

    override suspend fun wipe(undo: Undo, whenWiped: () -> Unit) = repository.wipe(undo, whenWiped)

    override suspend fun afterUndo(undo: Undo) = afterUndo.invoke()

    /** docs/apps/shelf/spec.md, "A write fails": a refused wipe is tried again at the next start. */
    override val wipesAgainAtNextUndo: Boolean get() = false
}
