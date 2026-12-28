package app.shkriuss.feature.shelf

import android.database.SQLException
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.startedAgain
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PhotoTotals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the repository writes and reads (docs/apps/shelf/spec.md, "Data",
 * "The item form", rules 3 to 6, "Deleting and the wipe", "A press twice or
 * late" and "The clock or the time zone changes").
 */
@RunWith(RobolectricTestRunner::class)
class ShelfRepositoryTest {
    private val shelf = TestShelf()
    private val database = shelf.database
    private val repository = shelf.repository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun close() {
        scope.end()
        shelf.close()
    }

    /** What [reads] gives now and after each write. */
    private fun <T> following(reads: Flow<Result<T>>): StateFlow<Result<T>?> = reads.stateIn(scope, SharingStarted.Eagerly, null)

    private fun <T> StateFlow<Result<T>?>.awaitValue(isRight: (T) -> Boolean): T = checkNotNull(await { read -> read != null && read.isSuccess && isRight(read.getOrThrow()) }).getOrThrow()

    private fun change(id: String, edit: ItemEdit): Written = runBlocking { repository.changeItem(id, edit, NoUndo) }

    private fun deleteItem(id: String): Undo = runBlocking { checkNotNull(repository.deleteItem(id)) }

    private fun deletePlace(id: String): Undo = runBlocking { checkNotNull(repository.deletePlace(id)) }

    private fun undo(undo: Undo) = runBlocking { repository.undo(undo) }

    private fun wipe(undo: Undo) = runBlocking { repository.wipe(undo) }

    private fun isWiped(id: String): Boolean = database.photo(id).let { it.record.isDeleted && it == ShelfRules.wiped(it) }

    // Adding

    @Test
    fun aNewItemIsStoredWithItsPhotosInOneTime() {
        val photos = listOf(shelf.newPhoto(), shelf.newPhoto(3_000))
        val id = shelf.add(content("Folding chair", idNumber(9), "Box 3", 3, "One leg is loose"), photos)

        val item = database.item(id)
        assertEquals(content("Folding chair", idNumber(9), "Box 3", 3, "One leg is loose"), shelf.find(id)?.content)
        assertEquals(1, item.photoChanges)
        photos.forEachIndexed { position, photo ->
            val row = database.photo(photo.id)
            assertEquals(id, row.itemId)
            assertEquals(position, row.position)
            assertEquals(photo.size, row.size)
            assertTrue(photo.wrappedKey.contentEquals(row.wrappedKey))
            assertEquals("The very time of the item", item.record.updatedAt, row.record.updatedAt)
            assertEquals(item.record.updatedAt, row.record.createdAt)
        }
        assertEquals(photos.map { Photo(it.id, it.size) }, shelf.find(id)?.photos)
        assertFalse("They are new photos no more", repository.files.hasNewFiles())
        assertEquals(1, shelf.changes)
    }

    @Test
    fun anItemWithoutPhotosHasNoPhotoChange() = assertEquals(0, database.item(shelf.add()).photoChanges)

    @Test
    fun anItemPastTheMostIsNotAdded() {
        val stored = shelf.add()
        shelf.fillItems(ShelfLimits.MOST_ITEMS - 2)
        shelf.add(content("The last one"))
        val photo = shelf.newPhoto()
        val before = shelf.changes

        val refused = repository.newItemId()
        assertFalse(runBlocking { repository.addItem(refused, content("One too many"), listOf(photo)) })

        assertEquals(ShelfLimits.MOST_ITEMS, runBlocking { repository.itemCount() })
        assertNull(shelf.find(refused))
        assertEquals("Nothing was written", before, shelf.changes)
        assertTrue("The form keeps the photo", repository.files.hasNewFiles())
        // A deleted item makes room.
        deleteItem(stored)
        assertTrue(runBlocking { repository.addItem(repository.newItemId(), content("Now it fits"), listOf(photo)) })
    }

    /** Puts [count] items beside the others, faster than one Save for each. */
    private fun TestShelf.fillItems(count: Int) = database.sql(
        "WITH RECURSIVE number(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM number WHERE n < $count) " +
            "INSERT INTO item (id, createdAt, updatedAt, deletedAt, changeNumber, name, placeId, spot, pieces, note, photoChanges) " +
            "SELECT printf('10000000-0000-4000-8000-%012x', n), 1, 1, NULL, 1000000 + n, 'Item ' || n, '', '', 1, '', 0 FROM number",
    )

    @Test
    fun aPlacePastTheMostIsNotAdded() = runBlocking {
        val first = shelf.addPlace("Place")
        repeat(ShelfLimits.MOST_PLACES - 1) { shelf.addPlace("Place $it") }
        assertNull(repository.addPlace("One too many"))
        deletePlace(first)
        assertNotNull("Two places may have one name", repository.addPlace("Place 1"))
    }

    @Test
    fun nothingOutsideTheLimitsIsEverWritten() {
        assertThrows(IllegalArgumentException::class.java) { shelf.add(content(name = "")) }
        assertThrows(IllegalArgumentException::class.java) { shelf.add(content(pieces = 0)) }
        assertThrows(IllegalArgumentException::class.java) { shelf.addPlace(" ") }
        assertTrue(database.items().all().isEmpty() && database.places().all().isEmpty())
        val id = shelf.add()
        assertThrows(IllegalArgumentException::class.java) { change(id, ItemEdit(note = "a".repeat(1_001))) }
        assertEquals("", shelf.find(id)?.content?.note)
    }

    /** A write alone can still be lost with the power, and then the next start would remove the streams. */
    @Test
    fun newPhotosAreFlushedToStorageBeforeTheirSaveEnds() {
        val whenFlushed = mutableListOf<Int>()
        shelf.beforeCut = { whenFlushed += database.photos().all().count { !it.record.isDeleted } }
        val id = shelf.add(photos = listOf(shelf.newPhoto(), shelf.newPhoto()))
        assertEquals("A new item", listOf(2), whenFlushed)
        val edit = ItemEdit(photos = PhotoEdit(new = listOf(shelf.newPhoto()), removed = emptySet()))
        assertEquals(Written.WRITTEN, change(id, edit))
        assertEquals("An edited item", listOf(2, 3), whenFlushed)

        shelf.add()
        change(id, ItemEdit(pieces = 4))
        assertEquals("Without a new photo, nothing waits for storage", listOf(2, 3), whenFlushed)
    }

    @Test
    fun aSaveIsWrittenAlsoWhenItCannotBeFlushedNow() {
        shelf.beforeCut = { throw SQLException("full") }
        val id = shelf.add(photos = listOf(shelf.newPhoto()))
        assertEquals(Written.WRITTEN, change(id, ItemEdit(photos = PhotoEdit(new = listOf(shelf.newPhoto()), removed = emptySet()))))
        assertEquals(2, shelf.find(id)?.photos?.size)
        assertFalse(repository.files.hasNewFiles())
    }

    // Changing

    @Test
    fun aSaveWritesOnlyWhatItSays() {
        val id = shelf.add(content("Drill", spot = "Box 1", pieces = 1, note = "Old"))
        // Sync changed two values while the form was open.
        val row = database.item(id)
        database.take(row.copy(record = row.record.changed(), pieces = 7, note = "From another phone"))

        assertEquals(Written.WRITTEN, change(id, ItemEdit(name = "Big drill", whereabouts = Whereabouts(idNumber(9), "Box 2"))))

        assertEquals(content("Big drill", idNumber(9), "Box 2", 7, "From another phone"), shelf.find(id)?.content)
        assertEquals("No photo changed", 0, database.item(id).photoChanges)
    }

    @Test
    fun aSaveOfWhatIsStoredWritesNothing() {
        val id = shelf.add(content("Drill"))
        val before = database.item(id)
        assertEquals(Written.NO_CHANGE, change(id, ItemEdit(name = "Drill", pieces = 1, photos = PhotoEdit(removed = setOf(idNumber(99))))))
        assertEquals(before, database.item(id))
        assertEquals(1, shelf.changes)
    }

    @Test
    fun aSaveOfADeletedItemWritesNothing() {
        val photo = shelf.newPhoto()
        val id = shelf.add()
        deleteItem(id)
        assertEquals(Written.IS_GONE, change(id, ItemEdit(name = "Drill", photos = PhotoEdit(new = listOf(photo)))))
        assertEquals(Written.IS_GONE, change(idNumber(99), ItemEdit(name = "Drill")))
        assertTrue(database.photos().all().isEmpty())
        assertTrue("The form has to drop it", repository.files.hasNewFiles())
    }

    @Test
    fun aRemovedPhotoIsWipedAndItsStreamGoes() {
        val (kept, removed) = listOf(shelf.newPhoto(), shelf.newPhoto())
        val id = shelf.add(photos = listOf(kept, removed))
        // The item gets ahead of its photos, with a clock that cannot tell the two apart from now.
        shelf.clock.advanceBy(-1_000_000)
        change(id, ItemEdit(name = "Garden chair"))
        val added = shelf.newPhoto()
        shelf.changes = 0

        assertEquals(Written.WRITTEN, change(id, ItemEdit(photos = PhotoEdit(listOf(added), setOf(removed.id)))))

        assertFalse("It is stored, so it is no new photo", repository.files.hasNewFiles())
        assertEquals("Sync may send the item and then the wiped photo", 2, shelf.changes)
        val item = database.item(id)
        assertEquals("One more change of the photos", 2, item.photoChanges)
        assertEquals(listOf(kept.id, added.id), shelf.find(id)?.photos?.map { it.id })
        assertTrue(isWiped(removed.id))
        assertEquals("Removed with the item's time", item.record.updatedAt, database.photo(removed.id).record.deletedAt)
        assertEquals(item.record.updatedAt, database.photo(added.id).record.updatedAt)
        assertEquals(setOf(kept.id, added.id), shelf.streams())
    }

    @Test
    fun theCountOfThePhotoChangesStartsAgainAfterItsLastNumber() {
        val id = shelf.add()
        val row = database.item(id)
        database.take(row.copy(record = row.record.changed(), photoChanges = Int.MAX_VALUE))
        change(id, ItemEdit(photos = PhotoEdit(new = listOf(shelf.newPhoto()))))
        assertEquals(0, database.item(id).photoChanges)
    }

    @Test
    fun aPhotoOfAnotherItemIsNotRemoved() {
        val photo = shelf.newPhoto()
        shelf.add(photos = listOf(photo))
        val other = shelf.add()
        assertEquals(Written.NO_CHANGE, change(other, ItemEdit(photos = PhotoEdit(removed = setOf(photo.id)))))
        assertFalse(database.photo(photo.id).record.isDeleted)
        assertEquals(setOf(photo.id), shelf.streams())
    }

    @Test
    fun thePhotosOfALaterSaveComeAfterTheOthersAlsoWithTheClockSetBack() {
        val first = listOf(shelf.newPhoto(), shelf.newPhoto())
        val id = shelf.add(photos = first)
        shelf.clock.advanceBy(-1_000_000)
        val later = shelf.newPhoto()
        change(id, ItemEdit(photos = PhotoEdit(new = listOf(later))))
        assertEquals((first + later).map { it.id }, shelf.find(id)?.photos?.map { it.id })
    }

    @Test
    fun anItemIsNeverOlderThanAPhotoThatItsSaveRemoves() {
        val photo = shelf.newPhoto()
        val id = shelf.add(photos = listOf(photo))
        // The photo has a much later time than the item, as sync can bring it.
        val row = database.photo(photo.id)
        database.take(row.copy(record = row.record.changed(later = 5_000)))
        change(id, ItemEdit(photos = PhotoEdit(removed = setOf(photo.id))))
        assertEquals(row.record.updatedAt + 5_001, database.item(id).record.updatedAt)
        assertEquals(database.item(id).record.updatedAt, database.photo(photo.id).record.deletedAt)
    }

    @Test
    fun anItemIsNeverOlderThanAPhotoThatItsDeleteTakesAlong() {
        val photo = shelf.newPhoto()
        val id = shelf.add(photos = listOf(photo))
        val row = database.photo(photo.id)
        database.take(row.copy(record = row.record.changed(later = 5_000)))
        val undo = deleteItem(id)
        assertEquals(row.record.updatedAt + 5_001, database.item(id).record.updatedAt)
        assertEquals(database.item(id).record.updatedAt, database.photo(photo.id).record.deletedAt)
        undo(undo)
        assertEquals(database.item(id).record.updatedAt, database.photo(photo.id).record.updatedAt)
    }

    @Test
    fun aRefusedSaveWritesNothingAndKeepsTheNewPhoto() {
        val stored = shelf.newPhoto()
        val id = shelf.add(content("Drill"), listOf(stored))
        val added = shelf.newPhoto()
        database.refuseWrites("photo")
        assertThrows(SQLException::class.java) { change(id, ItemEdit(name = "Big drill", photos = PhotoEdit(listOf(added), setOf(stored.id)))) }
        assertThrows(SQLException::class.java) { runBlocking { repository.addItem(repository.newItemId(), content("Lamp"), listOf(added)) } }
        assertEquals("Drill", shelf.find(id)?.content?.name)
        assertEquals(1, database.items().all().size)
        assertEquals(setOf(stored.id, added.id), shelf.streams())
        database.acceptWrites("photo")
        assertEquals(Written.WRITTEN, change(id, ItemEdit(name = "Big drill", photos = PhotoEdit(listOf(added), setOf(stored.id)))))
        assertEquals(listOf(added.id), shelf.find(id)?.photos?.map { it.id })
    }

    @Test
    fun aRemovedPhotoWhoseWipeIsRefusedGoesAtTheNextStart() {
        val photo = shelf.newPhoto()
        val id = shelf.add(photos = listOf(photo))
        // Only the wipe clears the key.
        database.sql("CREATE TRIGGER no_wipe BEFORE UPDATE ON photo WHEN length(NEW.wrappedKey) = 0 BEGIN SELECT RAISE(ABORT, 'full'); END")
        assertEquals("The Save counts", Written.WRITTEN, change(id, ItemEdit(photos = PhotoEdit(removed = setOf(photo.id)))))
        assertTrue(database.photo(photo.id).record.isDeleted)
        assertEquals(setOf(photo.id), shelf.streams())
        database.sql("DROP TRIGGER no_wipe")
        assertTrue(runBlocking { repository.sweep() })
        assertTrue(isWiped(photo.id))
        assertTrue(shelf.streams().isEmpty())
    }

    @Test
    fun aPlaceIsRenamed() = runBlocking {
        val id = shelf.addPlace("Attic")
        assertEquals(Written.WRITTEN, repository.renamePlace(id, "Storage room"))
        assertEquals("Storage room", repository.findPlace(id)?.name)
        val before = database.place(id)
        assertEquals(Written.NO_CHANGE, repository.renamePlace(id, "Storage room"))
        assertEquals(before, database.place(id))
        deletePlace(id)
        assertEquals(Written.IS_GONE, repository.renamePlace(id, "Attic"))
        assertNull(repository.findPlace(id))
    }

    // Deleting, Undo and the wipe

    @Test
    fun aDeletedItemComesBackWithItsPhotos() {
        val photos = listOf(shelf.newPhoto(), shelf.newPhoto())
        val id = shelf.add(content(note = "One leg is loose"), photos)
        val before = shelf.find(id)

        val undo = deleteItem(id)
        assertNull(shelf.find(id))
        assertTrue(photos.all { database.photo(it.id).record.deletedAt == database.item(id).record.updatedAt })
        assertEquals(setOf(id) + photos.map { it.id }, undo.ids)
        assertNull("A second press finds nothing", runBlocking { repository.deleteItem(id) })
        undo(undo)

        assertEquals(before, shelf.find(id))
        wipe(undo)
        assertEquals("What came back isn't wiped", before, shelf.find(id))
        assertEquals(photos.map { it.id }.toSet(), shelf.streams())
    }

    @Test
    fun theEndOfAnUndoWipesTheItemAndItsPhotos() {
        val photo = shelf.newPhoto()
        val id = shelf.add(content(note = "One leg is loose"), listOf(photo))
        val undo = deleteItem(id)
        var ended = 0
        shelf.changes = 0
        runBlocking { repository.wipe(undo) { ended++ } }
        assertEquals(1, ended)
        assertEquals("Now sync may send the deletion", 1, shelf.changes)
        val row = database.item(id)
        assertEquals(ShelfRules.wiped(row), row)
        assertTrue(isWiped(photo.id))
        assertTrue(shelf.streams().isEmpty())
        undo(undo)
        assertNull("It comes back no more", shelf.find(id))
    }

    @Test
    fun aDeletedPlaceLeavesItsItemsAsTheyAre() {
        val place = shelf.addPlace("Storage room")
        val id = shelf.add(content(placeId = place))
        val before = database.item(id)
        val undo = deletePlace(place)
        assertEquals(before, database.item(id))
        assertNull(runBlocking { repository.deletePlace(place) })
        undo(undo)
        assertEquals("Storage room", database.place(place).name)
        assertFalse(database.place(place).record.isDeleted)
        assertEquals("Its items were never written", before, database.item(id))
        wipe(deletePlace(place))
        assertEquals("", database.place(place).name)
        assertEquals(before, database.item(id))
    }

    @Test
    fun anUndoAndAWipeLeaveARecordThatChangedMeanwhile() {
        val photo = shelf.newPhoto()
        val id = shelf.add(content("Drill"), listOf(photo))
        val undo = deleteItem(id)
        // Another phone edited the item later, and sync brought that.
        val row = database.item(id)
        database.take(row.copy(record = row.record.changed(), name = "Big drill"))
        wipe(undo)
        assertEquals("Big drill", shelf.find(id)?.content?.name)
        assertTrue("The photo is still as the delete left it", isWiped(photo.id))
    }

    @Test
    fun anUndoLeavesAPlaceThatAnotherPhoneDeletedLater() {
        val place = shelf.addPlace("Storage room")
        val undo = deletePlace(place)
        val row = database.place(place)
        database.take(row.copy(record = row.record.changed(deleted = true)))
        undo(undo)
        assertTrue(database.place(place).record.isDeleted)
        wipe(undo)
        assertEquals("The next start wipes it", "Storage room", database.place(place).name)
    }

    @Test
    fun aPhotoComesBackToAnItemThatSyncBroughtBack() {
        val photo = shelf.newPhoto()
        val id = shelf.add(content("Drill"), listOf(photo))
        val undo = deleteItem(id)
        val row = database.item(id)
        database.take(row.copy(record = row.record.changed(), name = "Big drill"))
        undo(undo)
        assertEquals("Big drill", shelf.find(id)?.content?.name)
        assertEquals(listOf(photo.id), shelf.find(id)?.photos?.map { it.id })
        assertEquals("One more change of the photos", 2, database.item(id).photoChanges)
        assertEquals(database.item(id).record.updatedAt, database.photo(photo.id).record.updatedAt)
    }

    @Test
    fun aPhotoNeverComesBackToADeletedItem() {
        val photo = shelf.newPhoto()
        val id = shelf.add(photos = listOf(photo))
        val undo = deleteItem(id)
        val row = database.item(id)
        database.take(row.copy(record = row.record.changed(deleted = true)))
        undo(undo)
        assertNull(shelf.find(id))
        assertTrue(database.photo(photo.id).record.isDeleted)
    }

    /** What another phone deleted later is no more as this delete left it. The next start wipes it. */
    @Test
    fun anUndoAndItsEndLeaveWhatAnotherPhoneDeletedLater() {
        val photo = shelf.newPhoto()
        val id = shelf.add(content("Drill"), listOf(photo))
        val first = deleteItem(id)
        val row = database.photo(photo.id)
        database.take(row.copy(record = row.record.changed(deleted = true)))
        undo(first)
        assertEquals("Only the item comes back", emptyList<Photo>(), shelf.find(id)?.photos)
        wipe(first)
        assertFalse(isWiped(photo.id))
        val second = deleteItem(id)
        val item = database.item(id)
        database.take(item.copy(record = item.record.changed(deleted = true)))
        wipe(second)
        assertEquals("Drill", database.item(id).name)
    }

    @Test
    fun theEndOfAnUndoTakesAnOlderPhotoThatCameMeanwhile() {
        val stored = shelf.newPhoto()
        val id = shelf.add(photos = listOf(stored))
        val late = idNumber(600)
        val row = database.photo(stored.id)
        val undo = deleteItem(id)
        shelf.putStream(late)
        database.take(row.copy(record = row.record.copy(id = late)))
        wipe(undo)
        assertTrue(isWiped(late))
        assertEquals(database.item(id).record.updatedAt, database.photo(late).record.updatedAt)
        assertEquals(emptySet<String>(), shelf.streams())
    }

    @Test
    fun aStartWipesWhatIsDeletedButForAnOpenUndo() {
        val photos = List(2) { shelf.newPhoto() }
        val open = shelf.add(content("Still in its Undo"), listOf(photos[0]))
        val old = shelf.add(content("Old"), listOf(photos[1]))
        val places = listOf(shelf.addPlace("Open"), shelf.addPlace("Old"))
        val undo = deleteItem(open)
        val undoOfPlace = deletePlace(places[0])
        deleteItem(old)
        deletePlace(places[1])

        assertTrue(runBlocking { repository.sweep(undo.ids + undoOfPlace.ids) })

        assertEquals(listOf("Still in its Undo", ""), listOf(open, old).map { database.item(it).name })
        assertEquals(listOf("Open", ""), places.map { database.place(it).name })
        assertEquals(listOf(false, true), photos.map { isWiped(it.id) })
        assertEquals(setOf(photos[0].id), shelf.streams())
        undo(undo)
        assertEquals(listOf(photos[0].id), shelf.find(open)?.photos?.map { it.id })
    }

    /** Its item can still come back, and then the photo shows with it. Until then it counts nowhere. */
    @Test
    fun aLatePhotoWaitsWithItsItemForTheEndOfTheUndo() {
        val stored = shelf.newPhoto(5_000)
        val id = shelf.add(photos = listOf(stored))
        val row = database.photo(stored.id)
        val undo = deleteItem(id)
        val late = idNumber(600)
        database.take(row.copy(record = row.record.copy(id = late), position = 1))
        assertEquals(PhotoTotals(0, 0), following(repository.photoTotals()).awaitValue { true })
        assertEquals(0L, runBlocking { repository.photoBytes(emptySet()) })

        assertTrue(runBlocking { repository.sweep(undo.ids) })

        assertFalse(database.photo(late).record.isDeleted)
        undo(undo)
        assertEquals(listOf(stored.id, late), shelf.find(id)?.photos?.map { it.id })
    }

    @Test
    fun aStartWithNothingToWipeTellsNobody() {
        shelf.add()
        val before = shelf.changes
        assertTrue(runBlocking { repository.sweep() })
        assertEquals(before, shelf.changes)
    }

    @Test
    fun anOlderPhotoOfAWipedItemGoesWithTheItemsTime() {
        val id = shelf.add()
        wipe(deleteItem(id))
        val item = database.item(id).record
        val (older, same) = listOf(2L, 3L).map { idNumber(100 + it) }
        val row = PhotoEntity(item.copy(id = older, createdAt = 1, updatedAt = item.updatedAt - 1, deletedAt = null), 0, id, 0, 5, WRAPPED_KEY)
        // Sync brought both after the wipe. One was added at the very time of the delete.
        database.take(row)
        database.take(row.copy(record = row.record.copy(id = same, updatedAt = item.updatedAt)))
        shelf.putStream(older, 5)
        shelf.putStream(same, 5)

        assertTrue(runBlocking { repository.sweep() })

        assertTrue(isWiped(older))
        assertEquals("With the item's time, on every phone the same", item.updatedAt, database.photo(older).record.updatedAt)
        assertFalse(database.photo(same).record.isDeleted)
        assertEquals(setOf(same), shelf.streams())
    }

    @Test
    fun aStartRemovesTheStreamsThatNothingNeeds() {
        val stored = shelf.newPhoto()
        shelf.add(photos = listOf(stored))
        val new = shelf.newPhoto()
        shelf.putStream(idNumber(77))
        shelf.store.folder.resolve(idNumber(78) + ".part").writeText("cut short")
        assertTrue(runBlocking { repository.sweep() })
        assertEquals(setOf(stored.id, new.id), shelf.streams())
    }

    @Test
    fun aRefusedDeleteOrUndoChangesNothing() {
        val photo = shelf.newPhoto()
        val id = shelf.add(photos = listOf(photo))
        database.refuseWrites("photo")
        assertThrows(SQLException::class.java) { deleteItem(id) }
        assertNotNull(shelf.find(id))
        database.acceptWrites("photo")
        val undo = deleteItem(id)
        database.refuseWrites("photo")
        assertThrows(SQLException::class.java) { undo(undo) }
        assertNull("The item does not come back without its photo", shelf.find(id))
        assertThrows(SQLException::class.java) { wipe(undo) }
        shelf.cuts = 0
        assertThrows(SQLException::class.java) { runBlocking { repository.sweep() } }
        assertEquals("What an earlier wipe cleared goes all the same", 1, shelf.cuts)
        assertEquals("The stream stays with its record", setOf(photo.id), shelf.streams())
        database.acceptWrites("photo")
        undo(undo)
        assertEquals(listOf(photo.id), shelf.find(id)?.photos?.map { it.id })
    }

    @Test
    fun aFileThatCannotBeCutIsReported() {
        shelf.isCut = false
        assertFalse(runBlocking { repository.sweep() })
    }

    // Reading

    @Test
    fun theListsFollowEachWrite() {
        val lists = following(repository.shelf())
        val places = following(repository.placesAndCounts())
        assertEquals(Shelf(emptyList(), emptyList(), emptyMap()), lists.awaitValue { true })
        val room = shelf.addPlace("Storage room")
        val photos = listOf(shelf.newPhoto(), shelf.newPhoto())
        val chair = shelf.add(content(placeId = room, spot = "Box 3"), photos)
        val lamp = shelf.add(content("Lamp"))

        val read = lists.awaitValue { it.items.size == 2 }
        assertEquals(listOf("Storage room"), read.places.map { it.name })
        assertEquals(mapOf(chair to Photo(photos[0].id, photos[0].size)), read.firstPhotos)
        assertEquals("Box 3", read.items.single { it.id == chair }.spot)
        assertEquals(mapOf(room to 1, NO_PLACE to 1), places.awaitValue { it.counts.size == 2 }.counts)

        change(chair, ItemEdit(photos = PhotoEdit(removed = setOf(photos[0].id))))
        assertEquals(photos[1].id, lists.awaitValue { it.firstPhotos[chair]?.id != photos[0].id }.firstPhotos[chair]?.id)
        deleteItem(chair)
        lists.awaitValue { shown -> shown.items.map { it.id } == listOf(lamp) }
        deletePlace(room)
        assertEquals(mapOf(NO_PLACE to 1), places.awaitValue { it.places.isEmpty() }.counts)
    }

    @Test
    fun aSearchLooksIntoEveryNote() {
        // More than one page of notes, and an item that comes last in the order of the pages.
        repeat(600) { shelf.add(content(note = if (it == 599) "Borrowed from Nino" else "x")) }
        val noted = database.items().all().single { it.note != "x" }.record.id
        val reads = following(repository.shelf { "Nino" in it })
        assertEquals(setOf(noted), reads.awaitValue { it.items.size == 600 }.foundInNote)
        change(noted, ItemEdit(note = ""))
        reads.awaitValue { it.foundInNote.isEmpty() }
    }

    @Test
    fun anItemAndTheTotalsFollowEachWrite() {
        val photo = shelf.newPhoto(5_000)
        val id = shelf.add(photos = listOf(photo))
        val item = following(repository.item(id))
        val totals = following(repository.photoTotals())
        assertEquals(PhotoTotals(1, 5_000), totals.awaitValue { it.count == 1 })
        assertEquals(1, item.awaitValue { it != null }?.photos?.size)
        assertEquals(5_000L, runBlocking { repository.photoBytes(emptySet()) })
        assertEquals("Without what the form removed", 0L, runBlocking { repository.photoBytes(setOf(photo.id, idNumber(99))) })
        deleteItem(id)
        assertNull(item.awaitValue { it == null })
        assertEquals(PhotoTotals(0, 0), totals.awaitValue { it.count == 0 })
        assertEquals("A photo that was deleted meanwhile is not taken off twice", 0L, runBlocking { repository.photoBytes(setOf(photo.id)) })
        assertNull(following(repository.item(idNumber(99))).awaitValue { true })
    }

    @Test
    fun aReadThatFailsIsTriedAgain() {
        shelf.add()
        val lists = following(repository.shelf())
        lists.awaitValue { it.items.size == 1 }
        database.refuseReadsOfShown("item")
        database.writeTo("item")
        assertTrue(checkNotNull(lists.await { it?.isFailure == true }).isFailure)
        database.acceptReadsOfShown("item")
        assertEquals(1, lists.awaitValue { true }.items.size)
    }

    /** See [startedAgain]: a list that would follow no write says that it cannot be read, in every screen. */
    @Test
    fun ifRoomCannotStartToWatchNoScreenShowsOldData() {
        shelf.add()
        val lists = database.whileRoomCannotStartToWatch { following(repository.shelf()).also { reads -> reads.await { it != null } } }
        assertTrue(checkNotNull(lists.value).isFailure)
        assertTrue(checkNotNull(following(repository.placesAndCounts()).await { it != null }).isFailure)
    }

    @Test
    fun aSaveThatAStopCutOffIsFoundAgain() = runBlocking {
        val photo = shelf.newPhoto()
        val id = shelf.add(photos = listOf(photo))
        assertTrue(repository.isStored(id))
        assertTrue(repository.isStored(photo.id))
        deleteItem(id)
        assertTrue("Also once it is deleted", repository.isStored(id))
        assertFalse(repository.isStored(idNumber(99)))
        val dropped = shelf.newPhoto()
        repository.files.drop(listOf(dropped))
        assertFalse(repository.isStored(dropped.id))
        assertNotEquals(id, repository.newItemId())
    }

    /** The form can come back while the Save that it left still writes. */
    @Test
    fun whetherASaveIsWrittenIsKnownOnlyAtItsEnd() = runBlocking {
        val photo = shelf.newPhoto()
        val id = repository.newItemId()
        val answers = listOf(id, photo.id).map { async(Dispatchers.IO) { repository.isStored(it) } }
        delay(300)
        assertTrue("No answer yet", answers.none { it.isCompleted })
        assertTrue(repository.addItem(id, content(), listOf(photo)))
        assertEquals(listOf(true, true), answers.awaitAll())
    }
}
