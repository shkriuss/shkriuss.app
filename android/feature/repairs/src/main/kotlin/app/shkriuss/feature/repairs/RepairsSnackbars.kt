package app.shkriuss.feature.repairs

import app.shkriuss.core.data.AppUndo
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.CopyResult
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope

/** What the snackbar of Repairs says (docs/apps/repairs/spec.md, "Screens", "Photos" and "A write fails"). */
sealed interface RepairsMessage {
    /** "Entry added". */
    data object EntryAdded : RepairsMessage

    /** "Repairs keeps 20,000 entries. Delete some to add more." */
    data object TooManyEntries : RepairsMessage

    /** "Entry deleted" or "Thing deleted", with **Undo** ([Undo.isOfThing]). */
    data class Deleted(val undo: Undo) : RepairsMessage

    /** "Could not change your repairs. Try again.", with the same **Undo** again: the database refused it. */
    data class UndoRefused(val undo: Undo) : RepairsMessage

    /** "Could not change your repairs. Try again.": the database refused a delete, or the read before a form. */
    data object NotChanged : RepairsMessage

    /** Why a photo was not added, or why the camera did not start. */
    data class PhotoNotAdded(val problem: PhotoProblem) : RepairsMessage

    /** How **Save a copy** ended: "Copy saved", or what went wrong. */
    data class Copied(val result: CopyResult) : RepairsMessage
}

/** The one snackbar of Repairs, for every screen. [UndoSnackbars] decides when its **Undo** ends, and what follows. */
typealias RepairsSnackbars = UndoSnackbars<RepairsMessage, Undo>

/** The [RepairsSnackbars] on [repository]. The writes run in [scope] on [work]. [afterUndo] runs after the end of each Undo. */
fun RepairsSnackbars(repository: RepairsRepository, scope: CoroutineScope, work: CoroutineContext, afterUndo: suspend () -> Unit): RepairsSnackbars {
    val app = object : AppUndo<RepairsMessage, Undo> {
        override fun undoOf(message: RepairsMessage): Undo? = when (message) {
            is RepairsMessage.Deleted -> message.undo
            is RepairsMessage.UndoRefused -> message.undo
            else -> null
        }

        override fun idsOf(undo: Undo): Set<String> = undo.ids

        override fun couldNotUndo(undo: Undo): RepairsMessage = RepairsMessage.UndoRefused(undo)

        override val couldNotChange: RepairsMessage = RepairsMessage.NotChanged

        override suspend fun undo(undo: Undo) = repository.undo(undo)

        override suspend fun wipe(undo: Undo, whenWiped: () -> Unit) = repository.wipe(undo, whenWiped)

        override suspend fun afterUndo(undo: Undo) = afterUndo()

        /** A wipe that the database refused waits for the next start (docs/apps/repairs/spec.md, "A write fails"). */
        override val wipesAgainAtNextUndo: Boolean = false
    }
    return UndoSnackbars(app, scope, work)
}
