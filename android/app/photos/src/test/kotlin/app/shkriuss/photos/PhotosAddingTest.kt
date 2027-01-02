package app.shkriuss.photos

import android.app.Activity
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.photos.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How photos and videos come in, as a user sees it (docs/apps/photos/spec.md, "Adding photos and videos" and "The line of adding"). */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedPhotosApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosAddingTest : PhotosScreenTest() {
    private val services get() = testApp.test.services

    private val originals = hasText(words(R.string.photos_originals_title))

    private fun keepsTheScreenOn(): Boolean {
        fun View.keeps(): Boolean = keepScreenOn || (this is ViewGroup && (0 until childCount).any { getChildAt(it).keeps() })
        var keeps = false
        scenario.onActivity { keeps = it.window.decorView.keeps() }
        return keeps
    }

    /** Two photos, of which the second comes half until the test lets it go on. */
    private fun addOneAndAHalf() {
        val film = HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held)
        services.adds.add(FilesPicked(listOf(HeldFile("beach.jpg", size = 1_000), film)), null)
    }

    /** Only **Continue** counts as shown. */
    @Test
    fun theFirstTimePhotosSaysThatTheOriginalStays() {
        start()
        compose.waitForText(words(R.string.photos_no_photos_yet_body))
        compose.pressAdd()
        compose.waitFor(originals)
        assertNull("The picker waits", scenario.openedForResult())
        pressBackInTheWindowInFront()
        isGone(originals)
        compose.pressAdd()
        compose.waitFor(originals)
        compose.tap(R.string.photos_continue)
        isGone(originals)
        val asked = compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        assertEquals(listOf("image/*", "video/*"), asked.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList())
        assertTrue(asked.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        compose.theOpenedScreenCloses(scenario)
        compose.waitForTheWork()
        assertEquals("The picker was left", emptyList<String>(), shownPhotos())

        compose.pressAdd()
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        compose.onNode(originals).assertDoesNotExist()
    }

    @Test
    fun whatIsPickedShowsInTheTimeline() {
        start()
        compose.addPhotos(
            scenario,
            StorageApp.document("beach.jpg", hills(), modifiedAt = moment("2026-12-24T14:05")),
            StorageApp.document("garden.jpg", hills(width = 300), modifiedAt = moment("2026-12-25T10:00")),
        )
        compose.waitForText("2 added")
        compose.waitFor(readsAs("Photo, December 24, 2026, 14:05"))
        compose.waitFor(readsAs("Photo, December 25, 2026, 10:00"))
        compose.onNode(hasText(words(R.string.photos_close))).assertDoesNotExist()
    }

    /** The same photo again is skipped, and the snackbar says so. */
    @Test
    fun aPhotoThatIsHereAlreadyIsNotAddedTwice() {
        start()
        val beach = StorageApp.document("beach.jpg", hills(), modifiedAt = moment("2026-12-24T14:05"))
        compose.addPhotos(scenario, beach)
        compose.waitForText("1 added")
        compose.addPhotos(scenario, beach, StorageApp.document("garden.jpg", hills(width = 300)))
        compose.waitForText("1 added, 1 was here already")
        assertEquals(2, shownPhotos().size)
        compose.addPhotos(scenario, beach)
        compose.waitForText("1 was here already")
        assertEquals(2, shownPhotos().size)
    }

    /** Android can stop Photos behind its picker. The answer then comes to a new Photos. */
    @Test
    fun theAnswerOfThePickerComesAfterAStop() {
        services.phone.keepOriginalsShown()
        var request = 0
        compose.stoppedByAndroid(
            before = { activity ->
                compose.pressAdd()
                compose.waitUntil(WAIT_MILLIS) { shadowOf(activity).peekNextStartedActivityForResult() != null }
                request = shadowOf(activity).nextStartedActivityForResult.requestCode
            },
            after = { activity ->
                val answer = pickedAnswer(StorageApp.document("beach.jpg", hills(), modifiedAt = moment("2026-12-24T14:05")))
                compose.runOnUiThread { assertTrue(activity.activityResultRegistry.dispatchResult(request, Activity.RESULT_OK, answer)) }
                compose.waitFor(rowMatcher("Photo, December 24"))
            },
        )
        assertEquals(1, shownPhotos().size)
    }

    @Test
    fun stopEndsTheAddingAndCloseTheLine() {
        start()
        addOneAndAHalf()
        compose.waitForText("Adding 2 of 2")
        compose.waitFor(hasText("Film.mp4"))
        compose.waitUntil(WAIT_MILLIS) { (services.adds.state.value?.now?.written ?: 0) >= 3_000 }
        compose.waitFor(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "50%"))
        assertTrue("Android must not stop it in the middle", keepsTheScreenOn())
        compose.tap(R.string.photos_stop)
        held.countDown()
        compose.waitForText("Stopped. 1 of 2 was added.")
        compose.waitUntil(WAIT_MILLIS) { !keepsTheScreenOn() }
        compose.tap(R.string.photos_close)
        isGone(hasText("Stopped. 1 of 2 was added."))
        assertEquals(1, shownPhotos().size)
    }

    @Test
    fun showSaysFirstWhatIsHereAndThenWhyTheRestIsNot() {
        start()
        compose.addPhotos(
            scenario,
            StorageApp.document("Wedding.mp4", type = "video/mp4", size = 7_000_000_000),
            StorageApp.document("beach.jpg", hills()),
            StorageApp.document("garden.jpg", hills(), size = 6_000_000),
            StorageApp.document("notes.txt", ByteArray(5), type = "text/plain"),
        )
        compose.waitForText("3 were not added")
        compose.tap(R.string.photos_show)
        fun inTheList(text: String) = hasText(text, substring = true) and hasAnyAncestor(DIALOG)
        listOf("1 added", "Larger than 4 GB.", "It came incomplete. Try again.", "Not a photo or a video.").forEach { compose.waitFor(inTheList(it)) }
        scenario.recreate()
        compose.waitFor(inTheList("Wedding.mp4"))
        compose.tap(inTheDialog(R.string.photos_ok))
        isGone(DIALOG)
        compose.tap(R.string.photos_close)
        isGone(hasText("3 were not added"))
        assertEquals(1, shownPhotos().size)
    }

    /** Photos keeps 500 MB of the phone free. */
    @Test
    fun aPhotoThatWouldFillThePhoneIsNotAdded() {
        testApp.test.free = 500_000_000
        start()
        compose.addPhotos(scenario, StorageApp.document("beach.jpg", hills()))
        compose.tap(R.string.photos_show)
        compose.waitForText("Not enough room. Photos keeps 500 MB of the phone free.", substring = true)
        assertEquals(emptyList<String>(), shownPhotos())
    }

    /** It goes on while the user looks at something else. */
    @Test
    fun theAddingGoesOnInAnotherDestination() {
        start()
        addOneAndAHalf()
        compose.waitForText("Adding 2 of 2")
        compose.destination(R.string.photos_settings)
        assertTrue(keepsTheScreenOn())
        held.countDown()
        compose.waitForText("2 added")
        compose.waitForText("1 photo and 1 video, 7 kB")
    }

    /** In a low window the line goes up with the photos, and comes into sight at the top of the grid. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysTheLineIsInTheGrid() {
        aFewPhotos()
        start()
        addOneAndAHalf()
        compose.waitForText("Adding 2 of 2")
        compose.onNode(hasText("Adding 2 of 2")).assertIsDisplayed()
        compose.onNode(hasText("Adding 2 of 2") and hasAnyAncestor(hasScrollToNodeAction())).assertExists()
    }

    /** Nobody would see or hear it at the top of a grid that is scrolled down, and there is no snackbar for it. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysWhatWasNotAddedShowsWhereverThePhotosAre() {
        repeat(40) { photo("2026-10-%02dT10:00".format(1 + it % 28), ByteArray(100 + it)) }
        start()
        val last = hasContentDescription("Photo, October 1, 2026", substring = true)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(last)
        compose.waitForTheWork()
        compose.addPhotos(scenario, StorageApp.document("garden.jpg", hills(), size = 6_000_000))
        shows("1 was not added")
        compose.onNode(hasText(words(R.string.photos_show))).assertIsDisplayed()
        compose.tap(R.string.photos_close)
        isGone(hasText("1 was not added"))
        compose.onAllNodes(last).onFirst().assertIsDisplayed()
    }

    /** As above: a stop by Android is told at the start, when Android can bring the photos back scrolled down. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAStopIsToldAboveThePhotos() {
        aFewPhotos()
        services.phone.keepAdding(300)
        services.start()
        start()
        val words = hasText("Photos stopped while it added 300 photos and videos.", substring = true)
        compose.waitFor(words)
        compose.onNode(words and hasAnyAncestor(hasScrollToNodeAction())).assertDoesNotExist()
        addOneAndAHalf()
        compose.waitForText("Adding 2 of 2")
        compose.onNode(words).assertIsDisplayed()
    }

    @Test
    fun photosSaysThatItStoppedWhileItAddedPhotos() {
        services.phone.keepAdding(300)
        services.start()
        start()
        compose.waitForText("Photos stopped while it added 300 photos and videos.", substring = true)
        compose.tap(R.string.photos_close)
        isGone(hasText("Photos stopped while it added", substring = true))
    }

    /** A phone without a picker: nothing happens, and the next press asks again. */
    @Test
    fun withoutAnAppForFilesNothingHappens() {
        services.phone.keepOriginalsShown()
        start()
        val phone = shadowOf(RuntimeEnvironment.getApplication())
        phone.checkActivities(true)
        compose.pressAdd()
        compose.waitForIdle()
        phone.checkActivities(false)
        compose.pressAdd()
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
    }
}
