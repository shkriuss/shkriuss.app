package app.shkriuss.photos

import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.photos.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The albums, as a user sees them (docs/apps/photos/spec.md, "Albums" and "TalkBack"). */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedPhotosApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosAlbumsTest : PhotosScreenTest() {
    /** Starts Photos with the albums in front. */
    private fun startWithAlbums() {
        start()
        compose.destination(R.string.photos_albums)
        compose.waitFor(title(words(R.string.photos_albums)))
        compose.waitForTheWork()
    }

    private fun openAlbum(name: String) {
        compose.tap(rowMatcher("$name, album"))
        compose.waitFor(title(name))
        compose.waitForTheWork()
    }

    private fun inTheMenu(item: Int) {
        compose.openMenu()
        compose.tap(item)
    }

    // The list.

    @Test
    fun theAlbumsStandByNameWithTheNumberOfTheirPhotos() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.video, photos.old)
        newAlbum("home", photos.today)
        newAlbum("Later")
        startWithAlbums()
        val spoken = listOf("home, album, 1 photo", "Later, album, Empty", "Trips, album, 2 photos")
        spoken.forEach { compose.waitFor(readsAs(it)) }
        val places = spoken.map { compose.row(it).fetchSemanticsNode().boundsInRoot }.map { it.top to it.left }
        assertEquals(places.sortedWith(compareBy({ it.first }, { it.second })), places)
    }

    @Test
    fun theFirstAlbumIsMade() {
        startWithAlbums()
        shows(words(R.string.photos_no_albums_yet))
        shows(words(R.string.photos_no_albums_yet_body))
        compose.tap(R.string.photos_new_album)
        compose.saveAs(" ")
        compose.waitFor(hasError("Enter a name."))
        compose.onNode(NAME).performTextReplacement("Trips")
        compose.waitForIdle()
        // The button of the keyboard is as Save.
        compose.onNode(NAME).performImeAction()
        isGone(DIALOG)
        compose.waitFor(readsAs("Trips, album, Empty"))
        openAlbum("Trips")
        shows(words(R.string.photos_album_is_empty))
    }

    @Test
    fun aTakenNameSaysSoUnderTheField() {
        newAlbum("Trips")
        startWithAlbums()
        compose.tap(R.string.photos_new_album)
        compose.saveAs("TRIPS")
        compose.waitFor(hasError("There is already an album with this name."))
        pressBackInTheWindowInFront()
        isGone(DIALOG)
        assertEquals(setOf("Trips"), storedAlbums().keys)
    }

    // An open album.

    @Test
    fun anAlbumShowsItsPhotosByDayAndBackGoesToTheList() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.video, photos.old)
        startWithAlbums()
        openAlbum("Trips")
        listOf("Thursday, December 24", "July 2, 2024").forEach { compose.waitFor(title(it)) }
        compose.waitFor(rowMatcher("Video, "))
        compose.onNode(rowMatcher("Photo, December 26")).assertDoesNotExist()
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.photos_albums)))
        openAlbum("Trips")
        compose.tap(hasContentDescription(words(DesignR.string.shk_back)))
        compose.waitFor(title(words(R.string.photos_albums)))
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.photos_photos)))
        assertFalse("Back leaves Photos", pressBack())
    }

    /** The list keeps its place behind an open album, and the album its own behind another destination. */
    @Test
    fun eachKeepsItsPlace() {
        val photos = aFewPhotos()
        (1..30).forEach { newAlbum("Album %02d".format(it)) }
        newAlbum("Z", photos.old, *(1..25).map { photo("2026-%02d-%02dT10:00".format(it % 12 + 1, it), ByteArray(10)) }.toTypedArray())
        startWithAlbums()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(rowMatcher("Z, album"))
        openAlbum("Z")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(rowMatcher("Photo, July 2, 2024"))
        compose.destination(R.string.photos_trash)
        compose.destination(R.string.photos_albums)
        compose.waitFor(title("Z"))
        compose.onNode(rowMatcher("Photo, July 2, 2024")).assertIsDisplayed()
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.photos_albums)))
        compose.onNode(rowMatcher("Z, album")).assertIsDisplayed()
    }

    @Test
    fun whatIsAddedInAnAlbumIsInTheTimelineToo() {
        newAlbum("Trips")
        startWithAlbums()
        openAlbum("Trips")
        compose.addPhotos(scenario, StorageApp.document("beach.jpg", hills(), modifiedAt = moment("2026-12-24T14:05"))) {
            compose.tap(R.string.photos_add_photos)
        }
        compose.waitForText("1 added")
        compose.waitFor(readsAs("Photo, December 24, 2026, 14:05"))
        assertEquals(mapOf("Trips" to shownPhotos()), storedAlbums())
        assertEquals(1, shownPhotos().size)

        // One that is here already goes into the album that is open.
        assertTrue(pressBack())
        compose.tap(R.string.photos_new_album)
        compose.saveAs("Home")
        openAlbum("Home")
        compose.addPhotos(scenario, StorageApp.document("beach.jpg", hills(), modifiedAt = moment("2026-12-24T14:05"))) {
            compose.tap(R.string.photos_add_photos)
        }
        compose.waitForText("1 was here already")
        compose.waitFor(readsAs("Photo, December 24, 2026, 14:05"))
        assertEquals(shownPhotos(), storedAlbums()["Home"])

        // The timeline names no album.
        compose.destination(R.string.photos_photos)
        compose.addPhotos(scenario, StorageApp.document("garden.jpg", hills(width = 300)))
        compose.waitForText("1 added")
        assertEquals(mapOf("Trips" to 1, "Home" to 1), storedAlbums().mapValues { it.value.size })
    }

    /** The first time, the dialog about the originals comes before the picker here too. */
    @Test
    fun theAlbumIsKeptOverTheDialogAboutTheOriginals() {
        newAlbum("Trips")
        startWithAlbums()
        openAlbum("Trips")
        compose.tap(R.string.photos_add_photos)
        compose.waitForText(words(R.string.photos_originals_title))
        compose.tap(R.string.photos_continue)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        compose.theOpenedScreenCloses(scenario, pickedAnswer(StorageApp.document("beach.jpg", hills())))
        compose.waitForText("1 added")
        assertEquals(1, storedAlbums()["Trips"]?.size)
    }

    @Test
    fun anAlbumIsRenamed() {
        newAlbum("Trips")
        startWithAlbums()
        openAlbum("Trips")
        inTheMenu(R.string.photos_rename)
        compose.waitFor(NAME and hasText("Trips"))
        compose.waitForIdle()
        // Its name is selected, so what is typed takes its place.
        compose.onNode(NAME).performTextInput("Travels")
        compose.tap(inTheDialog(R.string.photos_save))
        compose.waitFor(title("Travels"))
        assertEquals(setOf("Travels"), storedAlbums().keys)
    }

    @Test
    fun anAlbumIsDeletedAndItsPhotosStay() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.video, photos.old)
        startWithAlbums()
        openAlbum("Trips")
        inTheMenu(R.string.photos_delete_album)
        compose.waitForText("Delete the album “Trips”?")
        compose.waitForText("Its 2 photos stay in Photos.", substring = true)
        compose.tap(inTheDialog(R.string.photos_cancel))
        isGone(DIALOG)
        inTheMenu(R.string.photos_delete_album)
        compose.tap(inTheDialog(R.string.photos_delete))
        compose.waitFor(title(words(R.string.photos_albums)))
        shows(words(R.string.photos_no_albums_yet))
        assertEquals(6, shownPhotos().size)
    }

    // Choosing.

    @Test
    fun chosenPhotosGoIntoAnAlbum() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.video)
        start()
        compose.longPress("Video, ")
        compose.tap(rowMatcher("Photo, July 2"))
        inTheMenu(R.string.photos_add_to_album)
        compose.waitFor(inTheSheet(hasText("Add 2 to an album")))
        compose.tap(inTheSheet(hasText("Trips") and hasClickAction()))
        isGone(SHEET)
        compose.waitForText("1 added to Trips, 1 was there already")
        compose.waitFor(title(words(R.string.photos_photos)))
        assertEquals(mapOf("Trips" to listOf(photos.video, photos.old)), storedAlbums())
    }

    @Test
    fun chosenPhotosGoIntoANewAlbum() {
        val photos = aFewPhotos()
        start()
        compose.longPress("Video, ")
        inTheMenu(R.string.photos_add_to_album)
        compose.tap(inTheSheet(hasText(words(R.string.photos_new_album)) and hasClickAction()))
        compose.waitFor(NAME)
        pressBackInTheWindowInFront()
        isGone(DIALOG)
        // Nothing was added, so the choosing goes on.
        compose.waitFor(title("1 chosen"))
        inTheMenu(R.string.photos_add_to_album)
        compose.tap(inTheSheet(hasText(words(R.string.photos_new_album)) and hasClickAction()))
        compose.saveAs("Trips")
        compose.waitForText("1 added to Trips")
        compose.waitFor(title(words(R.string.photos_photos)))
        assertEquals(mapOf("Trips" to listOf(photos.video)), storedAlbums())
    }

    @Test
    fun theSheetIsLeftWithBack() {
        aFewPhotos()
        start()
        compose.longPress("Video, ")
        inTheMenu(R.string.photos_add_to_album)
        compose.waitFor(SHEET)
        pressBackInTheWindowInFront()
        isGone(SHEET)
        compose.waitFor(title("1 chosen"))
    }

    @Test
    fun chosenPhotosLeaveTheAlbumAndUndoPutsThemBack() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.video, photos.old)
        startWithAlbums()
        openAlbum("Trips")
        compose.longPress("Video, ")
        assertTrue("Back ends the choosing first", pressBack())
        compose.waitFor(title("Trips"))
        compose.longPress("Video, ")
        inTheMenu(R.string.photos_remove_from_album)
        compose.waitForText("1 removed from Trips")
        isGone(rowMatcher("Video, "))
        assertEquals(6, shownPhotos().size)
        compose.tap("Undo")
        compose.waitFor(rowMatcher("Video, "))
        assertEquals(mapOf("Trips" to listOf(photos.video, photos.old)), storedAlbums())
    }

    /** **Remove from album** is of an album alone. */
    @Test
    fun theTimelineOffersNoRemove() {
        aFewPhotos()
        start()
        compose.longPress("Video, ")
        compose.openMenu()
        compose.waitForText(words(R.string.photos_add_to_album))
        compose.onNodeWithText(words(R.string.photos_remove_from_album)).assertDoesNotExist()
    }

    @Test
    fun aPhotoOfAnAlbumGoesToTheTrashAndComesBackIntoIt() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.video, photos.old)
        startWithAlbums()
        openAlbum("Trips")
        compose.longPress("Video, ")
        compose.tap(hasContentDescription(words(R.string.photos_move_to_trash)))
        compose.waitForText("1 photo moved to the trash")
        isGone(rowMatcher("Video, "))
        compose.tap("Undo")
        compose.waitFor(rowMatcher("Video, "))
        compose.waitFor(title("Trips"))
    }

    @Test
    fun anAddThatIsRefusedSaysSoAndTheChoosingStays() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.old)
        start()
        compose.longPress("Video, ")
        inTheMenu(R.string.photos_add_to_album)
        compose.waitFor(inTheSheet(hasText("Trips")))
        refuseWritesTo("album_photo")
        compose.tap(inTheSheet(hasText("Trips") and hasClickAction()))
        compose.waitForText(words(R.string.photos_could_not_change))
        compose.waitFor(title("1 chosen"))
    }

    /** Thousands of photos take seconds to add. */
    @Test
    fun whatIsChosenWhilePhotosAreAddedStaysChosen() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.old)
        start()
        compose.longPress("Video, ")
        inTheMenu(R.string.photos_add_to_album)
        compose.waitFor(inTheSheet(hasText("Trips")))
        testApp.test.databaseWork.close()
        compose.tap(inTheSheet(hasText("Trips") and hasClickAction()))
        isGone(SHEET)
        compose.tap(rowMatcher("Photo, July 2"))
        compose.waitFor(title("2 chosen"))
        testApp.test.databaseWork.open()
        compose.waitForText("1 added to Trips")
        compose.waitForTheWork()
        compose.onNode(title("2 chosen")).assertExists()
        assertEquals(mapOf("Trips" to listOf(photos.video, photos.old)), storedAlbums())
    }

    // A turn and a stop.

    @Test
    fun aTurnKeepsWhatIsOpen() {
        val photos = aFewPhotos()
        newAlbum("Trips", photos.video)
        startWithAlbums()
        openAlbum("Trips")
        compose.longPress("Video, ")
        scenario.recreate()
        compose.waitFor(title("1 chosen"))
        assertTrue(pressBack())
        inTheMenu(R.string.photos_rename)
        compose.waitFor(NAME)
        compose.waitForIdle()
        compose.onNode(NAME).performTextInput("Travels")
        compose.waitFor(NAME and hasText("Travels"))
        compose.waitForIdle()
        scenario.recreate()
        compose.waitFor(NAME and hasText("Travels"))
        compose.onNode(NAME).performTextInput(" of 2026")
        compose.waitFor(NAME and hasText("Travels of 2026"))
    }

    /** Android stops Photos in the background. Only which album is open is kept, as its `id`, and no name. */
    @Test
    fun theOpenAlbumComesBackAfterAStop() {
        val trips = newAlbum("Trips", aFewPhotos().video)
        val kept = compose.stoppedByAndroid(
            before = {
                compose.destination(R.string.photos_albums)
                openAlbum("Trips")
            },
            after = { activity ->
                compose.waitFor(title("Trips"))
                compose.waitFor(rowMatcher("Video, "))
                compose.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
                compose.waitFor(title(words(R.string.photos_albums)))
            },
        )
        val texts = textsIn(kept)
        assertTrue("$texts", trips in texts)
        assertEquals("No name is kept", emptyList<String>(), texts.filter { it.contains("Trips") })
    }

    /** Every text in [kept], at any depth. */
    private fun textsIn(kept: Any?): List<String> = when (kept) {
        is CharSequence -> listOf(kept.toString())
        is Bundle -> kept.keySet().flatMap { @Suppress("DEPRECATION") textsIn(kept.get(it)) }
        is Map<*, *> -> kept.values.flatMap(::textsIn)
        is Iterable<*> -> kept.flatMap(::textsIn)
        is Array<*> -> kept.flatMap(::textsIn)
        else -> emptyList()
    }
}
