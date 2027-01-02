package app.shkriuss.feature.drive

import app.shkriuss.feature.drive.data.FileHead
import app.shkriuss.feature.drive.data.FolderHead
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The order of the lists, the search and the totals (docs/apps/drive/spec.md, "Files", "Search", "Trash" and "Settings"). It needs Android's own list of letters. */
@RunWith(RobolectricTestRunner::class)
class ListsTest {
    private fun file(name: String, folderId: String = FIRST_LEVEL, id: String = name, createdAt: Long = 0, size: Long = 1, trashedAt: Long? = null) =
        FileHead(id, createdAt, folderId, name, "application/pdf", size, modifiedAt = null, trashedAt = trashedAt)

    private fun folder(name: String, parentId: String = FIRST_LEVEL, id: String = name, createdAt: Long = 0, trashedAt: Long? = null) =
        FolderHead(id, createdAt, parentId, name, trashedAt)

    private fun byName(language: Locale = Locale.UK) = DriveLists(ListOrder.NAME, language)

    private val newestFirst = DriveLists(ListOrder.NEWEST, Locale.UK)

    @Test
    fun numbersInANameCountAsNumbers() {
        val names = listOf("Trip 10", "trip 9", "Trip 100", "apple", "Zebra", "Éclair")
        assertEquals(listOf("apple", "Éclair", "trip 9", "Trip 10", "Trip 100", "Zebra"), byName().files(names.map { file(it) }).map { it.name })
    }

    @Test
    fun theLanguageOfThePhoneOrdersTheNames() {
        val names = listOf("Z", "Ä", "A").map { folder(it) }
        assertEquals(listOf("A", "Ä", "Z"), byName(Locale.GERMAN).places(names).map { it.name })
        assertEquals(listOf("A", "Z", "Ä"), byName(Locale.forLanguageTag("sv")).places(names).map { it.name })
    }

    @Test
    fun whatIsEqualInOneOrderFollowsTheOtherAndThenTheId() {
        val files = listOf(
            file("a", id = "4", createdAt = 1),
            file("a", id = "3", createdAt = 1),
            file("a", id = "5", createdAt = 2),
            file("b", id = "1", createdAt = 2),
            file("c", id = "0", createdAt = 1),
        )
        listOf(files, files.reversed()).forEach { all ->
            assertEquals(listOf("5", "3", "4", "1", "0"), byName().files(all).map { it.id })
            assertEquals(listOf("5", "1", "3", "4", "0"), newestFirst.files(all).map { it.id })
        }
        val folders = files.map { FolderInside(folder(it.name, id = it.id, createdAt = it.createdAt), items = 0) }
        assertEquals(listOf("5", "1", "3", "4", "0"), newestFirst.folders(folders).map { it.folder.id })
    }

    @Test
    fun theTrashShowsTheLatestFirst() {
        fun item(id: String, trashedAt: Long) = TrashedItem(id, "any", trashedAt, mimeType = null, FileTotals())
        assertEquals(listOf("c", "a", "b"), DriveLists.trash(listOf(item("b", 1), item("a", 1), item("c", 2))).map { it.id })
    }

    @Test
    fun aSearchIgnoresCapitalsAndNothingElse() {
        val search = Search("  TICK\n")
        assertEquals("TICK", search.words)
        assertTrue(search.isIn("My ticket.pdf"))
        assertFalse(search.isIn("My tícket.pdf"))
        assertFalse(search.isEmpty)
        assertTrue(Search(" \n").isEmpty)
        assertEquals(Search("a"), Search(" a "))
        assertFalse(Search("a") == Search("A"))
    }

    @Test
    fun theMatchIsFoundInTheName() {
        assertEquals(listOf(3..8), Search("ticket").matchesIn("My Ticket.pdf"))
        assertEquals(listOf(0..1, 2..3), Search("AA").matchesIn("aaaab"))
        assertEquals(emptyList<IntRange>(), Search("a").matchesIn("b"))
        assertEquals("Nothing is searched", emptyList<IntRange>(), Search(" ").matchesIn("a b"))
        // In lower case "İ" is two characters, so no place after it would be right.
        assertEquals(emptyList<IntRange>(), Search("a").matchesIn("İa"))
    }

    private val all = EveryItem(
        Folders(
            listOf(
                folder("Trips", id = "trips"),
                folder("2026", parentId = "trips", id = "2026"),
                folder("Old tickets", trashedAt = 1, id = "old"),
                folder("Tickets", parentId = "2026", id = "tickets"),
            ),
        ),
        listOf(
            file("ticket 10.pdf", "2026", size = 10),
            file("Ticket 9.pdf", "gone", size = 20),
            file("ticket of old.pdf", "old", size = 40),
            file("ticket in the trash.pdf", "2026", trashedAt = 1, size = 80),
            file("train.pdf", "tickets", size = 160),
        ),
    )

    @Test
    fun aSearchFindsWhatShowsInEveryFolderAndSaysWhere() {
        val found = byName().found(all, Search("ticket"))
        assertEquals(listOf("Ticket 9.pdf" to emptyList(), "ticket 10.pdf" to listOf("Trips", "2026")), found.files.map { it.file.name to it.place })
        assertEquals(listOf("Tickets" to listOf("Trips", "2026")), found.folders.map { it.folder.name to it.place })
        assertEquals(1, found.folders.single().items)
        assertFalse(found.isEmpty)
        assertTrue(byName().found(all, Search("plane")).isEmpty)
    }

    @Test
    fun theDetailsOfAFolderCountWhatShowsInItOnEveryLevel() {
        assertEquals(FileTotals(2, 170), all.shownIn("trips"))
        assertEquals(FileTotals(1, 160), all.shownIn("tickets"))
    }
}
