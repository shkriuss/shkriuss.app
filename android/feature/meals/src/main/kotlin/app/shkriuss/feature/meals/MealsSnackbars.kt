package app.shkriuss.feature.meals

import android.database.SQLException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The snackbars of Meals (docs/apps/meals/spec.md, "Screens", "Photos" and "A write fails"). */
sealed interface MealsMessage {
    /** "Meal deleted", with **Undo**. */
    data class MealDeleted(val undo: Undo) : MealsMessage

    /** "Meal added". */
    data object MealAdded : MealsMessage

    /** "Meals keeps 50,000 meals. Delete some to add more." */
    data object MealsFull : MealsMessage

    /** "Could not change your meals. Try again.": a delete that the database refused. */
    data object CouldNotChange : MealsMessage

    /**
     * "Could not change your meals. Try again.", with **Undo**: the
     * database refused the write of a pressed Undo. Its Undo stays open in
     * this snackbar, so it can be pressed again, and nothing is wiped
     * until this snackbar goes (docs/apps/meals/spec.md, "A write fails").
     */
    data class UndoFailed(val undo: Undo) : MealsMessage

    /** Why a photo was not added, or the camera did not start. */
    data class NotAdded(val problem: PhotoProblem) : MealsMessage

    /** What **Save a copy** did: "Copy saved", or why no copy, or only part of one, was saved. */
    data class Copy(val result: CopyResult) : MealsMessage
}

/**
 * One showing of a snackbar: its [message], and its [number] among the
 * showings, so that the same words shown again are a showing of their own,
 * with their own time on the screen.
 */
data class Showing(val message: MealsMessage, val number: Long)

/** The [Undo] of a snackbar that offers it, or null. */
val MealsMessage.offeredUndo: Undo?
    get() = when (this) {
        is MealsMessage.MealDeleted -> undo
        is MealsMessage.UndoFailed -> undo
        else -> null
    }

/**
 * The turns that the making and the press of an **Undo** take, so that a
 * write that gives a record a new change number, such as the move of the
 * file keys or the sweep, never comes between them for a record of that
 * Undo.
 */
interface UndoTurns {
    /**
     * Runs [action] in a turn of its own, with the `id`s of the records of
     * the Undo that is open now. No Undo is made or pressed while it runs.
     */
    suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T
}

/**
 * The one snackbar of Meals, which Today, History, a day and the form
 * share, and the end of its **Undo** (docs/apps/meals/spec.md, "Deleting
 * and the wipe", point 2, as in Notes). The Undo ends when its snackbar
 * goes: its time runs out ([gone]), another snackbar takes its place
 * ([show]), it is pressed ([undo]), or Meals leaves the screen or the
 * destination changes ([endUndo]). If Meals stops, the next start wipes.
 * Then Meals wipes the records of that action that are still deleted, and
 * goes on with the move of the file keys ([afterUndo]). A pressed Undo
 * whose write the database refuses does not end: it stays open in the
 * snackbar that says so ([MealsMessage.UndoFailed]), and nothing is wiped
 * until that one goes.
 *
 * A message that comes by itself and not from a press, such as why a
 * photo was not added, never takes the place of a snackbar with Undo: it
 * waits, and shows when that Undo is over ([tell]). So a photo that fails
 * never ends an Undo.
 *
 * The write that makes an Undo and its snackbar take one turn ([offer]).
 * A press of Undo takes its snackbar at once, and its write takes a
 * turn. The move of the file keys and the sweep leave alone the records
 * of the open Undo ([inTurn]), so they never give such a record a new
 * change number, which would stop the Undo. An Undo that ended counts as
 * open until its wipe is done, because the wipe leaves alone a record
 * whose change number moved.
 */
class MealsSnackbars(
    private val repository: MealsRepository,
    private val afterUndo: suspend () -> Unit,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
) : UndoTurns {
    private val shown = MutableStateFlow<MealsMessage?>(null)
    private val showings = MutableStateFlow<Showing?>(null)
    private val turns = Mutex()

    /** Counts the showings, under [swapLock], with which [shown] and [showings] change together. */
    private var count = 0L
    private val swapLock = Any()

    /**
     * The message that waits for the Undo to be over ([tell]), under
     * [swapLock]. Only the last one waits, as only the last would show.
     */
    private var waiting: MealsMessage? = null

    /**
     * True while the write of a pressed Undo runs, under [swapLock]: its
     * snackbar is gone then, and its Undo is not over.
     */
    private var undoing = false

    /** The Undos that ended and whose wipe is not done yet. */
    private val ending = mutableListOf<Undo>()

    /** The meal that the write of an [offer] may delete now, before its Undo shows: sync reads it beside the turns. */
    @Volatile
    private var offering: String? = null

    /** Counts the times Meals left the screen or the destination changed ([endUndo]), under [leaveLock]. */
    private var leaves = 0L
    private val leaveLock = Any()

    /** The snackbar that shows now, or null. */
    val current: StateFlow<MealsMessage?> = shown.asStateFlow()

    /** The showing of the snackbar that shows now, or null. The screen shows each showing once. */
    val showing: StateFlow<Showing?> = showings.asStateFlow()

    /** The records of the Undo that is open now, and of those that ended and whose wipe is not done yet. */
    val openUndoIds: Set<String>
        get() = shown.value?.offeredUndo?.ids.orEmpty() + synchronized(ending) { ending.flatMap { it.ids } }

    /**
     * The count of the times Meals left the screen or the destination
     * changed. A press of an action with **Undo** reads it where the press
     * arrives, before any of its work, and gives it to [offer].
     */
    fun leaveCount(): Long = synchronized(leaveLock) { leaves }

    /**
     * Runs [write], an action with **Undo** such as **Delete**, and shows
     * the snackbar it gives, in one turn. [leavesAtPress] is the
     * [leaveCount] read where the press arrived. [deleting] is the meal
     * that [write] may delete: until its snackbar shows, an Undo may bring
     * it back ([undoMayBringBack]). Null when it wrote nothing. A refusal
     * of the database goes to the caller. If Meals left the screen, or the
     * destination changed, between the press and the end of [write], its
     * snackbar would show after the leave: its Undo ends at once instead.
     */
    suspend fun offer(leavesAtPress: Long, deleting: String? = null, write: suspend () -> MealsMessage?): MealsMessage? = turns.withLock {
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
     * meal whose deletion an [offer] writes now, before its Undo shows. A
     * look without a turn, for sync, which runs beside the turns and must
     * not wait for them: a deleted meal can look wiped while its Undo is
     * open. Any other record goes at once, even while a turn runs.
     */
    fun undoMayBringBack(id: String): Boolean = id == offering || id in openUndoIds

    /** Shows [message], which follows a press, in place of the snackbar that shows now, whose Undo then ends. */
    fun show(message: MealsMessage) {
        do {
            val before = shown.value
        } while (!replace(before, message))
    }

    /**
     * Shows [message], which comes by itself and not from a press: why a
     * photo was not added, or what **Save a copy** did. It never takes the
     * place of a snackbar with Undo, nor shows while a pressed Undo is
     * written: it waits, and shows when that Undo is over. With no Undo
     * open it shows at once, in place of the snackbar that shows now, and
     * no older message waits any more.
     */
    fun tell(message: MealsMessage) {
        synchronized(swapLock) {
            val before = shown.value
            if (before?.offeredUndo != null || undoing) {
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
    fun gone(message: MealsMessage) {
        replace(message, null)
        showWaiting()
    }

    /**
     * Shows [next] in place of [before], if [before] still shows, and ends
     * the Undo of [before]. Its records count as ending before they stop
     * counting as open, so the move never finds them as neither.
     */
    private fun replace(before: MealsMessage?, next: MealsMessage?): Boolean {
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
     * waits for its turn, and counts also if Meals leaves the screen or
     * another snackbar shows meanwhile. The records come back, then those
     * of the action that changed meanwhile and are still deleted are
     * wiped.
     *
     * If the database refuses the write, nothing came back and nothing is
     * wiped: the Undo stays open in a snackbar that says so and keeps
     * **Undo** ([MealsMessage.UndoFailed]), so the press can be tried
     * again. It ends when that snackbar goes. If Meals left the screen, or
     * the destination changed, while the refused write ran, that snackbar
     * would show after the leave: the Undo ends at once instead, as at
     * every leave, and the snackbar says only that nothing changed.
     */
    fun undo(pressed: MealsMessage? = null) {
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
                            show(MealsMessage.UndoFailed(undo))
                            stopEnding(undo)
                            false
                        } else {
                            show(MealsMessage.CouldNotChange)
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
     * then until [pressWritten], no message that came by itself shows.
     */
    private fun press(message: MealsMessage): Boolean = synchronized(swapLock) {
        swap(message, null).also { undoing = it }
    }

    /** The write of the pressed Undo is over, refused or not: a message that waited shows, unless a snackbar shows now. */
    private fun pressWritten() {
        synchronized(swapLock) { undoing = false }
        showWaiting()
    }

    /** Shows the message that waited ([tell]), once no snackbar shows and no pressed Undo is being written. */
    private fun showWaiting() {
        synchronized(swapLock) {
            val message = waiting ?: return
            if (shown.value == null && !undoing) {
                waiting = null
                swap(null, message)
            }
        }
    }

    /**
     * Meals leaves the screen, or the destination changes: a snackbar with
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
    private fun swap(before: MealsMessage?, next: MealsMessage?): Boolean = synchronized(swapLock) {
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
     * counting as open in the wipe's transaction, or when the wipe fails.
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
        afterUndo()
    }
}
