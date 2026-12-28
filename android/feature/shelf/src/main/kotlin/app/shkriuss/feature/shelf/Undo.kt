package app.shkriuss.feature.shelf

/**
 * What an **Undo** acts on: the records of one delete, each with the change
 * number that the delete gave it (docs/apps/shelf/spec.md, "Deleting and
 * the wipe"). A record that changed since then has another change number,
 * and neither the Undo nor its wipe touches it. Each counts on its own.
 */
class Undo internal constructor(
    /** What was deleted: the words of the snackbar. */
    val deleted: Deleted,
    /** The `id` of the deleted item or place. */
    internal val id: String,
    /** Its change number. */
    internal val change: Long,
    /** The change number of each photo deleted with the item, by its `id`. The items of a deleted place are not written, so none is here. */
    internal val photoChanges: Map<String, Long> = emptyMap(),
) {
    /** The two snackbars of a delete. */
    enum class Deleted {
        /** "Item deleted". */
        ITEM,

        /** "Place deleted". */
        PLACE,
    }

    /** The `id` of every deleted record. A sweep and the move of the file keys leave them alone while the Undo is open. */
    val ids: Set<String>
        get() = photoChanges.keys + id
}
