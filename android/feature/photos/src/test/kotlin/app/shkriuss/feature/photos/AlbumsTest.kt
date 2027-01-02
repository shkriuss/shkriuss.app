package app.shkriuss.feature.photos

import android.database.SQLException
import app.shkriuss.core.data.isDeleted
import app.shkriuss.feature.photos.data.AlbumSquare
import app.shkriuss.feature.photos.data.PhotoSquare
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The albums, and which photos each of them shows (docs/apps/photos/spec.md, "Albums" and "Which photos an album shows"). */
@RunWith(RobolectricTestRunner::class)
class AlbumsTest {
    private val photos = TestPhotos()
    private val repository = photos.repository

    @After
    fun close() = photos.close()

    private fun add(album: String, vararg ids: String): AddedToAlbum? = runBlocking { repository.addToAlbum(album, ids.toList()) }

    private fun remove(album: String, vararg ids: String): PhotosUndo.Removal? = runBlocking { repository.removeFromAlbum(album, ids.toList()) }

    private fun undo(undo: PhotosUndo) = runBlocking { repository.undo(undo) }

    private fun rename(album: String, name: String): AlbumSaved = runBlocking { repository.renameAlbum(album, name) }

    private fun squares(): List<AlbumSquare> = repository.albums().now().sortedBy { it.name }

    /** An album that shows [count] photos, [newest] as the newest. */
    private fun square(id: String, name: String, count: Int, newest: String?) =
        AlbumSquare(id, name, count, newest?.let(photos::row)?.let { PhotoSquare(it.record.id, it.mimeType, it.size, it.takenAt) })

    private fun names(): List<String> = squares().map { it.name }

    /** The entries that are not deleted. */
    private fun entries(): List<Pair<String, String>> = photos.database.entries().all().filter { !it.record.isDeleted }.map { it.albumId to it.photoId }

    private fun assertDeletedOnesAreWiped() {
        assertTrue(photos.database.entries().all().all(PhotosRules::mayBeTaken))
        assertTrue(photos.database.albums().all().all(PhotosRules::mayBeTaken))
    }

    @Test
    fun anAlbumShowsItsPhotosTheLatestFirst() {
        val trips = photos.album("Trips")
        val old = photos.photo(takenAt = 1)
        val new = photos.photo(takenAt = 2)
        photos.photo(takenAt = 3)
        assertEquals(AddedToAlbum("Trips", added = 2, wereThere = 0), add(trips, old, new))
        assertEquals(listOf(new, old), photos.inAlbum(trips))
        assertEquals("Trips", repository.album(trips).now()?.name)
        assertNull(photos.inAlbum(idOf(1)))
    }

    @Test
    fun aPhotoCanBeInSeveralAlbumsAndInEachOnce() {
        val trips = photos.album("Trips")
        val home = photos.album("Home")
        val (a, b) = List(2) { photos.photo(takenAt = it.toLong(), album = trips) }
        val c = photos.photo(takenAt = 9)
        assertEquals(AddedToAlbum("Trips", added = 1, wereThere = 2), add(trips, a, b, c, c))
        add(home, a)
        assertEquals(listOf(trips to a, trips to b, trips to c, home to a), entries())
        assertEquals(setOf("Trips", "Home"), repository.photo(a).now()?.albums?.map { it.name }?.toSet())
        assertEquals(listOf(square(home, "Home", 1, a), square(trips, "Trips", 3, c)), squares())
    }

    @Test
    fun whatIsNotShownAnyMoreIsNotPutIntoAnAlbum() {
        val trips = photos.album("Trips")
        val trashed = photos.photo().also { photos.trash(it) }
        assertEquals(AddedToAlbum("Trips", added = 0, wereThere = 0), add(trips, trashed, idOf(1)))
        assertEquals(emptyList<Any>(), entries())
        runBlocking { repository.deleteAlbum(trips) }
        val id = photos.photo()
        assertNull("The album is gone", add(trips, id))
        assertEquals(emptyList<Any>(), entries())
    }

    @Test
    fun aPhotoInTheTrashIsInItsAlbumsAgainWhenItIsRestored() {
        val trips = photos.album("Trips")
        val old = photos.photo(takenAt = 1, album = trips)
        val id = photos.photo(takenAt = 2, album = trips)
        photos.trash(id)
        assertEquals(listOf(old), photos.inAlbum(trips))
        assertEquals(listOf(square(trips, "Trips", 1, old)), squares())
        photos.trash(old)
        assertEquals(listOf(square(trips, "Trips", 0, null)), squares())
        runBlocking { repository.restore(listOf(id)) }
        assertEquals(listOf(id), photos.inAlbum(trips))
    }

    /** A restore can bring an entry whose album or photo is not here, and two entries for the same two. */
    @Test
    fun whatARestoreBringsNeverShowsAPhotoTwiceOrOneThatIsNotHere() {
        val trips = photos.album("Trips")
        val id = photos.photo(takenAt = 5, album = trips)
        photos.takeEntry(idOf(1), trips, id)
        photos.takeEntry(idOf(2), trips, idOf(99))
        photos.takeEntry(idOf(3), idOf(98), id)
        assertEquals(listOf(id), photos.inAlbum(trips))
        assertEquals(listOf(square(trips, "Trips", 1, id)), squares())
        assertEquals(listOf("Trips"), repository.photo(id).now()?.albums?.map { it.name })
        assertEquals("No third entry", AddedToAlbum("Trips", added = 0, wereThere = 1), add(trips, id))
        // The album and the photo that were missing come later.
        photos.takeAlbum(idOf(98), "Home")
        photos.takePhoto(idOf(99), takenAt = 1)
        assertEquals(listOf(id), photos.inAlbum(idOf(98)))
        assertEquals(listOf(id, idOf(99)), photos.inAlbum(trips))

        // So can an entry of a photo or an album that was deleted here.
        photos.trash(idOf(99))
        photos.erase(idOf(99))
        photos.takeEntry(idOf(4), trips, idOf(99))
        runBlocking { repository.deleteAlbum(idOf(98)) }
        photos.takeEntry(idOf(5), idOf(98), id)
        assertEquals(listOf(id), photos.inAlbum(trips))
        assertEquals(listOf(square(trips, "Trips", 1, id)), squares())
        assertEquals(listOf("Trips"), repository.photo(id).now()?.albums?.map { it.name })

        assertEquals("Both entries go", 1, remove(trips, id)?.count)
        assertEquals(emptyList<String>(), photos.inAlbum(trips))
        assertDeletedOnesAreWiped()
    }

    @Test
    fun undoPutsBackWhatWasRemovedFromAnAlbum() {
        val trips = photos.album("Trips")
        val (a, b, c) = List(3) { photos.photo(takenAt = it.toLong(), album = trips) }
        val undo = checkNotNull(remove(trips, a, b, idOf(1)))
        assertEquals(2 to "Trips", undo.count to undo.album)
        assertEquals(listOf(c), photos.inAlbum(trips))
        assertDeletedOnesAreWiped()
        assertEquals("The photos stay", listOf(c, b, a), photos.timeline())
        undo(undo)
        assertEquals(listOf(c, b, a), photos.inAlbum(trips))
        undo(undo)
        assertEquals("Nothing twice", 3, entries().size)
    }

    @Test
    fun undoPutsBackOnlyWhatIsStillThere() {
        val trips = photos.album("Trips")
        val (again, trashed, erased) = List(3) { photos.photo(takenAt = it.toLong(), album = trips) }
        val undo = checkNotNull(remove(trips, again, trashed, erased))
        add(trips, again)
        photos.trash(trashed, erased)
        photos.erase(erased)
        undo(undo)
        assertEquals(listOf(trips to again, trips to trashed), entries())
        runBlocking { repository.restore(listOf(trashed)) }
        assertEquals("It is back in its album", listOf(trashed, again), photos.inAlbum(trips))

        val second = checkNotNull(remove(trips, again))
        runBlocking { repository.deleteAlbum(trips) }
        undo(second)
        assertEquals("The album is gone", emptyList<Any>(), entries())
    }

    @Test
    fun whatIsNotInTheAlbumIsNotRemoved() {
        val trips = photos.album("Trips")
        val id = photos.photo()
        assertNull(remove(trips, id))
        assertNull(remove(idOf(1), id))
    }

    /** SQLite can write the whole file anew for it, and the snackbar with Undo must not wait for that. */
    @Test
    fun whatWasWipedLeavesTheFilesOnceTheUndoEnded() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val snackbars = PhotosSnackbars(repository, scope, Dispatchers.IO) {}
            fun offer(write: suspend () -> PhotosMessage) = runBlocking { snackbars.offer(snackbars.leaveCount(), deleting = null, write) }
            val trips = photos.album("Trips")
            val id = photos.photo(album = trips)
            photos.cuts = 0
            offer { PhotosMessage.Removed(checkNotNull(remove(trips, id))) }
            stays { photos.cuts == 0 }
            snackbars.endUndo()
            eventually { photos.cuts == 1 }
            offer { PhotosMessage.Trashed(photos.trash(id)) }
            snackbars.endUndo()
            stays { photos.cuts == 1 }
        } finally {
            scope.end()
        }
    }

    @Test
    fun aDeletedAlbumIsWipedWithItsEntriesAndItsPhotosStay() {
        val trips = photos.album("Trips")
        val home = photos.album("Home")
        val id = photos.photo(album = trips)
        add(home, id)
        photos.cuts = 0
        runBlocking { repository.deleteAlbum(trips) }
        assertEquals(listOf("Home"), names())
        assertEquals(listOf(home to id), entries())
        assertDeletedOnesAreWiped()
        assertEquals(listOf(id), photos.timeline())
        assertEquals(1, photos.cuts)
        runBlocking { repository.deleteAlbum(trips) }
        assertEquals("It is gone already", 1, photos.cuts)
    }

    @Test
    fun aRefusedDeleteKeepsTheAlbumAndItsPhotos() {
        val trips = photos.album("Trips")
        val id = photos.photo(album = trips)
        photos.database.refuseWrites("album")
        assertThrows(SQLException::class.java) { runBlocking { repository.deleteAlbum(trips) } }
        assertEquals(listOf(id), photos.inAlbum(trips))
    }

    // The names

    @Test
    fun twoAlbumsHaveNotTheSameName() {
        val trips = photos.album("Trips")
        val home = photos.album("Öl")
        assertEquals(AlbumSaved.Taken, runBlocking { repository.addAlbum("TRIPS") })
        assertEquals(AlbumSaved.Taken, rename(home, "trips"))
        assertEquals(AlbumSaved.Taken, rename(trips, "ÖL"))
        assertEquals("Only its capitals change", AlbumSaved.Done(trips), rename(trips, "TRIPS"))
        assertEquals(listOf("TRIPS", "Öl"), names())
        runBlocking { repository.deleteAlbum(trips) }
        photos.album("trips")
        assertEquals("The name of a deleted album is free", listOf("trips", "Öl"), names())
        assertEquals(AlbumSaved.IsGone, rename(trips, "Else"))
    }

    @Test
    fun aNameThatDidNotChangeWritesNothing() {
        val trips = photos.album("Trips")
        photos.takeAlbum(idOf(1), "Trips")
        val before = photos.database.albums().all()
        assertEquals("Also when a restore brought another of this name", AlbumSaved.Done(trips), rename(trips, "Trips"))
        assertEquals(before, photos.database.albums().all())
        assertEquals(AlbumSaved.Taken, rename(trips, "trips"))
    }

    @Test
    fun aNameOutsideTheLimitsIsNotStored() {
        listOf("", "a\nb", "a".repeat(101)).forEach { name ->
            val refused = assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.addAlbum(name) } }
            assertEquals("An album outside its limits", refused.message)
        }
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun photosKeepsAThousandAlbums() {
        photos.database.sql(
            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 999) " +
                "INSERT INTO album (id, createdAt, updatedAt, deletedAt, changeNumber, name) SELECT printf('22222222-2222-4222-8222-%012d', i), 1, 1, NULL, -i, 'Album ' || i FROM n",
        )
        val last = photos.album("Trips")
        assertEquals(AlbumSaved.TooMany, runBlocking { repository.addAlbum("Home") })
        assertEquals("The name is looked at first", AlbumSaved.Taken, runBlocking { repository.addAlbum("album 7") })
        assertEquals(AlbumSaved.Done(last), rename(last, "Home"))
    }

    // Adding into an album that is open

    @Test
    fun aPhotoIsAddedWithoutAnAlbumThatIsGone() {
        val trips = photos.album("Trips")
        val inside = photos.photo(takenAt = 2, album = trips)
        assertEquals(listOf(inside), photos.inAlbum(trips))
        runBlocking { repository.deleteAlbum(trips) }
        val without = photos.photo(takenAt = 1, album = trips)
        assertEquals(listOf(inside, without), photos.timeline())
        assertEquals(emptyList<Any>(), entries())
    }

    @Test
    fun anExactCopyGoesIntoTheOpenAlbumOnce() {
        val trips = photos.album("Trips")
        val id = photos.photo()
        fun take(album: String?) = runBlocking { repository.takeInstead(id, album) }
        assertTrue(take(null))
        assertEquals(emptyList<Any>(), entries())
        repeat(2) { assertTrue(take(trips)) }
        assertEquals(listOf(trips to id), entries())
        runBlocking { repository.deleteAlbum(trips) }
        assertTrue("It is here, though the album is gone", take(trips))
        assertEquals(emptyList<Any>(), entries())
        photos.trash(id)
        assertEquals("A photo in the trash is none", false, take(trips))
    }

    /** An open album must hear of a write to each of the three tables. */
    @Test
    fun anOpenAlbumFollowsItsPhotosAndItsName() = runBlocking {
        val trips = photos.album("Trips")
        val id = photos.photo()
        var seen: OpenAlbum? = null
        val first = CompletableDeferred<Unit>()
        val reading = launch(Dispatchers.IO) {
            repository.album(trips).onEach {
                seen = it.getOrThrow()
                first.complete(Unit)
            }.first { it.getOrThrow() == null }
        }
        withTimeout(30_000) { first.await() }
        repository.addToAlbum(trips, listOf(id))
        eventually { seen?.photos?.size == 1 }
        repository.renameAlbum(trips, "Home")
        eventually { seen?.name == "Home" }
        repository.moveToTrash(listOf(id))
        eventually { seen?.photos?.isEmpty() == true }
        repository.deleteAlbum(trips)
        withTimeout(30_000) { reading.join() }
    }
}
