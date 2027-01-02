package app.shkriuss.feature.photos

import androidx.lifecycle.SavedStateHandle
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.writeTo
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The destination **Albums** (docs/apps/photos/spec.md, "Albums"). */
@RunWith(RobolectricTestRunner::class)
class AlbumsViewModelTest {
    private val models = TestModels()
    private val photos = models.photos

    private val trips = photos.album("Trips")

    /** Two photos of 24 December in the album, the latest first, one of the day before, and one that is in no album. */
    private val late = photos.photo(clockTime("2026-12-24T20:00"), trips)
    private val early = photos.photo(clockTime("2026-12-24T08:00"), trips)
    private val older = photos.photo(clockTime("2026-12-23T12:00"), trips)
    private val other = photos.photo(clockTime("2026-12-24T12:00"))

    @After
    fun close() = models.close()

    private val AlbumScreen.ids: List<List<String>> get() = shown.photos.days.map { day -> day.photos.map { it.id } }

    private fun AlbumsViewModel.lists(vararg names: String): AlbumsScreen =
        state.await { it.loading == Loading.DONE && it.albums.map { album -> album.name } == names.toList() }

    private fun AlbumsViewModel.tap(name: String) = open(state.await { screen -> screen.albums.any { it.name == name } }.albums.single { it.name == name })

    private fun AlbumsViewModel.shows(vararg days: List<String>): AlbumScreen =
        checkNotNull(state.await { screen -> screen.open?.let { it.shown.loading == Loading.DONE && it.ids == days.toList() } == true }.open)

    /** The albums with Trips open. */
    private fun tripsOpen(): AlbumsViewModel = models.albums().also {
        it.tap("Trips")
        it.shows(listOf(late, early), listOf(older))
    }

    private val AlbumsViewModel.chosen: Set<String> get() = checkNotNull(state.value.open).shown.chosen

    // The list.

    @Test
    fun theAlbumsShowByNameAndFollowWhatIsStored() {
        assertEquals(Loading.WAITS, AlbumsScreen().loading)
        val albums = models.albums()
        assertEquals(listOf(3 to late), albums.lists("Trips").albums.map { it.photos to it.newest?.id })
        photos.album("Home")
        albums.lists("Home", "Trips")
        runBlocking { photos.repository.deleteAlbum(trips) }
        albums.lists("Home")
    }

    /** In German "Ä" stands beside "A", in Swedish after "Z". */
    @Test
    fun theOrderFollowsTheLanguageOfThePhone() {
        photos.album("Zoo")
        photos.album("Ärzte")
        val languages = MutableStateFlow(Locale.GERMANY)
        val albums = models.albums(languages = languages)
        albums.lists("Ärzte", "Trips", "Zoo")
        languages.value = Locale.forLanguageTag("sv")
        albums.lists("Trips", "Zoo", "Ärzte")
    }

    @Test
    fun albumsThatCannotBeReadAreReadAgain() {
        val albums = models.albums()
        albums.lists("Trips")
        photos.database.refuseReadsOfShown("album")
        photos.database.writeTo("album")
        assertEquals(emptyList<Any>(), albums.state.await { it.loading == Loading.FAILED }.albums)
        photos.database.acceptReadsOfShown("album")
        albums.lists("Trips")
    }

    // An open album.

    @Test
    fun anAlbumOpensWithItsNameAndItsPhotosByDay() {
        val albums = models.albums()
        albums.lists("Trips")
        models.whileTheDatabaseWaits {
            albums.tap("Trips")
            assertEquals("Trips" to Loading.WAITS, albums.state.value.open?.let { it.name to it.shown.loading })
        }
        val open = albums.shows(listOf(late, early), listOf(older))
        assertEquals(listOf(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 23)), open.shown.photos.days.map { it.date })
        photos.putInto(trips, other)
        albums.shows(listOf(late, other, early), listOf(older))
        runBlocking { photos.repository.renameAlbum(trips, "Travels") }
        albums.state.await { it.open?.name == "Travels" }
        albums.close()
        assertNull(albums.state.value.open)
        albums.lists("Travels")
    }

    /** Back and the next tap can come before the first of them was looked at. */
    @Test
    fun anAlbumThatOpensAgainAtOnceIsReadAgain() {
        val albums = tripsOpen()
        repeat(20) {
            albums.close()
            albums.tap("Trips")
            albums.shows(listOf(late, early), listOf(older))
        }
    }

    @Test
    fun anAlbumThatIsDeletedCloses() {
        val albums = tripsOpen()
        runBlocking { photos.repository.deleteAlbum(trips) }
        albums.state.await { it.open == null }
        albums.lists()
    }

    @Test
    fun anOpenAlbumThatCannotBeReadIsReadAgain() {
        val albums = tripsOpen()
        albums.chooseAll()
        photos.database.refuseReadsOfShown("album")
        photos.database.writeTo("album")
        val failed = checkNotNull(albums.state.await { it.open?.shown?.loading == Loading.FAILED }.open)
        assertEquals("Trips" to emptyList<List<String>>(), failed.name to failed.ids)
        assertFalse(failed.shown.isChoosing)
        photos.database.acceptReadsOfShown("album")
        albums.shows(listOf(late, early), listOf(older))
    }

    // Choosing.

    @Test
    fun photosAreChosenAsInTheTimeline() {
        val albums = tripsOpen()
        albums.choose(older)
        albums.chooseDay(LocalDate.of(2026, 12, 24))
        assertEquals(setOf(late, early, older), albums.chosen)
        albums.choose(late)
        albums.choose(other)
        assertEquals("One that is not in the album is never chosen", setOf(early, older), albums.chosen)
        albums.chooseAll()
        assertEquals(setOf(late, early, older), albums.chosen)
        albums.endChoosing()
        assertEquals(emptySet<String>(), albums.chosen)
    }

    @Test
    fun whatLeavesTheAlbumIsChosenNoMore() {
        val albums = tripsOpen()
        albums.chooseAll()
        val removed = checkNotNull(runBlocking { photos.repository.removeFromAlbum(trips, listOf(early)) })
        albums.shows(listOf(late), listOf(older))
        assertEquals(setOf(late, older), albums.chosen)
        runBlocking { photos.repository.undo(removed) }
        albums.shows(listOf(late, early), listOf(older))
        assertEquals(setOf(late, older), albums.chosen)
    }

    @Test
    fun withNoOpenAlbumNothingIsChosen() {
        val albums = models.albums()
        albums.lists("Trips")
        albums.chooseAll()
        albums.choose(late)
        assertNull(albums.state.value.open)
        albums.tap("Trips")
        albums.choose(late)
        albums.shows(listOf(late, early), listOf(older))
    }

    // After Android stopped Photos.

    @Test
    fun theOpenAlbumIsOpenAgainAfterAStop() {
        val saved = SavedStateHandle()
        models.albums(saved).run {
            tap("Trips")
            shows(listOf(late, early), listOf(older))
            chooseAll()
        }
        val again = models.albums(SavedStateHandle(saved.keys().associateWith(saved::get)))
        assertEquals(trips, again.state.value.open?.id)
        val open = again.shows(listOf(late, early), listOf(older))
        assertEquals("Trips", open.name)
        assertFalse("What was chosen is over, as in the timeline", open.shown.isChoosing)
    }

    @Test
    fun anAlbumThatClosedStaysClosedAfterAStop() {
        val saved = SavedStateHandle()
        models.albums(saved).run {
            tap("Trips")
            shows(listOf(late, early), listOf(older))
            close()
        }
        eventually { saved.get<String>("openAlbum") == null }
        assertNull(models.albums(saved).state.value.open)
    }

    @Test
    fun anAlbumThatIsGoneAfterAStopCloses() {
        val saved = SavedStateHandle(mapOf("openAlbum" to idOf(99)))
        val albums = models.albums(saved)
        eventually { saved.get<String>("openAlbum") == null }
        assertNull(albums.state.value.open)
        albums.lists("Trips")
    }
}
