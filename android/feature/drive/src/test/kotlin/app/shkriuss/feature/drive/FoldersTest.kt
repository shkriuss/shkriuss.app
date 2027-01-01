package app.shkriuss.feature.drive

import app.shkriuss.feature.drive.data.FolderHead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where each folder shows, also after a restore that brought folders whose own folder is gone, or that are in each other (docs/apps/drive/spec.md, "Where an item shows"). */
class FoldersTest {
    private fun folder(id: String, parent: String = FIRST_LEVEL, trashedAt: Long? = null) = FolderHead(id, createdAt = 0, parentId = parent, name = id, trashedAt = trashedAt)

    private fun Folders.ids(path: List<FolderHead>) = path.joinToString("/") { it.id }.also { check(all.isNotEmpty()) }

    @Test
    fun aFolderIsInTheOneItNames() {
        val tree = Folders(listOf(folder("c", "b"), folder("b", "a"), folder("a"), folder("d", "a")))
        assertEquals("a/b/c", tree.ids(tree.pathOf("c")))
        assertEquals(3, tree.levelOf("c"))
        assertEquals(0, tree.levelOf(FIRST_LEVEL))
        assertEquals("b", tree.placeOf("c"))
        assertEquals(setOf("b", "d"), tree.inside("a").map { it.id }.toSet())
        assertEquals(listOf("a"), tree.inside(FIRST_LEVEL).map { it.id })
        assertEquals(emptyList<FolderHead>(), tree.pathOf(FIRST_LEVEL))
        assertNull(tree["none"])
    }

    @Test
    fun aFolderWhoseFolderIsNotThereIsOnTheFirstLevel() {
        val tree = Folders(listOf(folder("a", "gone"), folder("b", "a")))
        assertEquals(FIRST_LEVEL, tree.placeOf("a"))
        assertEquals("a/b", tree.ids(tree.pathOf("b")))
        assertEquals(FIRST_LEVEL, tree.placeIn("gone"))
        assertEquals("a", tree.placeIn("a"))
    }

    /** Whatever order the database gives them in, a ring opens at its smallest `id`, and what hangs on it stays there. */
    @Test
    fun ofARingTheSmallestIdIsOnTheFirstLevel() {
        val ring = listOf(folder("b", "d"), folder("c", "b"), folder("d", "c"))
        val others = listOf(folder("a", "c"), folder("e", "a"), folder("z", "z"), folder("x"))
        permutations(ring).forEach { some ->
            listOf(some + others, others + some).forEach { all ->
                val tree = Folders(all)
                assertEquals("b", tree.ids(tree.pathOf("b")))
                assertEquals("b/c/d", tree.ids(tree.pathOf("d")))
                assertEquals("b/c/a/e", tree.ids(tree.pathOf("e")))
                assertEquals("z", tree.ids(tree.pathOf("z")))
                assertEquals(setOf("b", "z", "x"), tree.inside(FIRST_LEVEL).map { it.id }.toSet())
            }
        }
    }

    /** Only a folder of the ring itself holds the top one, and the top one holds itself. */
    @Test
    fun theTopOfARingIsHeldByTheOthersOfTheRing() {
        val tree = Folders(listOf(folder("b", "d"), folder("c", "b"), folder("d", "c"), folder("a", "c"), folder("e", "a"), folder("z", "z"), folder("x"), folder("y", "x")))
        val tops = listOf("b", "c", "d", "a", "e", "z", "x", "y", "none", FIRST_LEVEL).associateWith { tree.topOfRing(it)?.id }
        assertEquals(mapOf("c" to "b", "d" to "b"), tops.filterValues { it != null })
    }

    private fun <T> permutations(all: List<T>): List<List<T>> =
        if (all.size < 2) listOf(all) else all.flatMap { first -> permutations(all - first).map { listOf(first) + it } }

    @Test
    fun whatIsInATrashedFolderIsNotShown() {
        val tree = Folders(listOf(folder("a", trashedAt = 1), folder("b", "a"), folder("c", "b"), folder("d"), folder("e", "d", trashedAt = 1)))
        assertEquals(listOf(FIRST_LEVEL, "d"), listOf(FIRST_LEVEL, "a", "b", "c", "d", "e", "none").filter(tree::isShown))
        assertEquals(listOf("d"), tree.shownInside(FIRST_LEVEL).map { it.id })
        assertEquals(emptyList<FolderHead>(), tree.shownInside("d"))
    }

    @Test
    fun aFolderIsListedWithEveryFolderInIt() {
        val tree = Folders(listOf(folder("c", "b"), folder("b", "a"), folder("a"), folder("d", "a", trashedAt = 1), folder("e")))
        assertEquals(setOf("a", "b", "c", "d"), tree.withAllIn("a").map { it.id }.toSet())
        assertEquals(listOf("e"), tree.withAllIn("e").map { it.id })
        assertEquals(emptyList<FolderHead>(), tree.withAllIn("none"))
    }

    /** What is in the trash is no reason to refuse a move: it takes no level that shows. */
    @Test
    fun theLevelsOfAFolderCountWhatShows() {
        val tree = Folders(listOf(folder("top"), folder("a", "top"), folder("b", "a"), folder("c", "b", trashedAt = 1), folder("d", "c")))
        assertEquals(2, tree.levelsOf("a"))
        assertEquals(1, tree.levelsOf("b"))
        assertEquals(3, tree.levelsOf("top"))
        assertEquals(2, tree.levelsOf("top", without = setOf("b")))
        assertEquals("What is in it does not count either", 1, tree.levelsOf("top", without = setOf("a")))
        assertEquals("It counts itself", 1, tree.levelsOf("a", without = setOf("a", "b")))
    }

    /** A backup of another phone can hold any number of levels. */
    @Test
    fun aVeryDeepTreeIsNoProblem() {
        val all = (1..5_000).map { folder("%05d".format(it), if (it == 1) FIRST_LEVEL else "%05d".format(it - 1)) }.shuffled(java.util.Random(7))
        val tree = Folders(all)
        assertEquals(5_000, tree.levelOf("05000"))
        assertTrue(tree.isShown("05000"))
        assertFalse(Folders(all.map { if (it.id == "00001") it.copy(trashedAt = 1) else it }).isShown("05000"))
    }
}
