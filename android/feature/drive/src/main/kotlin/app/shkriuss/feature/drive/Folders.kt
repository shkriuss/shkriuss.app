package app.shkriuss.feature.drive

import app.shkriuss.feature.drive.data.FolderHead

/**
 * Every folder that is not deleted, and where each one shows
 * (docs/apps/drive/spec.md, "Where an item shows"). A restore keeps the
 * newest edit of each record on its own, so it can bring a folder whose own
 * folder is gone, or folders that are in each other. These rules give every
 * item exactly one place, and nothing is written for them until a folder
 * leaves a ring ([topOfRing]).
 */
class Folders(
    /** The folders, with those in the trash, in no order. */
    val all: Collection<FolderHead>,
) {
    private val byId: Map<String, FolderHead> = all.associateBy { it.id }

    /** The `id` of the folder that each one shows in, or [FIRST_LEVEL]. */
    private val places: Map<String, String> = placesOf(byId)

    private val inEach: Map<String, List<FolderHead>> = all.groupBy { places.getValue(it.id) }

    /** The first level and every folder that is not in the trash: where an item can show. */
    private val shown: Set<String> by lazy {
        val found = mutableListOf(FIRST_LEVEL)
        var next = 0
        while (next < found.size) inside(found[next++]).forEach { if (it.trashedAt == null) found += it.id }
        found.toSet()
    }

    /** The folder [id], in the trash or not, or null if it is none. */
    operator fun get(id: String): FolderHead? = byId[id]

    /** Where the folder [id] shows: the `id` of a folder, or [FIRST_LEVEL]. */
    fun placeOf(id: String): String = places.getValue(id)

    /** Where an item shows that names the folder [id]: in it if it is stored and not deleted, else on the first level. */
    fun placeIn(id: String): String = if (id in byId) id else FIRST_LEVEL

    /** The folders that show in the folder [id], or on the [FIRST_LEVEL], in the trash or not. */
    fun inside(id: String): List<FolderHead> = inEach[id].orEmpty()

    /** The folders that show in the folder [id], or on the [FIRST_LEVEL], and were not moved to the trash themselves. */
    fun shownInside(id: String): List<FolderHead> = inside(id).filter { it.trashedAt == null }

    /** True if an item can show in [id]: it is the first level, or a folder that is there, and neither it nor one above it is in the trash. */
    fun isShown(id: String): Boolean = id in shown

    /** The folders from the first level down to the folder [id], with it. Empty for the first level. */
    fun pathOf(id: String): List<FolderHead> = generateSequence(byId[id]) { byId[places.getValue(it.id)] }.toList().asReversed()

    /** The level of the folder [id]: 1 on the first level, and 0 for the first level itself. */
    fun levelOf(id: String): Int = pathOf(id).size

    /**
     * The folder that shows on the first level only because it is in a ring
     * with the folder [id] above it ("Where an item shows", point 3). Null if
     * there is none. As soon as [id] names another folder, the ring is open,
     * and that one would show in the folder it names.
     */
    fun topOfRing(id: String): FolderHead? {
        val top = pathOf(id).firstOrNull() ?: return null
        return top.takeIf { it.id != id && it.parentId in byId && pathOf(it.parentId).any { inRing -> inRing.id == id } }
    }

    /** The folder [id] and every folder in it, on every level, each after the one it is in. */
    fun withAllIn(id: String): List<FolderHead> {
        val found = mutableListOf(byId[id] ?: return emptyList())
        var next = 0
        while (next < found.size) found += inside(found[next++].id)
        return found
    }

    /**
     * How many levels the shown folder [id] and the shown folders in it
     * take: 1 with none in it. The folders [without], and what is in them,
     * don't count: they move too, and not with this one.
     */
    fun levelsOf(id: String, without: Collection<String> = emptyList()): Int =
        generateSequence(listOf(id)) { level ->
            level.flatMap { shownInside(it) }.map { it.id }.filter { it !in without }.ifEmpty { null }
        }.count()

    private companion object {
        /** Each folder is in the one it names, or on the first level: if that one is not there, and for the smallest `id` of a ring. */
        fun placesOf(byId: Map<String, FolderHead>): Map<String, String> {
            val places = byId.mapValues { (_, folder) -> if (folder.parentId in byId) folder.parentId else FIRST_LEVEL }.toMutableMap()
            val done = mutableSetOf(FIRST_LEVEL)
            byId.keys.forEach { start ->
                val path = LinkedHashSet<String>()
                var id = start
                while (id !in done && path.add(id)) id = places.getValue(id)
                // The way came back to a folder that it had passed: from there on it is a ring.
                if (id !in done) places[path.dropWhile { it != id }.min()] = FIRST_LEVEL
                done += path
            }
            return places
        }
    }
}
