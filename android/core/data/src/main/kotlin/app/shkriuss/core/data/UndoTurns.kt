package app.shkriuss.core.data

/**
 * The turns that the making of an **Undo** and the write of its press take
 * in an app that wipes the content of deleted records. What else writes
 * those records takes a turn too: the sweep, also the one before a backup,
 * and the move of the file keys. So none of them comes between the two for
 * a record of that Undo. It would wipe what the Undo brings back, or give
 * the record a new change number, which stops the Undo.
 *
 * What holds the app's snackbar implements it.
 */
interface UndoTurns {
    /**
     * Runs [action] in a turn of its own, with the `id`s of the records
     * that an Undo may still bring back: [action] leaves them alone. While
     * it runs, no Undo is made, and no press of one is written. An Undo can
     * still be pressed or end meanwhile. An Undo that ended counts as open
     * until its wipe is done, or the database refused it.
     */
    suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T
}
