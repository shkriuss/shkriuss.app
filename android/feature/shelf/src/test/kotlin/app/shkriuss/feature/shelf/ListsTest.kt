package app.shkriuss.feature.shelf

import app.shkriuss.feature.shelf.data.ItemHead
import app.shkriuss.feature.shelf.data.PhotoHead
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the lists and the search show (docs/apps/shelf/spec.md, "Items", "Search", "Places" and "A place"). */
class ListsTest {
    private val room = Place("room", createdAt = 1, name = "Storage room")
    private val garage = Place("garage", createdAt = 2, name = "Garage")
    private val chair = head("chair", "Folding chair", "room", spot = "Box 3, top shelf", pieces = 3)
    private val drill = head("drill", "Drill", "garage")
    private val lamp = head("lamp", "Lamp", NO_PLACE, spot = "Window")
    private val rope = head("rope", "Rope", "gone")
    private val shelf = Shelf(listOf(room, garage), listOf(rope, lamp, drill, chair), mapOf("chair" to Photo("p", 5)))

    private fun head(id: String, name: String, placeId: String, spot: String = "", pieces: Int = 1, createdAt: Long = 0) =
        ItemHead(id, createdAt, name, placeId, spot, pieces)

    private fun Shelf.found(typed: String, inNote: Set<String> = emptySet()): List<ItemRow> =
        ItemRows.of(copy(foundInNote = inNote), Search(typed), Locale.UK)

    private fun List<ItemRow>.ids() = map { it.id }

    @Test
    fun anItemSaysWhatAndWhereItIs() {
        assertEquals(
            listOf(
                ItemRow("drill", "Drill", "Garage", "", 1, photo = null),
                ItemRow("chair", "Folding chair", "Storage room", "Box 3, top shelf", 3, Photo("p", 5)),
                ItemRow("lamp", "Lamp", place = null, "Window", 1, photo = null),
                // Its place is deleted, or not on this phone.
                ItemRow("rope", "Rope", place = null, "", 1, photo = null),
            ),
            shelf.found(""),
        )
    }

    @Test
    fun aSearchLooksInTheNameTheSpotTheNoteAndTheNameOfThePlace() {
        assertEquals(listOf("chair"), shelf.found("folding").ids())
        assertEquals(listOf("chair"), shelf.found("TOP SHELF").ids())
        assertEquals(listOf("drill"), shelf.found("arag").ids())
        assertEquals(listOf("chair"), shelf.found("room").ids())
        assertEquals("“No place” is no name", emptyList<String>(), shelf.found("no place").ids())
        assertEquals(emptyList<String>(), shelf.found("hammer").ids())
    }

    @Test
    fun photosComeByTheirTimeThenTheirPositionThenTheirId() {
        fun photo(id: String, createdAt: Long, position: Int) = PhotoHead(id, "chair", position, size = 5, createdAt)
        val inOrder = listOf(photo("d", 1, 3), photo("c", 2, 0), photo("a", 2, 1), photo("b", 2, 1))
        assertEquals(inOrder, inOrder.reversed().sortedWith(Photo.ORDER))
        assertEquals(inOrder, inOrder.sortedBy { it.id }.sortedWith(Photo.ORDER))
    }

    @Test
    fun aRowThatOnlyItsNoteBringsSaysSo() {
        val rows = shelf.found("lamp", inNote = setOf("lamp", "drill"))
        assertEquals(listOf("drill" to true, "lamp" to false), rows.map { it.id to it.isFoundInNote })
        assertEquals("Garage", rows.first().place)
    }

    @Test
    fun aSearchFoldsTheCaseAndNothingElse() {
        assertTrue(Search("ÉCLAIR").isIn("Un éclair"))
        assertFalse(Search("eclair").isIn("Un éclair"))
        assertTrue(Search("იარაღი").isIn("ᲘᲐᲠᲐᲦᲘ"))
        // The search doesn't follow the phone's language: in Turkish, the small letter of "I" is another one.
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"))
            assertTrue(Search("IRON").isIn("iron"))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun spacesAtBothEndsOfASearchDoNotCount() {
        assertEquals("folding chair", Search("  folding chair ").words)
        assertTrue(Search(" \n ").isEmpty)
        assertEquals("A pasted line break is a space", "top shelf", Search("top\r\nshelf").words)
        assertEquals(Search("a"), Search(" a"))
    }

    @Test
    fun namesFollowTheOrderOfTheLanguage() {
        val names = listOf("zebra", "Äpfel", "apfel", "Zange", "Öl")
        val rows = { locale: Locale -> Shelf(emptyList(), names.map { head(it, it, NO_PLACE) }, emptyMap()).let { ItemRows.of(it, Search(""), locale) }.ids() }
        assertEquals(listOf("apfel", "Äpfel", "Öl", "Zange", "zebra"), rows(Locale.GERMAN))
        assertEquals("Swedish has Ä and Ö after Z", listOf("apfel", "Zange", "zebra", "Äpfel", "Öl"), rows(Locale.forLanguageTag("sv")))
    }

    @Test
    fun ofTwoWithOneNameTheOlderComesFirstThenTheSmallerId() {
        val same = listOf(head("c", "Box", NO_PLACE, createdAt = 2), head("b", "Box", NO_PLACE, createdAt = 1), head("a", "Box", NO_PLACE, createdAt = 2))
        assertEquals(listOf("b", "a", "c"), Shelf(emptyList(), same, emptyMap()).found("").ids())
        val places = listOf(Place("c", 2, "Attic"), Place("b", 1, "Attic"), Place("a", 2, "Attic"))
        assertEquals(listOf("b", "a", "c"), places.inOrder(Locale.UK).map { it.id })
    }

    @Test
    fun aPlaceHasItsOwnItemsAndNoPlaceAllTheOthers() {
        assertEquals(listOf("chair"), ItemRows.inPlace(shelf, "room", Locale.UK).ids())
        assertEquals(listOf("lamp", "rope"), ItemRows.inPlace(shelf, NO_PLACE, Locale.UK).ids())
        assertEquals("A place that is not here has none", emptyList<String>(), ItemRows.inPlace(shelf, "gone", Locale.UK).ids())
    }

    @Test
    fun thePlacesSayHowManyItemsTheyHave() {
        val counts = mapOf("room" to 12, NO_PLACE to 1, "gone" to 2, "away" to 3)
        val rows = PlacesRows.of(PlacesAndCounts(listOf(room, garage), counts), Locale.UK)
        assertEquals(PlacesRows(listOf(PlaceRow("garage", "Garage", 0), PlaceRow("room", "Storage room", 12)), inNoPlace = 6), rows)
        assertFalse(rows.isEmpty)
        assertFalse(PlacesRows.of(PlacesAndCounts(emptyList(), mapOf(NO_PLACE to 1)), Locale.UK).isEmpty)
        assertTrue(PlacesRows.of(PlacesAndCounts(emptyList(), emptyMap()), Locale.UK).isEmpty)
    }

    @Test
    fun aCopyIsNamedAfterItsItem() {
        assertEquals("shelf-Folding chair-2.jpg", CopyName.of("Folding chair", 2))
        assertEquals("shelf-2.jpg", CopyName.of("", 2))
        assertEquals("shelf-2.jpg", CopyName.of("  ", 2))
        assertEquals("shelf-a_b_c_d_e_f_g_h_i_j-1.jpg", CopyName.of("a\"b*c/d:e<f>g?h\\i|j", 1))
        assertEquals("shelf-.._etc-1.jpg", CopyName.of("../etc", 1))
        assertEquals("shelf-" + "\uD83E\uDE91".repeat(40) + "-1.jpg", CopyName.of("\uD83E\uDE91".repeat(41), 1))
    }
}
