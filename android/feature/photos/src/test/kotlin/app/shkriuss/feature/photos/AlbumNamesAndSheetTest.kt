package app.shkriuss.feature.photos

import app.shkriuss.feature.photos.data.NameOfAlbum
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** **New album**, **Rename** and **Add to album** (docs/apps/photos/spec.md, "Albums", points 4 and 6, and "A press twice or late"). */
@RunWith(RobolectricTestRunner::class)
class AlbumNamesAndSheetTest {
    private val models = TestModels()
    private val photos = models.photos
    private val actions = models.actions()
    private val names = actions.names
    private val sheet = actions.toAlbum
    private val message get() = models.snackbars.current

    /** How often a choosing ended. */
    private val ended = AtomicInteger()

    @After
    fun close() = models.close()

    private fun save(name: String) {
        names.onNameChange(name)
        names.save()
    }

    private fun problem(): AlbumProblem? = names.state.await { it?.isSaving != true }?.problem

    private fun isClosed() = names.state.await { it == null }

    private fun rename(album: String, name: String) = names.openRename(NameOfAlbum(album, name))

    // The dialog of a name.

    @Test
    fun aNewAlbumGetsTheNameWithoutSpacesAtItsEnds() {
        names.openNew()
        assertEquals(AlbumNameScreen(album = null, photos = null, name = ""), names.state.value)
        save("  Summer\n2026 ")
        isClosed()
        assertEquals(listOf("Summer 2026"), photos.albumNames())
        assertNull("The new album says it all", message.value)
    }

    @Test
    fun aNameThatIsRefusedStaysWithTheReasonUntilItIsRight() {
        photos.album("Trips")
        names.openNew()
        save("  ")
        assertEquals(AlbumProblem.EMPTY, problem())
        names.onNameChange("x".repeat(101))
        assertEquals("What is wrong now", AlbumProblem.TOO_LONG, problem())
        names.onNameChange("x".repeat(100))
        assertNull(problem())
        save("TRIPS")
        assertEquals(AlbumProblem.TAKEN, problem())
        assertEquals("TRIPS", names.state.value?.name)
        names.onNameChange("TRIPS 2")
        assertNull(problem())
        names.save()
        isClosed()
        assertEquals(setOf("Trips", "TRIPS 2"), photos.albumNames().toSet())
    }

    @Test
    fun aNameTheDatabaseRefusesStaysInTheDialog() {
        photos.database.refuseWrites("album")
        names.openNew()
        save("Trips")
        assertEquals(AlbumProblem.NOT_SAVED, problem())
        assertEquals("Trips", names.state.value?.name)
        names.onNameChange("Trips 2")
        assertEquals("It says nothing of the name", AlbumProblem.NOT_SAVED, problem())
        photos.database.acceptWrites("album")
        names.save()
        isClosed()
        assertEquals(listOf("Trips 2"), photos.albumNames())
    }

    @Test
    fun noMoreAlbumsThanPhotosKeeps() {
        repeat(PhotosLimits.MOST_ALBUMS) { photos.takeAlbum(idOf(it), "Album $it") }
        names.openNew()
        save("One more")
        assertEquals(AlbumProblem.TOO_MANY, problem())
        names.cancel()
        assertNull(names.state.value)
        rename(idOf(7), "Album 7")
        save("Seven")
        isClosed()
        assertTrue("Seven" in photos.albumNames())
    }

    @Test
    fun anAlbumIsRenamed() {
        val trips = photos.album("Trips")
        rename(trips, "Trips")
        assertEquals("Trips", names.state.value?.name)
        save("trips")
        isClosed()
        assertEquals("Its own name is not taken", listOf("trips"), photos.albumNames())
    }

    @Test
    fun cancelWritesNothing() {
        names.openNew()
        names.onNameChange("Trips")
        names.cancel()
        assertNull(names.state.value)
        names.save()
        stays { photos.albumNames().isEmpty() }
    }

    /** Another dialog, a key and a Cancel that come while the name is saved change nothing. */
    @Test
    fun whileANameIsSavedNoOtherPressCounts() {
        photos.album("Home")
        names.openNew()
        models.whileTheDatabaseWaits {
            save("Trips")
            names.save()
            names.cancel()
            names.onNameChange("Other")
            names.openNew()
            assertEquals("Trips" to true, names.state.value?.let { it.name to it.isSaving })
        }
        isClosed()
        stays { photos.albumNames().toSet() == setOf("Home", "Trips") }
    }

    @Test
    fun anAlbumThatWentAwayMeanwhileSaysSo() {
        val trips = photos.album("Trips")
        rename(trips, "Trips")
        runBlocking { photos.repository.deleteAlbum(trips) }
        save("Travels")
        isClosed()
        assertEquals(PhotosMessage.NotChanged, message.await { it != null })
        assertEquals(emptyList<String>(), photos.albumNames())
    }

    // The sheet.

    private fun openSheet(vararg ids: String) = sheet.open(ids.toSet(), onAdded = { ended.incrementAndGet() })

    private fun added(): AddedToAlbum = (message.await { it != null } as PhotosMessage.InAlbum).added

    @Test
    fun aTapOnAnAlbumAddsThePhotosAndClosesTheSheet() {
        val trips = photos.album("Trips")
        val (a, b) = List(2) { photos.photo(takenAt = it.toLong()) }
        photos.putInto(trips, a)
        openSheet(a, b)
        assertEquals(setOf(a, b), sheet.state.value?.ids)
        sheet.addTo(trips)
        assertNull("It closes at the press", sheet.state.value)
        assertEquals(AddedToAlbum("Trips", added = 1, wereThere = 1), added())
        assertEquals(listOf(b, a), photos.inAlbum(trips))
        assertEquals("The choosing ends", 1, ended.get())
    }

    @Test
    fun aSecondTapAndATapAfterCloseDoNothing() {
        val (trips, home) = listOf(photos.album("Trips"), photos.album("Home"))
        val id = photos.photo()
        openSheet(id)
        sheet.addTo(trips)
        sheet.addTo(home)
        sheet.addToNew()
        assertEquals("Trips", added().name)
        assertNull(names.state.value)
        openSheet(id)
        sheet.close()
        sheet.addTo(home)
        stays { photos.inAlbum(home).isNullOrEmpty() }
        assertEquals(1, ended.get())
        openSheet()
        assertNull("With nothing chosen it does not open", sheet.state.value)
    }

    @Test
    fun anAlbumThatWasDeletedMeanwhileSaysSoAndTheChoosingStays() {
        val trips = photos.album("Trips")
        openSheet(photos.photo())
        runBlocking { photos.repository.deleteAlbum(trips) }
        sheet.addTo(trips)
        assertEquals(PhotosMessage.NotChanged, message.await { it != null })
        assertEquals(0, ended.get())
    }

    @Test
    fun anAddThatIsRefusedSaysSoAndTheChoosingStays() {
        val trips = photos.album("Trips")
        openSheet(photos.photo())
        photos.database.refuseWrites("album_photo")
        sheet.addTo(trips)
        assertEquals(PhotosMessage.NotChanged, message.await { it != null })
        assertEquals(emptyList<String>(), photos.inAlbum(trips))
        assertEquals(0, ended.get())
    }

    /** The photos went to the trash in that moment. */
    @Test
    fun ifNoneOfThePhotosIsLeftNothingIsSaid() {
        val trips = photos.album("Trips")
        val id = photos.photo()
        openSheet(id)
        photos.trash(id)
        sheet.addTo(trips)
        eventually { ended.get() == 1 }
        stays { message.value == null }
    }

    @Test
    fun aNewAlbumFromTheSheetGetsThePhotos() {
        val id = photos.photo()
        openSheet(id)
        sheet.addToNew()
        assertNull(sheet.state.value)
        assertNotNull(names.state.value)
        save(" ")
        assertEquals(AlbumProblem.EMPTY, problem())
        assertEquals("Not before the album is there", 0, ended.get())
        save("Trips")
        assertEquals(AddedToAlbum("Trips", added = 1, wereThere = 0), added())
        assertEquals(1, ended.get())
        assertEquals(listOf("Trips"), photos.repository.photo(id).now()?.albums?.map { it.name })
        // The next new album is for no photo.
        names.openNew()
        save("Home")
        isClosed()
        assertEquals(listOf("Trips"), photos.repository.photo(id).now()?.albums?.map { it.name })
    }

    @Test
    fun aNewAlbumThatIsCancelledAddsNothing() {
        openSheet(photos.photo())
        sheet.addToNew()
        names.cancel()
        assertEquals(0, ended.get())
        assertEquals(emptyList<String>(), photos.albumNames())
    }
}
