package app.shkriuss.feature.photos

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** **Move to trash**, **Remove from album** and **Delete album** (docs/apps/photos/spec.md, "The trash" and "Albums", points 5 and 7). */
@RunWith(RobolectricTestRunner::class)
class ActionsViewModelTest {
    private val models = TestModels()
    private val photos = models.photos
    private val actions = models.actions()
    private val message get() = models.snackbars.current

    @After
    fun close() = models.close()

    @Test
    fun moveToTrashOffersUndo() {
        val ids = setOf(photos.photo(), photos.photo())
        actions.moveToTrash(ids)
        assertEquals(2, (message.await { it != null } as PhotosMessage.Trashed).undo.count)
        assertEquals(emptyList<String>(), photos.timeline())
        models.snackbars.undo()
        eventually { photos.timeline().toSet() == ids }
    }

    @Test
    fun aMoveToTrashThatIsRefusedSaysSo() {
        val id = photos.photo()
        photos.database.refuseWrites("photo")
        actions.moveToTrash(setOf(id))
        assertEquals(PhotosMessage.NotChanged, message.await { it != null })
        assertEquals(listOf(id), photos.timeline())
    }

    /** Two presses in one moment, or a photo that goes away under the finger. */
    @Test
    fun aMoveToTrashOfWhatIsThereNoMoreSaysNothing() {
        val id = photos.photo()
        photos.trash(id)
        actions.moveToTrash(setOf(id))
        stays { message.value == null }
    }

    /** With no screen, nobody can press Undo: it is over at once. */
    @Test
    fun ifPhotosLeavesTheScreenBeforeTheWriteThereIsNoUndo() {
        val id = photos.photo()
        models.whileTheDatabaseWaits {
            actions.moveToTrash(setOf(id))
            models.snackbars.endUndo()
        }
        eventually { photos.inTrash() == listOf(id) }
        stays { message.value == null }
    }

    // Remove from album.

    @Test
    fun removeFromAlbumOffersUndoAndLeavesThePhotos() {
        val trips = photos.album("Trips")
        val (old, new) = List(2) { photos.photo(takenAt = it.toLong(), album = trips) }
        actions.removeFromAlbum(trips, setOf(old))
        val removed = (message.await { it != null } as PhotosMessage.Removed).undo
        assertEquals(1 to "Trips", removed.count to removed.album)
        assertEquals(listOf(new), photos.inAlbum(trips))
        assertEquals(listOf(new, old), photos.timeline())
        models.snackbars.undo()
        eventually { photos.inAlbum(trips) == listOf(new, old) }
    }

    @Test
    fun aRemoveThatIsRefusedSaysSo() {
        val trips = photos.album("Trips")
        val id = photos.photo(album = trips)
        photos.database.refuseWrites("album_photo")
        actions.removeFromAlbum(trips, setOf(id))
        assertEquals(PhotosMessage.NotChanged, message.await { it != null })
        assertEquals(listOf(id), photos.inAlbum(trips))
    }

    // Delete album.

    private fun open(album: String, vararg ids: String): AlbumScreen = models.albums().run {
        state.await { it.loading == Loading.DONE }.albums.single { it.id == album }.let(::open)
        checkNotNull(state.await { screen -> screen.open?.shown?.photos?.count == ids.size }.open)
    }

    @Test
    fun anAlbumIsDeletedAfterTheQuestionAndItsPhotosStay() {
        val trips = photos.album("Trips")
        val id = photos.photo(album = trips)
        actions.askDelete(open(trips, id))
        assertEquals(AlbumToDelete(trips, "Trips", photos = 1), actions.deleting.value)
        actions.deleteAlbum()
        assertNull("It closes at the press", actions.deleting.value)
        eventually { photos.albumNames().isEmpty() }
        assertEquals(listOf(id), photos.timeline())
    }

    @Test
    fun anAlbumThatIsKeptStays() {
        val trips = photos.album("Trips")
        actions.askDelete(open(trips))
        actions.keepAlbum()
        assertNull(actions.deleting.value)
        // A press that comes after it.
        actions.deleteAlbum()
        stays { photos.albumNames() == listOf("Trips") }
    }

    @Test
    fun aDeleteThatIsRefusedSaysSo() {
        val trips = photos.album("Trips")
        photos.database.refuseWrites("album")
        actions.askDelete(open(trips))
        actions.deleteAlbum()
        assertEquals(PhotosMessage.NotChanged, message.await { it != null })
        assertEquals(listOf("Trips"), photos.albumNames())
    }
}
