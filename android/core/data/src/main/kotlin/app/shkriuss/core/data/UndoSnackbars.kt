package app.shkriuss.core.data

import android.database.SQLException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One showing of a snackbar: its [message], and its [number] among the
 * showings, so that the same words shown again are a showing of their own,
 * with their own time on the screen.
 */
data class SnackbarShowing<out M : Any>(val message: M, val number: Long)

/**
 * The one snackbar of an app that wipes the content of deleted records,
 * and the end of its **Undo**, which decides when that content goes
 * (docs/architecture/data.md, "What an app that wipes needs"). It holds no
 * screen: the app shows [showing] and says how it went. [app] is the app's
 * own part. The writes run in [scope], which lives as long as the app, on
 * [work].
 *
 * An Undo is open while its snackbar shows. It ends when that snackbar
 * goes: its time runs out ([gone]), another snackbar takes its place
 * ([show]), it is pressed ([undo]), or the app leaves the screen or the
 * destination changes ([endUndo]). Then the records of its action that are
 * still deleted are wiped. If the app stops first, its next start wipes
 * them. A pressed Undo that the database refuses does not end: it stays
 * open in a snackbar that says so.
 *
 * A press takes its snackbar at once, and only its write waits for a turn.
 * So no leave and no other snackbar can end that Undo first. An Undo that
 * was pressed or that ended counts as open until its wipe is done, or the
 * database refused the wipe: until then nothing else may write its records,
 * because the Undo and the wipe pass over a record whose change number
 * moved.
 */
class UndoSnackbars<M : Any, U : Any>(
    private val app: AppUndo<M, U>,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
) : UndoTurns {
    /** Held by whatever takes a turn, also while the database works. */
    private val turns = Mutex()

    /**
     * Held for each look at what follows and each change of it, and never
     * while the database works. So each step is seen whole: an Undo that
     * moves from its snackbar to [ending], or back, is never in neither.
     */
    private val lock = Any()
    private val shown = MutableStateFlow<M?>(null)
    private val showings = MutableStateFlow<SnackbarShowing<M>?>(null)

    /** Counts the showings. */
    private var count = 0L

    /** Counts the times the app left the screen or the destination changed ([endUndo]). */
    private var leaves = 0L

    /** The message that waits for the Undo to be over ([tell]). Only the last one waits, as only the last would show. */
    private var waiting: M? = null

    /** How many pressed Undos are not written yet: their snackbars are gone, and they are not over. */
    private var undoing = 0

    /** The record that the write of an [offer] may delete now, before its Undo shows. */
    private var offering: String? = null

    /** The Undos that were pressed or that ended, and whose wipe is not done yet. */
    private val ending = mutableSetOf<U>()

    /** The Undos that ended and whose wipe the database refused, if the app tries it again ([AppUndo.wipesAgainAtNextUndo]). */
    private val refusedWipes = mutableListOf<U>()

    /** The last [sweep], if the database refused it and the app tries it again. */
    private var refusedSweep: (suspend (openUndo: Set<String>) -> Unit)? = null

    /** The snackbar that shows now, or null. */
    val current: StateFlow<M?> = shown.asStateFlow()

    /** The showing of the snackbar that shows now, or null. The screen shows each showing once. */
    val showing: StateFlow<SnackbarShowing<M>?> = showings.asStateFlow()

    /** The records of the Undo that is open now, and of those that were pressed or ended and whose wipe is not done yet. */
    val openUndoIds: Set<String>
        get() = synchronized(lock) { (listOfNotNull(shownUndo()) + ending).flatMapTo(HashSet(), app::idsOf) }

    /**
     * True if an Undo may still bring back the record [id]: it is one of
     * [openUndoIds], or the one whose deletion an [offer] writes now. A
     * look without a turn, for sync, which runs beside the turns and must
     * not wait for them. Any other record goes at once, even while a turn
     * runs.
     */
    fun undoMayBringBack(id: String): Boolean = synchronized(lock) { id == offering || id in openUndoIds }

    /**
     * The count of the times the app left the screen or the destination
     * changed. A press of an action with **Undo** reads it where the press
     * arrives, before any of its work, and gives it to [offer].
     */
    fun leaveCount(): Long = synchronized(lock) { leaves }

    /**
     * Runs [write], an action with **Undo**, and shows the snackbar it
     * gives, in one turn. Null when it wrote nothing. A refusal of the
     * database goes to the caller.
     *
     * [leavesAtPress] is the [leaveCount] read where the press arrived. If
     * the app left the screen, or the destination changed, between the
     * press and the end of [write], the snackbar would show after the
     * leave: its Undo ends at once instead.
     *
     * [deleting] is the `id` of the record that [write] may delete. Of
     * several, it is the one that the others belong to, such as a note with
     * its files. Until the snackbar shows, an Undo may bring it back
     * ([undoMayBringBack]). Null if [write] deletes none that others can
     * belong to.
     */
    suspend fun offer(leavesAtPress: Long, deleting: String?, write: suspend () -> M?): M? = turns.withLock {
        synchronized(lock) { offering = deleting }
        try {
            write()?.also { showUnlessLeft(it, leavesAtPress) }
        } finally {
            synchronized(lock) { offering = null }
        }
    }

    private fun showUnlessLeft(message: M, leavesAtPress: Long) {
        val over = synchronized(lock) {
            val undo = app.undoOf(message)
            if (undo == null || leaves == leavesAtPress) replace(message) else undo.also(ending::add)
        }
        wipeInScope(over)
    }

    override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = turns.withLock { action(openUndoIds) }

    /**
     * Runs the app's sweep [write] in a turn of its own, with the records
     * that it must leave alone. If the database refuses it, nothing shows:
     * the next end of an Undo tries it again if the app says so
     * ([AppUndo.wipesAgainAtNextUndo]), else the next start.
     */
    suspend fun sweep(write: suspend (openUndo: Set<String>) -> Unit) {
        // Its result is kept before its turn ends, so every Undo that is made or written after it finds it.
        inTurn { openUndo ->
            val refused = try {
                write(openUndo)
                false
            } catch (_: SQLException) {
                true
            }
            synchronized(lock) { refusedSweep = write.takeIf { refused && app.wipesAgainAtNextUndo } }
        }
    }

    /** Shows [message], which follows a press, in place of the snackbar that shows now, whose Undo then ends. */
    fun show(message: M) {
        wipeInScope(synchronized(lock) { replace(message) })
    }

    /**
     * Shows [message], which comes by itself and not from a press, such as
     * why a photo was not added. It never ends an Undo: while one shows, or
     * a pressed one is written, it waits, and shows when that Undo is over.
     * Else it shows at once, in place of the snackbar that shows now, and
     * no older message waits any more.
     */
    fun tell(message: M): Unit = synchronized(lock) {
        if (shownUndo() != null || undoing > 0) {
            waiting = message
        } else {
            waiting = null
            put(message)
        }
    }

    /**
     * The snackbar [message] went by itself: its time ran out, or it was
     * swiped away. Its Undo ends. A message that waited shows.
     */
    fun gone(message: M) {
        val over = synchronized(lock) {
            if (shown.value != message) return
            replace(null).also { showWaiting() }
        }
        wipeInScope(over)
    }

    /**
     * The app leaves the screen, or the destination changes: a snackbar
     * with Undo goes, and its Undo ends. A message that waited shows.
     */
    fun endUndo() {
        val over = synchronized(lock) {
            leaves++
            val ended = if (shownUndo() != null) replace(null) else null
            showWaiting()
            ended
        }
        wipeInScope(over)
    }

    /**
     * **Undo** in the snackbar [pressed], by default the one that shows
     * now. It counts once: a second press finds no snackbar. It counts for
     * nothing if another snackbar took the place of [pressed] before the
     * press arrived. The records come back, then those of the action that
     * changed meanwhile and are still deleted are wiped.
     *
     * If the database refuses the write, nothing came back and nothing is
     * wiped: the Undo stays open in a snackbar that says so
     * ([AppUndo.couldNotUndo]), and can be pressed again. If the app left
     * the screen, or the destination changed, after the press, the Undo
     * ends instead, as at every leave, and the snackbar says only that
     * nothing changed ([AppUndo.couldNotChange]).
     */
    fun undo(pressed: M? = null) {
        val undo: U
        val leavesAtPress: Long
        synchronized(lock) {
            if (pressed != null && pressed != shown.value) return
            undo = shownUndo() ?: return
            leavesAtPress = leaves
            ending += undo
            undoing++
            put(null)
        }
        scope.launch(work) {
            val isOver = turns.withLock { writeUndo(undo, leavesAtPress) }
            if (isOver) end(undo)
        }
    }

    /** Writes the pressed [undo]. False if the database refused it and the Undo stays open in the snackbar that says so. */
    private suspend fun writeUndo(undo: U, leavesAtPress: Long): Boolean {
        val refused = try {
            app.undo(undo)
            false
        } catch (_: SQLException) {
            true
        }
        val staysOpen: Boolean
        val over = synchronized(lock) {
            undoing--
            staysOpen = refused && leaves == leavesAtPress
            if (staysOpen) ending -= undo
            val replaced = if (refused) replace(if (staysOpen) app.couldNotUndo(undo) else app.couldNotChange) else null
            showWaiting()
            replaced
        }
        wipeInScope(over)
        return !staysOpen
    }

    /** The Undo of the snackbar that shows now, or null. Called with [lock] held, as are the three below. */
    private fun shownUndo(): U? = shown.value?.let(app::undoOf)

    /** Shows [next], or nothing, in place of the snackbar that shows now. Returns the Undo that this ends, for [wipeInScope]. */
    private fun replace(next: M?): U? {
        val ended = shownUndo()?.also(ending::add)
        put(next)
        return ended
    }

    /** Shows [next] as a showing of its own, or nothing. */
    private fun put(next: M?) {
        shown.value = next
        showings.value = next?.let { SnackbarShowing(it, ++count) }
    }

    /** Shows the message that waited ([tell]), once no snackbar shows and every pressed Undo is written. */
    private fun showWaiting() {
        val message = waiting ?: return
        if (shown.value != null || undoing > 0) return
        waiting = null
        put(message)
    }

    /** Wipes the ended [undo], if there is one, without a wait for its caller. */
    private fun wipeInScope(undo: U?) {
        if (undo != null) scope.launch(work) { end(undo) }
    }

    /**
     * Wipes what is still deleted of [undo], and first of every earlier
     * Undo whose wipe was refused, if the app tries it again. Its records
     * stop counting as open inside the transaction of the wipe, or when the
     * database refused it. Then a refused sweep runs again, and the app
     * goes on ([AppUndo.afterUndo]).
     */
    private suspend fun end(undo: U) {
        val earlier = synchronized(lock) { refusedWipes.toList().also { refusedWipes.clear() } }
        try {
            earlier.forEach { wipe(it, whenWiped = {}) }
            wipe(undo, whenWiped = { isOver(undo) })
        } finally {
            isOver(undo)
        }
        synchronized(lock) { refusedSweep }?.let { sweep(it) }
        app.afterUndo(undo)
    }

    /** Wipes [undo]. If the database refuses it, nothing shows, and it is kept for the next end of an Undo if the app says so. */
    private suspend fun wipe(undo: U, whenWiped: () -> Unit) {
        try {
            app.wipe(undo, whenWiped)
        } catch (_: SQLException) {
            if (app.wipesAgainAtNextUndo) synchronized(lock) { refusedWipes += undo }
        }
    }

    private fun isOver(undo: U) {
        synchronized(lock) { ending -= undo }
    }
}
