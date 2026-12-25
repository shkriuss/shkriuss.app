package app.shkriuss.feature.notes

import android.database.SQLException
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The snackbars of Notes (docs/apps/notes/spec.md, "Screens", "Files" and "A write fails"). */
sealed interface NotesMessage {
    /** "Note deleted", with **Undo**. */
    data class NoteDeleted(val undo: Undo) : NotesMessage

    /** "File removed", with **Undo**. */
    data class FileRemoved(val undo: Undo) : NotesMessage

    /** "Notes keeps 5,000 notes. Delete some to add more." */
    data object NotesFull : NotesMessage

    /** "Could not change your notes. Try again.": a delete, a remove or a pin that the database refused. */
    data object CouldNotChange : NotesMessage

    /**
     * "Could not change your notes. Try again.", with **Undo**: the
     * database refused the write of a pressed Undo. Its Undo stays open in
     * this snackbar, so it can be pressed again, and nothing is wiped
     * until this snackbar goes (docs/apps/notes/spec.md, "A write fails").
     */
    data class UndoFailed(val undo: Undo) : NotesMessage

    /** Why a picked file was not added. */
    data class NotAdded(val problem: AddProblem) : NotesMessage

    /** What **Save a copy** did: "Copy saved", or why no copy, or only part of one, was saved. */
    data class Copy(val result: CopyResult) : NotesMessage
}

/**
 * One showing of a snackbar: its [message], and its [number] among the
 * showings, so that the same words shown again are a showing of their own,
 * with their own time on the screen.
 */
data class Showing(val message: NotesMessage, val number: Long)

/** The [Undo] of a snackbar that offers it, or null. */
val NotesMessage.offeredUndo: Undo?
    get() = when (this) {
        is NotesMessage.NoteDeleted -> undo
        is NotesMessage.FileRemoved -> undo
        is NotesMessage.UndoFailed -> undo
        else -> null
    }

/**
 * The turns that the making of an **Undo** and the write of its press
 * take, so that a write that gives a record a new change number, such as
 * the move of the file keys, never comes between them for a record of that
 * Undo.
 */
interface UndoTurns {
    /**
     * Runs [action] in a turn of its own, with the `id`s of the records of
     * the Undo that is open now. While it runs, no Undo is made, and no
     * press of one is written.
     */
    suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T
}

/**
 * The one snackbar of Notes, which the list, an open note and the image
 * view share, and the end of its **Undo** (docs/apps/notes/spec.md,
 * "Removing a file, and the wipe", point 2). The Undo ends when its
 * snackbar goes: its time runs out ([gone]), another snackbar takes its
 * place ([show]), it is pressed ([undo]), or Notes leaves the screen or
 * the destination changes ([endUndo]). If Notes stops, the next start
 * wipes. Then Notes wipes the records of that action that are still
 * deleted, and goes on with the move of the file keys ([afterUndo]).
 * A pressed Undo whose write the database refuses does not end: it stays
 * open in the snackbar that says so ([NotesMessage.UndoFailed]), and
 * nothing is wiped until that one goes.
 *
 * A message that comes by itself and not from a press, why a picked file
 * was not added, never takes the place of a snackbar with Undo: it waits,
 * and shows when that Undo is over ([tell]). So a file that fails never
 * ends an Undo.
 *
 * The write that makes an Undo and its snackbar take one turn ([offer]).
 * A press of Undo takes its snackbar at once, and its write takes a turn.
 * The move of the file keys seals each record in a turn of its own and
 * leaves alone the records of the open Undo ([inTurn]), so it never gives
 * such a record a new change number, which would stop the Undo
 * (spec, "Before the recovery key: the file key move", point 3). An Undo
 * that ended counts as open until its wipe is done, because the wipe
 * leaves alone a record whose change number moved.
 */
class NotesSnackbars(
    private val repository: NotesRepository,
    private val afterUndo: suspend () -> Unit,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
    private val isAdding: (noteId: String) -> Boolean = { false },
) : UndoTurns {
    private val shown = MutableStateFlow<NotesMessage?>(null)
    private val showings = MutableStateFlow<Showing?>(null)
    private val turns = Mutex()

    /** Counts the showings, under [swapLock], with which [shown] and [showings] change together. */
    private var count = 0L
    private val swapLock = Any()

    /**
     * The message about an add that waits for the Undo to be over
     * ([tell]), under [swapLock]. Only the last one waits, as only the
     * last would show.
     */
    private var waiting: NotesMessage? = null

    /**
     * How many pressed Undos are not written yet, under [swapLock]: their
     * snackbars are gone then, and they are not over.
     */
    private var undoing = 0

    /** The Undos that ended and whose wipe is not done yet. */
    private val ending = mutableListOf<Undo>()

    /** The note that the write of an [offer] may delete now, before its Undo shows: sync reads it beside the turns. */
    @Volatile
    private var offering: String? = null

    /** Notes that closed and may have been kept only for a removed file or an add still to come ([closedKept]). */
    private val kept = mutableSetOf<String>()

    /** Held while a closed note is looked at again, and while a note opens: one never runs inside the other. */
    private val looks = Mutex()

    /** Counts the times Notes left the screen or the destination changed ([endUndo]), under [leaveLock]. */
    private var leaves = 0L
    private val leaveLock = Any()

    /** The snackbar that shows now, or null. */
    val current: StateFlow<NotesMessage?> = shown.asStateFlow()

    /** The showing of the snackbar that shows now, or null. The screen shows each showing once. */
    val showing: StateFlow<Showing?> = showings.asStateFlow()

    /** The records of the Undo that is open now, and of those that ended and whose wipe is not done yet. */
    val openUndoIds: Set<String>
        get() = shown.value?.offeredUndo?.ids.orEmpty() + synchronized(ending) { ending.flatMap { it.ids } }

    /**
     * The count of the times Notes left the screen or the destination
     * changed. A press of an action with **Undo** reads it where the press
     * arrives, before any of its work, and gives it to [offer].
     */
    fun leaveCount(): Long = synchronized(leaveLock) { leaves }

    /**
     * Runs [write], an action with **Undo** such as **Delete note**, and
     * shows the snackbar it gives, in one turn. [leavesAtPress] is the
     * [leaveCount] read where the press arrived. [deleting] is the note
     * that [write] may delete: until its snackbar shows, an Undo may bring
     * it back ([undoMayBringBack]). Null when it wrote nothing. A refusal
     * of the database goes to the caller. If Notes left the screen, or the
     * destination changed, between the press and the end of [write], its
     * snackbar would show after the leave: its Undo ends at once instead.
     */
    suspend fun offer(leavesAtPress: Long, deleting: String? = null, write: suspend () -> NotesMessage?): NotesMessage? = turns.withLock {
        offering = deleting
        try {
            val message = write() ?: return@withLock null
            synchronized(leaveLock) {
                val undo = message.offeredUndo
                if (leaves == leavesAtPress || undo == null) {
                    show(message)
                } else {
                    startEnding(undo)
                    ended(undo)
                }
            }
            message
        } finally {
            // Its Undo shows, or is ending, by now: the open Undo's records take over.
            offering = null
        }
    }

    override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = turns.withLock {
        action(openUndoIds)
    }

    /**
     * True if an Undo may still bring back the record [id]: it is a record
     * of the Undo that is open, or of one whose wipe is not done, or the
     * note whose deletion an [offer] writes now, before its Undo shows. A
     * look without a turn, for sync, which runs beside the turns and must
     * not wait for them. Any other record goes at once, even while a turn
     * runs.
     */
    fun undoMayBringBack(id: String): Boolean = id == offering || id in openUndoIds

    /** Shows [message], which follows a press, in place of the snackbar that shows now, whose Undo then ends. */
    fun show(message: NotesMessage) {
        do {
            val before = shown.value
        } while (!replace(before, message))
    }

    /**
     * Shows [message], which comes by itself and not from a press: why a
     * picked file was not added. It never takes the place of a snackbar
     * with Undo, nor shows while a pressed Undo is written, so a file
     * that fails never ends an Undo: it waits, and shows when that Undo
     * is over. With no Undo open it shows at once, in place of the
     * snackbar that shows now, and no older message waits any more.
     */
    fun tell(message: NotesMessage) {
        synchronized(swapLock) {
            val before = shown.value
            if (before?.offeredUndo != null || undoing > 0) {
                waiting = message
            } else {
                waiting = null
                // The snackbar changes only under this lock, so the swap finds the one that was just read.
                swap(before, message)
            }
        }
    }

    /**
     * The snackbar [message] went by itself: its time ran out, or it was
     * swiped away. Its Undo ends. A message that waited shows.
     */
    fun gone(message: NotesMessage) {
        replace(message, null)
        showWaiting()
    }

    /**
     * Shows [next] in place of [before], if [before] still shows, and ends
     * the Undo of [before]. Its records count as ending before they stop
     * counting as open, so the move never finds them as neither.
     */
    private fun replace(before: NotesMessage?, next: NotesMessage?): Boolean {
        val undo = before?.offeredUndo
        undo?.let(::startEnding)
        val replaced = swap(before, next)
        if (undo != null) {
            if (replaced) ended(undo) else stopEnding(undo)
        }
        return replaced
    }

    /**
     * **Undo** in the snackbar [pressed], by default the one that shows
     * now. It counts once: a second press finds no snackbar. It counts for
     * nothing if another snackbar took the place of [pressed] before the
     * press arrived. The press takes its snackbar at once; its write then
     * waits for its turn, and counts also if Notes leaves the screen or
     * another snackbar shows meanwhile. The records come back, then those
     * of the action that changed meanwhile and are still deleted are
     * wiped.
     *
     * If the database refuses the write, nothing came back and nothing is
     * wiped: the Undo stays open in a snackbar that says so and keeps
     * **Undo** ([NotesMessage.UndoFailed]), so the press can be tried
     * again. It ends when that snackbar goes. If Notes left the screen, or
     * the destination changed, while the refused write ran, that snackbar
     * would show after the leave: the Undo ends at once instead, as at
     * every leave, and the snackbar says only that nothing changed.
     *
     * Until the write is over, a message about an add waits ([tell]). It
     * shows then, unless a snackbar shows.
     */
    fun undo(pressed: NotesMessage? = null) {
        val message = pressed ?: shown.value ?: return
        val undo = message.offeredUndo ?: return
        // The press takes its snackbar at once, before its write waits for a turn, so no leave and no other snackbar can
        // end its Undo first. Its records count as ending before they stop counting as open, so the sweep and the move of
        // the file keys never find them as neither.
        startEnding(undo)
        // The snackbar goes and the leaves are read as one step, so a leave is before the press or after it.
        val leavesBefore = synchronized(leaveLock) { if (press(message)) leaves else null }
        if (leavesBefore == null) {
            // Another snackbar took its place before the press arrived: that ended the Undo, and the press counts for nothing.
            stopEnding(undo)
            return
        }
        scope.launch(work) {
            val ended = turns.withLock {
                try {
                    repository.undo(undo)
                    true
                } catch (_: SQLException) {
                    synchronized(leaveLock) {
                        if (leaves == leavesBefore) {
                            // Its records count as open in the new snackbar before they stop counting as ending, so the
                            // move of the file keys never finds them as neither.
                            show(NotesMessage.UndoFailed(undo))
                            stopEnding(undo)
                            false
                        } else {
                            show(NotesMessage.CouldNotChange)
                            true
                        }
                    }
                } finally {
                    pressWritten()
                }
            }
            if (ended) end(undo)
        }
    }

    /**
     * Takes the pressed snackbar [message] off, if it still shows. From
     * then until [pressWritten], no message about an add shows.
     */
    private fun press(message: NotesMessage): Boolean = synchronized(swapLock) {
        swap(message, null).also { if (it) undoing++ }
    }

    /** The write of the pressed Undo is over, refused or not: a message that waited shows, unless a snackbar shows now. */
    private fun pressWritten() {
        synchronized(swapLock) { undoing-- }
        showWaiting()
    }

    /** Shows the message that waited ([tell]), once no snackbar shows and every pressed Undo is written. */
    private fun showWaiting() {
        synchronized(swapLock) {
            val message = waiting ?: return
            if (shown.value == null && undoing == 0) {
                waiting = null
                swap(null, message)
            }
        }
    }

    /**
     * The note [noteId] closes and is about to be looked at: an empty
     * note is deleted when it closes, but a removed file whose Undo may
     * still bring it back counts as a file and keeps the note, and while
     * files are being added to it, it is not looked at. So once the Undo
     * of a file removed from it or its last add ends, the note is looked
     * at again ([lookAgain]), and deleted if it is empty then (spec,
     * "Saving", point 3). Called before the look, so an Undo or an add
     * that ends meanwhile finds it.
     */
    fun closedKept(noteId: String) = synchronized(kept) { kept += noteId }

    /** The note [noteId] was deleted as it closed: nothing is left to look at. */
    fun forget(noteId: String) = synchronized(kept) { kept -= noteId }

    /**
     * The note [noteId] opens, and is read after this. It waits for a look
     * at it that runs now, and it is not looked at again until it closes.
     * So a note is never deleted while it opens or is open.
     */
    suspend fun opening(noteId: String) = looks.withLock { synchronized(kept) { kept -= noteId } }

    /**
     * Looks again at the closed note [noteId], once the Undo of a file
     * removed from it or its last add ended: it is deleted if it is empty,
     * unless it opened again meanwhile or files are still being added to
     * it. A note still kept, for example by another removed file whose
     * Undo is open, is looked at again when that ends.
     */
    suspend fun lookAgain(noteId: String) = looks.withLock {
        if (synchronized(kept) { noteId !in kept } || isAdding(noteId)) return@withLock
        val deleted = try {
            repository.deleteIfEmpty(noteId)
        } catch (_: SQLException) {
            // The empty note stays, as when it closes. It shows as "Empty note" in the list.
            false
        }
        if (deleted) forget(noteId)
    }

    /**
     * Notes leaves the screen, or the destination changes: a snackbar with
     * Undo goes, and its Undo ends. A message that waited shows.
     */
    fun endUndo() {
        synchronized(leaveLock) {
            leaves++
            val message = shown.value
            if (message?.offeredUndo != null) replace(message, null)
        }
        showWaiting()
    }

    /** Shows [next] in place of [before], if [before] still shows, as a showing of its own. */
    private fun swap(before: NotesMessage?, next: NotesMessage?): Boolean = synchronized(swapLock) {
        if (!shown.compareAndSet(before, next)) return@synchronized false
        showings.value = next?.let { Showing(it, ++count) }
        true
    }

    private fun startEnding(undo: Undo) = synchronized(ending) { ending += undo }

    private fun stopEnding(undo: Undo) = synchronized(ending) { ending.remove(undo) }

    private fun ended(undo: Undo) {
        scope.launch(work) { end(undo) }
    }

    /**
     * Wipes what is still deleted of [undo]. A wipe that fails is tried
     * again at the next start, and nothing shows. Its records stop
     * counting as open in the wipe's transaction, or when the wipe fails:
     * not after the streams go, so that a file that sync brings for its
     * note meanwhile is not left as it came (spec, "A file of a deleted
     * note", point 4).
     */
    private suspend fun end(undo: Undo) {
        var stopped = false
        try {
            repository.wipe(undo) {
                stopEnding(undo)
                stopped = true
            }
        } catch (_: SQLException) {
            // The next start wipes it (spec, "A write fails").
        } finally {
            if (!stopped) stopEnding(undo)
        }
        if (undo.action == Undo.Action.FILE_REMOVED) lookAgain(undo.note.id)
        afterUndo()
    }
}

/**
 * The move of the file keys from the random `file-key` to the one from
 * the recovery key (docs/apps/notes/spec.md, "Before the recovery key: the
 * file key move"). Notes runs it at every start, when it comes back from
 * a screen of `core/security`, when an Undo ends, pressed or not, and
 * before it goes on after the first-need dialog.
 *
 * It loads the file keys only while [fileKeysUsable] is true: while
 * Notes is on the screen and its gate is open. Otherwise it does not
 * start, or it stops before the next page of keys or the next file, and
 * it goes on in [scope] once Notes may use the keys again
 * (docs/security/crypto-design.md, "Keys in memory", point 5). It asks
 * after each wait, for a turn or for the database, and not before it:
 * Notes may leave the screen while the move waits.
 *
 * For each file whose wrapped key is not sealed by the current key,
 * deleted ones that are not wiped too, it seals the key again, one record
 * per transaction, with `updatedAt` as it was. It leaves alone the
 * records of the Undo that is still open, asked for each record in the
 * turn of the Undo ([undoTurns]). Only when every
 * such key is sealed again, holding [fileKeys] so that no add runs, and
 * the new seals are flushed to storage, does it call
 * `finishFileKeyMove()`. A file whose add began before the recovery key
 * was there can bring a key of the old keyset after the move has looked:
 * the same run seals it too. A key that cannot be sealed again keeps the
 * move pending: Notes never ends it by itself.
 *
 * The rows of a damaged database that is put aside cannot be sealed
 * again. While [mayHaveSetAside] says that there may be one, the old
 * keys are kept for it (docs/security/crypto-design.md, "The keys of a
 * damaged database").
 *
 * Once a run has finished the move, it calls [moved] once: the records
 * of files wait for sync while the move is pending, and they may go now
 * (docs/apps/notes/spec.md, "Sync", pokes). A run that sync asks for,
 * after a new recovery key, pokes nothing ([run]).
 */
class FileKeyMove(
    private val repository: NotesRepository,
    private val crypto: ShkCrypto,
    private val fileKeys: Mutex,
    private val undoTurns: UndoTurns,
    private val work: CoroutineContext,
    private val fileKeysUsable: Flow<Boolean>,
    scope: CoroutineScope,
    private val mayHaveSetAside: suspend () -> Boolean,
    private val moved: () -> Unit = {},
) {
    private val moving = Mutex()

    /** True while a move waits to go on, because Notes could not use the file keys when it was to load them. */
    private val waits = MutableStateFlow(false)

    init {
        scope.launch(work) {
            // Each turn looks at the values as they are now, so a wait that a run sets while another holds [moving] is
            // never missed: a collector of both flows could see no change and never go on.
            while (true) {
                waits.first { it }
                fileKeysUsable.first { it }
                run()
            }
        }
    }

    /** Moves what it can. True if no move is pending after it. With [poke], the end of the move tells the Sync app. */
    suspend fun run(poke: Boolean = true): Boolean = withContext(work) {
        moving.withLock {
            finished = false
            waits.value = false
            try {
                move()
            } catch (_: BlobException) {
                false
            } catch (_: SQLException) {
                false
            } catch (_: IllegalStateException) {
                // finishFileKeyMove() refuses an app that has no keys from a recovery key yet.
                false
            } catch (_: IOException) {
                // A keyset file that cannot be read or written now, such as on a full disk: the move stays pending.
                false
            } finally {
                if (finished && poke) moved()
            }
        }
    }

    /** True once this run has finished the move. Only read and written while [moving] is held. */
    private var finished = false

    private suspend fun move(): Boolean {
        val setup = crypto.setup
        if (!setup.fileKeyMoveIsPending()) return true
        if (!mayLoadKeys()) return false
        if (!crypto.status().hasDerivedKeys) return false
        val needsNewSeal = { wrapped: ByteArray -> !crypto.files.isSealedByCurrentKey(wrapped) }
        do {
            val toSeal = repository.filesToSealAgain(emptySet(), ::mayLoadKeys, needsNewSeal) ?: return false
            if (!sealEach(toSeal, needsNewSeal)) return false
            val left = fileKeys.withLock {
                // No add runs now: each holds the lock from its key to its record. A key wrapped meanwhile is checked here.
                val notSealed = repository.filesToSealAgain(emptySet(), ::mayLoadKeys, needsNewSeal) ?: return false
                if (notSealed.isEmpty()) return finish()
                notSealed
            }
            // The files of an open Undo wait for its end, which runs the move again. A file this turn did not know was
            // added meanwhile, and nothing else would run the move for it: it gets a turn now.
        } while (!toSeal.containsAll(left))
        return false
    }

    /**
     * Seals the key of each file of [toSeal] again, but for the files of
     * an Undo that is open. False if Notes may not load the keys any more,
     * or if a key could not be sealed again.
     */
    private suspend fun sealEach(toSeal: List<String>, needsNewSeal: (ByteArray) -> Boolean): Boolean {
        var allSealed = true
        for (id in toSeal) {
            if (!mayLoadKeys()) return false
            try {
                // Asked again for each record, in the turn of the Undo: an Undo made meanwhile keeps its change numbers.
                val goesOn = undoTurns.inTurn { openUndo ->
                    id in openUndo || repository.sealAgain(id, ::mayLoadKeys, needsNewSeal, crypto.files::sealAgain)
                }
                if (!goesOn) return false
            } catch (_: BlobException) {
                // Damaged, or sealed by a key that is gone: the move stays pending (spec, point 5).
                allSealed = false
            }
        }
        return allSealed
    }

    /** Ends the move, holding [fileKeys], once no record holds a key that the old keyset sealed. False if it cannot be done now. */
    private suspend fun finish(): Boolean {
        // The new seals reach the storage before the old keys go: a power loss could otherwise bring the old seals back.
        if (!repository.flushWrites()) return false
        val keepOld = mayHaveSetAside()
        if (!mayLoadKeys()) return false
        // Water finishes the move at once, because it stores no files. Notes finishes it only here: after this call Notes
        // can never open a key that the old keyset sealed.
        crypto.setup.finishFileKeyMove(keepOld)
        finished = true
        return true
    }

    /** True if Notes may load the file keys now. If not, the move waits until it may. */
    private suspend fun mayLoadKeys(): Boolean {
        if (fileKeysUsable.first()) return true
        waits.value = true
        return false
    }
}
