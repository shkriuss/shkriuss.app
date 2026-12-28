package app.shkriuss.feature.repairs

/**
 * What one delete did, for its **Undo** and for the wipe when that ends
 * (docs/apps/repairs/spec.md, "Deleting and the wipe"). Each record has the
 * change number that the delete gave it. One that changed since has
 * another, and then neither the Undo nor the wipe touches it: each record
 * counts on its own ("A press twice or late").
 */
class Undo internal constructor(
    /** The deleted thing, or null if one entry was deleted. */
    internal val thing: Step?,
    /** The deleted entries: the one, or those of the thing. */
    internal val entries: List<DeletedEntry>,
) {
    /** True for "Thing deleted", false for "Entry deleted". */
    val isOfThing: Boolean
        get() = thing != null

    /** The `id` of every deleted record. A sweep and the move of the file keys leave them alone while the Undo is open. */
    val ids: Set<String> by lazy {
        buildSet {
            thing?.let { add(it.id) }
            entries.forEach { entry ->
                add(entry.step.id)
                entry.photos.mapTo(this) { it.id }
            }
        }
    }

    /** One record of a delete, with the change number that the delete gave it. */
    internal class Step(val id: String, val change: Long)

    /** An entry and the photos that were deleted with it. */
    internal class DeletedEntry(val step: Step, val photos: List<Step>)
}
