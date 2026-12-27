package app.shkriuss.core.data

/**
 * What only the app knows of its **Undo**: which messages offer it, how it
 * brings its records back, and how it wipes them. An app that wipes the
 * content of deleted records gives it to [UndoSnackbars]
 * (docs/architecture/data.md, "What an app that wipes needs").
 *
 * Nothing here has a default. A wrong answer can wipe a record that Undo
 * was to bring back, or leave deleted content on the phone, so each app
 * says it in its own code.
 *
 * [M] is a message of the app's snackbar. [U] is the app's Undo: the
 * records of one action, each with the change number that the action gave
 * it. The database refuses a write with an `android.database.SQLException`.
 */
interface AppUndo<M : Any, U : Any> {
    /** The Undo that [message] offers, or null. */
    fun undoOf(message: M): U?

    /** The `id` of every record of [undo]. While it is open, the sweep and the move of the file keys leave them alone. */
    fun idsOf(undo: U): Set<String>

    /** The message after the database refused the write of a pressed Undo. It offers [undo] again, so that nothing is wiped while it shows. */
    fun couldNotUndo(undo: U): M

    /** The same message without the Undo: the app left the screen while the refused write ran, and that ended the Undo. */
    val couldNotChange: M

    /** Brings back the records of [undo] that did not change since, in one transaction. */
    suspend fun undo(undo: U)

    /**
     * Wipes the records of [undo] that are still deleted and did not change
     * since, in one transaction. It calls [whenWiped] last inside that
     * transaction: from then on no Undo can bring them back.
     */
    suspend fun wipe(undo: U, whenWiped: () -> Unit)

    /** What the app does each time an Undo ended, pressed or not, after its wipe, also after one that the database refused. */
    suspend fun afterUndo(undo: U)

    /**
     * True if a wipe or a sweep that the database refused is tried again
     * when the next Undo ends. False if it waits for the next start.
     */
    val wipesAgainAtNextUndo: Boolean
}
