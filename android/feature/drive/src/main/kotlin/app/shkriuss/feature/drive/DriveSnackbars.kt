package app.shkriuss.feature.drive

import app.shkriuss.core.data.AppUndo
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.photos.files.CopyResult
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope

/**
 * What an **Undo** acts on: the items of one **Move to trash**, each with
 * the change number that it gave them (docs/apps/drive/spec.md, "The
 * trash", point 2). An item that changed since then has another one, and
 * the Undo passes over it.
 */
class TrashUndo internal constructor(
    /** The change number of each item, by its `id`. */
    internal val changes: Map<String, Long>,
) {
    /** How many items went to the trash: "3 items moved to the trash". */
    val items: Int get() = changes.size
}

/** What the one snackbar of Drive says. */
sealed interface DriveMessage {
    /** A message that offers **Undo**. */
    sealed interface WithUndo : DriveMessage {
        /** What the Undo acts on. */
        val undo: TrashUndo
    }

    /** "3 items moved to the trash". */
    data class Trashed(override val undo: TrashUndo) : WithUndo

    /** "Could not change your files. Try again.", after an Undo that the database refused. It offers the same Undo again. */
    data class NotUndone(override val undo: TrashUndo) : WithUndo

    /** "Could not change your files. Try again." */
    data object NotChanged : DriveMessage

    /** "3 items moved to Trips". [place] is the name of the folder, or empty for the first level. */
    data class ItemsMoved(val items: Int, val place: String) : DriveMessage

    /** "Restored to Trips". */
    data class ItemsRestored(val restored: Restored) : DriveMessage

    /** "12 files added". It shows only once the database is flushed: the user may delete the originals next. */
    data class FilesAdded(val files: Int) : DriveMessage

    /** How **Save a copy** ended: "Copy saved", or why not. */
    data class Copied(val result: CopyResult) : DriveMessage

    /** "Stopped. Part of the copy may be in the place you chose. Delete it there." */
    data object CopyStopped : DriveMessage
}

/** The one snackbar of Drive, which every screen shares. When its **Undo** ends, and what follows, is in [UndoSnackbars]. */
typealias DriveSnackbars = UndoSnackbars<DriveMessage, TrashUndo>

/** The [DriveSnackbars] on [repository]. Its writes run in [scope], on [work]. [afterUndo] runs each time an Undo ended: the move of the file keys goes on. */
fun DriveSnackbars(repository: DriveRepository, scope: CoroutineScope, work: CoroutineContext, afterUndo: suspend () -> Unit): DriveSnackbars =
    UndoSnackbars(DriveUndo(repository, afterUndo), scope, work)

/** What Drive itself knows of its **Undo**. The end of it wipes nothing: what was moved to the trash stays there. */
private class DriveUndo(private val repository: DriveRepository, private val afterUndo: suspend () -> Unit) : AppUndo<DriveMessage, TrashUndo> {
    override fun undoOf(message: DriveMessage): TrashUndo? = (message as? DriveMessage.WithUndo)?.undo

    /** The move of the file keys leaves these alone while the Undo is open: a new seal gives a file another change number. */
    override fun idsOf(undo: TrashUndo): Set<String> = undo.changes.keys

    override fun couldNotUndo(undo: TrashUndo): DriveMessage = DriveMessage.NotUndone(undo)

    override val couldNotChange: DriveMessage get() = DriveMessage.NotChanged

    override suspend fun undo(undo: TrashUndo) = repository.undo(undo)

    override suspend fun wipe(undo: TrashUndo, whenWiped: () -> Unit) = whenWiped()

    override suspend fun afterUndo(undo: TrashUndo) = afterUndo.invoke()

    /** No wipe of Drive's Undo can be refused, since there is none. */
    override val wipesAgainAtNextUndo: Boolean get() = false
}
