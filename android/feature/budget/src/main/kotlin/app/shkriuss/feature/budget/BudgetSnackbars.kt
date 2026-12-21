package app.shkriuss.feature.budget

import android.database.SQLException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

/**
 * One showing of a snackbar: its [message], and its [number] among the
 * showings, so that the same words shown again are a showing of their
 * own, with their own time on the screen.
 */
data class Showing(val message: BudgetMessage, val number: Long)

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
 * 3). The Undo ends when its snackbar goes: its time runs out ([gone]),
 * another snackbar takes its place ([show]), it is pressed ([undo]), or
 * Budget leaves the screen or the destination changes ([endUndo]). If
 * Budget stops, the next start wipes. Then Budget wipes the records of
 * that action that are still deleted. A pressed Undo whose write the
 * database refuses does not end: it stays open in the snackbar that says
 * so ([BudgetMessage.UndoFailed]), and nothing is wiped until that one
 * goes.
 *
 * The write that makes an Undo and its snackbar take one turn ([offer]),
 * and so does the write of a pressed Undo, and the sweep ([sweep],
 * [inTurn]), which leaves alone the records of the open Undo. A press of
 * Undo takes its snackbar at once, before its write waits for its turn,
 * so nothing can end that Undo first. An Undo that ended, or whose press
 * waits for its write, counts as open until its wipe is done.
 */
class BudgetSnackbars(
    private val repository: BudgetRepository,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
) {
    private val shown = MutableStateFlow<BudgetMessage?>(null)
    private val showings = MutableStateFlow<Showing?>(null)
    private val turns = Mutex()

    /** Counts the showings, under [swapLock], with which [shown] and [showings] change together. */
    private var count = 0L
    private val swapLock = Any()

    /** The Undos that ended and whose wipe is not done yet. */
    private val ending = mutableListOf<Undo>()

    /** The ended Undos whose wipe failed, under its own lock: the next end of an Undo tries them again. */
    private val unwiped = mutableListOf<Undo>()

    /** True while the last [sweep] failed, under the lock of [unwiped]: the next end of an Undo tries it again. */
    private var sweepFailed = false

    /** Counts the times Budget left the screen or the destination changed ([endUndo]), under [leaveLock]. */
    private var leaves = 0L
    private val leaveLock = Any()

    /** The snackbar that shows now, or null. */
    val current: StateFlow<BudgetMessage?> = shown.asStateFlow()

    /** The showing of the snackbar that shows now, or null. The screen shows each showing once. */
    val showing: StateFlow<Showing?> = showings.asStateFlow()

    /** The records of the Undo that is open now, and of those that ended and whose wipe is not done yet. */
    val openUndoIds: Set<String>
        get() = shown.value?.offeredUndo?.ids.orEmpty() + synchronized(ending) { ending.flatMap { it.ids } }

    /**
     * The count of the times Budget left the screen or the destination
     * changed. A press of an action with **Undo** reads it where the press
     * arrives, before any of its work, and gives it to [offer].
     */
    fun leaveCount(): Long = synchronized(leaveLock) { leaves }

    /**
     * Runs [write], an action with **Undo** such as **Delete category**,
     * and shows the snackbar it gives, in one turn. [leavesAtPress] is the
     * [leaveCount] read where the press arrived. Null when it wrote
     * nothing. A refusal of the database goes to the caller. If Budget
     * left the screen, or the destination changed, between the press and
     * the end of [write], its snackbar would show after the leave: its
     * Undo ends at once instead.
     */
    suspend fun offer(leavesAtPress: Long, write: suspend () -> BudgetMessage?): BudgetMessage? =
        turns.withLock { offerInTurn(leavesAtPress, write) }

    private suspend fun offerInTurn(leavesAtPress: Long, write: suspend () -> BudgetMessage?): BudgetMessage? {
        val message = write() ?: return null
        synchronized(leaveLock) {
            val undo = message.offeredUndo
            if (leaves == leavesAtPress || undo == null) {
                show(message)
            } else {
                startEnding(undo)
                ended(undo)
            }
        }
        return message
    }

    /**
     * The sweep of every start: wipes every deleted record that is not
     * wiped yet, but those of an Undo that is still open, in a turn of its
     * own (docs/apps/budget/spec.md, "Deleting and the wipe", point 4). If
     * the database refuses it, nothing shows, and the next end of an Undo
     * tries it again, or else the next start ("A write fails").
     */
    suspend fun sweep() {
        // Its result is kept before its turn ends, so the write of every Undo after it, which waits for a turn, finds it.
        inTurn { openUndo ->
            try {
                repository.sweep(openUndo)
                synchronized(unwiped) { sweepFailed = false }
            } catch (_: SQLException) {
                synchronized(unwiped) { sweepFailed = true }
            }
        }
    }

    /** Runs [action] in a turn of its own, with the `id`s of the records of the Undo that is open now. No Undo is made or its write run meanwhile. */
    suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = turns.withLock { action(openUndoIds) }

    /** Shows [message] in place of the snackbar that shows now, whose Undo then ends. */
    fun show(message: BudgetMessage) {
        do {
            val before = shown.value
        } while (!replace(before, message))
    }

    /** The snackbar [message] went by itself: its time ran out, or it was swiped away. Its Undo ends. */
    fun gone(message: BudgetMessage) {
        replace(message, null)
    }

    /**
     * **Undo** in the snackbar [pressed], by default the one that shows
     * now. It counts once: a second press finds no snackbar. It counts for
     * nothing if another snackbar took the place of [pressed] before the
     * press arrived. The records come back, then those of the action that
     * changed meanwhile and are still deleted are wiped.
     *
     * If the database refuses the write, nothing came back and nothing is
     * wiped: the Undo stays open in a snackbar that says so and keeps
     * **Undo** ([BudgetMessage.UndoFailed]). If Budget left the screen, or
     * the destination changed, after the press and before the refused
     * write ended, the Undo ends at once instead, and the snackbar says
     * only that nothing changed.
     */
    fun undo(pressed: BudgetMessage? = null) {
        val message = pressed ?: shown.value ?: return
        val undo = message.offeredUndo ?: return
        // The press takes its snackbar at once, before its write waits for a turn, so no leave and no other snackbar can end its Undo first.
        // Its records count as ending before they stop counting as open, so the sweep never finds them as neither.
        startEnding(undo)
        // The snackbar goes and the leaves are read as one step, so a leave is before the press or after it.
        val leavesBefore = synchronized(leaveLock) { if (swap(message, null)) leaves else null }
        if (leavesBefore == null) {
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
                            // Its records count as open in the new snackbar before they stop counting as ending.
                            show(BudgetMessage.UndoFailed(undo))
                            stopEnding(undo)
                            false
                        } else {
                            show(BudgetMessage.CouldNotChange)
                            true
                        }
                    }
                }
            }
            if (ended) end(undo)
        }
    }

    /** Budget leaves the screen, or the destination changes: a snackbar with Undo goes, and its Undo ends. */
    fun endUndo() {
        synchronized(leaveLock) {
            leaves++
            val message = shown.value
            if (message?.offeredUndo != null) replace(message, null)
        }
    }

    /**
     * Shows [next] in place of [before], if [before] still shows, and ends
     * the Undo of [before]. Its records count as ending before they stop
     * counting as open, so the sweep never finds them as neither.
     */
    private fun replace(before: BudgetMessage?, next: BudgetMessage?): Boolean {
        val undo = before?.offeredUndo
        undo?.let(::startEnding)
        val replaced = swap(before, next)
        if (undo != null) {
            if (replaced) ended(undo) else stopEnding(undo)
        }
        return replaced
    }

    /** Shows [next] in place of [before], if [before] still shows, as a showing of its own. */
    private fun swap(before: BudgetMessage?, next: BudgetMessage?): Boolean = synchronized(swapLock) {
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
     * Wipes what is still deleted of [undo], and of every earlier Undo
     * whose wipe failed. A wipe that fails is tried again at the next end
     * of an Undo or the next start, and nothing shows (spec, "A write
     * fails"). Only then do the records of [undo] stop counting as open.
     * If the last [sweep] failed, it runs again after them.
     */
    private suspend fun end(undo: Undo) {
        val waiting = synchronized(unwiped) { unwiped.toList().also { unwiped.clear() } }
        try {
            for (each in waiting + undo) {
                try {
                    repository.wipe(each)
                } catch (_: SQLException) {
                    synchronized(unwiped) { unwiped += each }
                }
            }
        } finally {
            stopEnding(undo)
        }
        if (synchronized(unwiped) { sweepFailed }) sweep()
    }
}
