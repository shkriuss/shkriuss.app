package app.shkriuss.feature.shelf

import androidx.lifecycle.SavedStateHandle
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.shelf.data.PhotoTotals
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What Items with its search, Places, an open place, the place dialog and Settings show and do (docs/apps/shelf/spec.md, "Screens"). */
@RunWith(RobolectricTestRunner::class)
class ShelfScreensTest {
    private val work = HeldWork()
    private val parts = ShelfParts(work)
    private val shelf = parts.shelf
    private val database = parts.database
    private val repository = parts.repository

    @After
    fun close() = parts.close()

    private fun deletePlace(id: String) = runBlocking { repository.deletePlace(id) }

    // Items and Search

    @Test
    fun itemsShowWhatIsStoredAndFollowIt() {
        val items = parts.items()
        val empty = items.state.await { it.loading == Loading.DONE }
        assertTrue(empty.hasNoItems)
        val room = shelf.addPlace("Storage room")
        val photo = shelf.newPhoto()
        val id = shelf.add(content(placeId = room, spot = "Box 3", pieces = 3), listOf(photo))
        val shown = items.state.await { it.rows.singleOrNull()?.photo != null && it.rows.single().place != null }
        assertEquals(listOf(ItemRow(id, "Folding chair", "Storage room", "Box 3", 3, Photo(photo.id, photo.size))), shown.rows)
        assertFalse(shown.hasNoItems)
        deletePlace(room)
        assertNull(items.state.await { it.rows.single().place == null }.rows.single().place)
    }

    @Test
    fun aSearchFollowsOnceTheTypingStops() {
        shelf.add(content("Drill"))
        shelf.add(content("Lamp", note = "Next to the drill"))
        val pauses = CopyOnWriteArrayList<Pair<Long, CompletableDeferred<Unit>>>()
        val items = parts.items { millis -> CompletableDeferred<Unit>().also { pauses += millis to it }.await() }
        items.state.await { it.rows.size == 2 }

        // One key after the other: of keys that come while a thread is busy, it sees only the last.
        items.search("dri")
        eventually { pauses.size == 1 }
        items.search("dril\nl")
        assertEquals("The field shows it at once", "dril l", items.state.value.typed)
        eventually { pauses.size == 2 }
        items.search("drill")
        eventually { pauses.size == 3 }
        assertEquals(setOf(300L), pauses.map { it.first }.toSet())
        assertEquals("The list waits", "", items.state.value.search)
        pauses[0].second.complete(Unit)
        pauses[1].second.complete(Unit)
        stays { items.state.value.search == "" }
        pauses[2].second.complete(Unit)

        val found = items.state.await { it.search == "drill" }
        assertEquals(listOf("Drill" to false, "Lamp" to true), found.rows.map { it.name to it.isFoundInNote })
    }

    @Test
    fun backClearsTheSearchAtOnce() {
        shelf.add(content("Drill"))
        val items = parts.items()
        items.search("lamp")
        val none = items.state.await { it.search == "lamp" }
        assertTrue(none.hasNoMatch)
        assertFalse("“No items yet” is for an empty shelf", none.hasNoItems)
        assertTrue(items.clearSearch())
        assertEquals("", items.state.value.typed)
        assertEquals(1, items.state.await { it.search == "" }.rows.size)
        assertFalse("Back does something else now", items.clearSearch())
        items.search("   ")
        stays { items.state.value.rows.size == 1 }
    }

    @Test
    fun aSearchFollowsEachWrite() {
        val items = parts.items()
        items.search("drill")
        items.state.await { it.hasNoMatch }
        shelf.add(content("Drill"))
        assertEquals(listOf("Drill"), items.state.await { it.rows.isNotEmpty() }.rows.map { it.name })
    }

    @Test
    fun itemsSayThatTheyCannotBeRead() {
        shelf.add(content("Drill"))
        val items = parts.items()
        items.state.await { it.rows.size == 1 }
        database.refuseReadsOfShown("item")
        database.writeTo("item")
        val failed = items.state.await { it.loading == Loading.FAILED }
        assertFalse(failed.hasNoItems || failed.hasNoMatch)
        database.acceptReadsOfShown("item")
        assertEquals(1, items.state.await { it.loading == Loading.DONE }.rows.size)
    }

    @Test
    fun anotherLanguageSortsTheListsAgain() {
        listOf("Zange", "Äpfel").forEach { shelf.add(content(it)) }
        listOf("Zelt", "Ärmel").forEach { shelf.addPlace(it) }
        val items = parts.items()
        val places = parts.places()
        assertEquals(listOf("Äpfel", "Zange"), items.state.await { it.rows.size == 2 }.rows.map { it.name })
        assertEquals(listOf("Ärmel", "Zelt"), places.state.await { it.rows.places.size == 2 }.rows.places.map { it.name })
        parts.locale = Locale.forLanguageTag("sv")
        parts.language.check()
        items.state.await { shown -> shown.rows.map { it.name } == listOf("Zange", "Äpfel") }
        places.state.await { shown -> shown.rows.places.map { it.name } == listOf("Zelt", "Ärmel") }
    }

    // Places

    @Test
    fun placesShowHowManyItemsTheyHave() {
        val places = parts.places()
        assertTrue(places.state.await { it.loading == Loading.DONE }.rows.isEmpty)
        val room = shelf.addPlace("Storage room")
        val attic = shelf.addPlace("Attic")
        shelf.add(content(placeId = room))
        shelf.add(content(placeId = attic))
        shelf.add()
        val shown = places.state.await { it.rows.inNoPlace == 1 }.rows
        assertEquals(listOf(PlaceRow(attic, "Attic", 1), PlaceRow(room, "Storage room", 1)), shown.places)
        deletePlace(attic)
        assertEquals(2, places.state.await { it.rows.places.size == 1 }.rows.inNoPlace)
        database.refuseReadsOfShown("place")
        database.writeTo("place")
        places.state.await { it.loading == Loading.FAILED }
    }

    // The place dialog

    @Test
    fun aNewPlaceIsStoredWithoutTheSpacesAtItsEnds() {
        val dialog = parts.places().dialog
        var added: String? = null
        dialog.openNew { added = it }
        assertEquals(PlaceDialogScreen(place = null, name = ""), dialog.state.value)
        dialog.onNameChange(" Storage\nroom ")
        dialog.save()
        eventually { added != null && dialog.state.value == null }
        assertEquals("Storage room", database.place(checkNotNull(added)).name)
    }

    @Test
    fun aWrongNameShowsItsWordsWhichFollowWhatIsTyped() {
        val dialog = parts.places().dialog
        dialog.openNew()
        dialog.save()
        assertEquals(PlaceProblem.EMPTY, dialog.state.value?.problem)
        dialog.onNameChange("a".repeat(61))
        assertEquals(PlaceProblem.TOO_LONG, dialog.state.value?.problem)
        dialog.onNameChange("a".repeat(60))
        assertNull(dialog.state.value?.problem)
        dialog.onNameChange("")
        assertNull("New words wait for the next Save", dialog.state.value?.problem)
        dialog.cancel()
        assertNull(dialog.state.value)
        assertTrue(database.places().all().isEmpty())
    }

    @Test
    fun aRefusedSaveKeepsTheDialogWithItsWords() {
        val dialog = parts.places().dialog
        database.refuseWrites("place")
        dialog.openNew()
        dialog.onNameChange("Attic")
        dialog.save()
        val refused = dialog.state.await { it?.problem != null }
        assertEquals(PlaceDialogScreen(null, "Attic", PlaceProblem.NOT_SAVED), refused)
        dialog.onNameChange("Atti")
        assertEquals("These words stay until the next Save", PlaceProblem.NOT_SAVED, dialog.state.value?.problem)
        database.acceptWrites("place")
        dialog.save()
        dialog.state.await { it == null }
        assertEquals(listOf("Atti"), database.places().all().map { it.name })
    }

    @Test
    fun atFiveHundredPlacesTheDialogSaysSo() {
        repeat(ShelfLimits.MOST_PLACES) { shelf.addPlace("Place $it") }
        val dialog = parts.places().dialog
        var added = 0
        dialog.openNew { added++ }
        dialog.onNameChange("One too many")
        dialog.save()
        assertEquals(PlaceProblem.TOO_MANY, dialog.state.await { it?.problem != null }?.problem)
        assertEquals(0, added)
        assertEquals(ShelfLimits.MOST_PLACES, database.places().all().size)
    }

    @Test
    fun aPlaceIsRenamedAndTheSameNameWritesNothing() {
        val id = shelf.addPlace("Attic")
        val place = Place(id, database.place(id).record.createdAt, "Attic")
        val dialog = parts.places().dialog
        dialog.openRename(place)
        val before = database.place(id)
        dialog.onNameChange("Attic ")
        dialog.save()
        assertNull(dialog.state.value)
        assertEquals(before, database.place(id))
        dialog.openRename(place)
        dialog.onNameChange("Storage room")
        dialog.save()
        dialog.state.await { it == null }
        assertEquals("Storage room", database.place(id).name)
    }

    @Test
    fun aDialogClosesOnceItsPlaceIsDeletedElsewhere() {
        val id = shelf.addPlace("Attic")
        val dialog = parts.places().dialog
        dialog.openRename(Place(id, 0, "Attic"))
        dialog.onNameChange("Storage room")
        stays { dialog.state.value != null }
        deletePlace(id)
        dialog.state.await { it == null }
        dialog.openNew()
        stays { dialog.state.value != null }
    }

    @Test
    fun whileADialogSavesNoOtherPressCounts() {
        val dialog = parts.places().dialog
        var added = 0
        dialog.openNew { added++ }
        dialog.openNew { added += 100 }
        dialog.onNameChange("Attic")
        work.hold()
        dialog.save()
        assertEquals(true, dialog.state.value?.isSaving)
        dialog.save()
        dialog.onNameChange("Other")
        dialog.cancel()
        assertEquals("Attic", dialog.state.value?.name)
        work.release()
        dialog.state.await { it == null }
        eventually { added == 1 }
        assertEquals(listOf("Attic"), database.places().all().map { it.name })
    }

    // A place

    @Test
    fun anOpenPlaceShowsItsItems() {
        val room = shelf.addPlace("Storage room")
        val chair = shelf.add(content(placeId = room, spot = "Box 3"))
        shelf.add(content("Lamp"))
        val place = parts.place()
        assertNull(place.state.value)
        place.open(room)
        val shown = checkNotNull(place.state.await { it?.loading == Loading.DONE })
        assertEquals("Storage room", shown.place?.name)
        assertEquals(listOf(chair), shown.rows.map { it.id })
        shelf.add(content("Stool", placeId = room))
        place.state.await { it?.rows?.size == 2 }
        place.close()
        place.state.await { it == null }
    }

    @Test
    fun noPlaceStaysOpenAlsoWhenItIsEmpty() {
        val id = shelf.add(content("Lamp"))
        val place = parts.place()
        place.open(NO_PLACE)
        val shown = checkNotNull(place.state.await { it?.rows?.size == 1 })
        assertNull(shown.place)
        place.delete()
        assertFalse("It has no menu", checkNotNull(place.state.value).asksDelete)
        runBlocking { repository.deleteItem(id) }
        place.state.await { it?.rows?.isEmpty() == true }
        stays { place.state.value?.id == NO_PLACE }
    }

    @Test
    fun aPlaceClosesOnceItIsDeletedElsewhereAndStaysClosed() {
        val room = shelf.addPlace("Storage room")
        val place = parts.place()
        place.open(room)
        place.state.await { it?.loading == Loading.DONE }
        val undo = checkNotNull(deletePlace(room))
        place.state.await { it == null }
        runBlocking { repository.undo(undo) }
        stays { place.state.value == null }
    }

    @Test
    fun aTapOnADeletedPlaceOpensNothing() {
        val room = shelf.addPlace("Storage room")
        deletePlace(room)
        val place = parts.place()
        place.open(room)
        stays { place.state.value == null }
    }

    @Test
    fun aPlaceThatCannotBeReadOpensAndSaysSo() {
        val room = shelf.addPlace("Storage room")
        val place = parts.place()
        place.open(room)
        place.state.await { it?.loading == Loading.DONE }
        database.refuseReadsOfShown("item")
        database.writeTo("place")
        assertEquals(room, place.state.await { it?.loading == Loading.FAILED }?.id)
    }

    @Test
    fun deletingAPlaceAsksFirstAndOffersUndo() {
        val room = shelf.addPlace("Storage room")
        val chair = shelf.add(content(placeId = room))
        val place = parts.place()
        place.open(room)
        place.state.await { it?.rows?.size == 1 }
        place.delete()
        assertTrue(checkNotNull(place.state.await { it?.asksDelete == true }).asksDelete)
        place.keep()
        place.state.await { it?.asksDelete == false }
        place.confirmDelete()
        stays { place.state.value != null }
        place.delete()
        place.state.await { it?.asksDelete == true }
        place.confirmDelete()
        place.confirmDelete()
        place.state.await { it == null }
        val message = parts.snackbars.current.await { it != null } as ShelfMessage.Deleted
        assertEquals(Undo.Deleted.PLACE, message.undo.deleted)
        assertEquals("Its items are as they were", room, shelf.find(chair)?.content?.placeId)
        parts.snackbars.undo()
        eventually { runBlocking { repository.findPlace(room) } != null }
        parts.snackbars.current.await { it == null }
        assertEquals("Storage room", database.place(room).name)
    }

    /** A delete that waits for its turn must not be lost when the screen goes. */
    @Test
    fun aDeleteCountsAlsoWhenItsScreenGoesAtOnce() {
        val room = shelf.addPlace("Storage room")
        val place = parts.place()
        place.open(room)
        place.state.await { it?.loading == Loading.DONE }
        place.delete()
        place.state.await { it?.asksDelete == true }
        work.hold()
        place.confirmDelete()
        parts.endModels()
        work.release()
        eventually { runBlocking { repository.findPlace(room) } == null }
    }

    @Test
    fun aRefusedDeleteSaysThatNothingChanged() {
        val room = shelf.addPlace("Storage room")
        val place = parts.place()
        place.open(room)
        place.state.await { it?.loading == Loading.DONE }
        database.refuseWrites("place")
        place.delete()
        place.state.await { it?.asksDelete == true }
        place.confirmDelete()
        assertEquals(ShelfMessage.NotChanged, parts.snackbars.current.await { it != null })
        assertNotNull(place.state.value)
    }

    @Test
    fun androidKeepsWhichPlaceIsOpen() {
        val room = shelf.addPlace("Storage room")
        val saved = SavedStateHandle()
        val place = parts.place(saved)
        place.open(room)
        place.state.await { it?.loading == Loading.DONE }
        val back = parts.place(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        assertEquals("Storage room", back.state.await { it?.loading == Loading.DONE }?.place?.name)
        deletePlace(room)
        back.state.await { it == null }
        assertNull(parts.place(SavedStateHandle(mapOf("openPlace" to room))).state.await { it == null })
    }

    // Settings

    @Test
    fun settingsCountTheShownPhotos() {
        val settings = parts.settings()
        assertEquals(PhotosSetting(Loading.DONE, PhotoTotals(0, 0)), settings.photos.await { it.loading == Loading.DONE })
        shelf.add(photos = listOf(shelf.newPhoto(2_000), shelf.newPhoto(3_000)))
        assertEquals(PhotoTotals(2, 5_000), settings.photos.await { it.totals.count == 2 }.totals)
        // A photo that sync brought before its item shows nowhere.
        val photo = database.photos().all().first()
        database.take(photo.copy(record = photo.record.copy(id = idNumber(99)), itemId = idNumber(98)))
        stays { settings.photos.value.totals.count == 2 }
        database.refuseReadsOfShown("photo")
        database.writeTo("photo")
        settings.photos.await { it.loading == Loading.FAILED }
    }
}
