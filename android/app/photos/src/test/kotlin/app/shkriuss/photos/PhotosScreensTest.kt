package app.shkriuss.photos

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.data.PhotoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The timeline, as a user sees it (docs/apps/photos/spec.md, "Photos, the timeline" and "TalkBack"). */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedPhotosApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosScreensTest : PhotosScreenTest() {
    private val database get() = testApp.test.database

    private fun assertNo(matcher: SemanticsMatcher) = compose.onNode(matcher).assertDoesNotExist()

    // The grid.

    @Test
    fun thePhotosStandUnderTheirDaysTheLatestFirst() {
        aFewPhotos()
        start()
        listOf("Today", "Thursday, December 24").forEach { compose.waitFor(title(it)) }
        val spoken = listOf(
            "Photo, December 26, 2026, 09:12",
            "Video, December 24, 2026, 18:40",
            "Photo, December 24, 2026, 14:05",
            "Photo, December 24, 2026, 11:30",
            "Photo, December 24, 2026, 08:00",
            "Photo, July 2, 2024, 15:00",
        )
        spoken.forEach { compose.waitFor(readsAs(it)) }
        val places = spoken.map { compose.row(it).fetchSemanticsNode().boundsInRoot }.map { it.top to it.left }
        assertEquals(places.sortedWith(compareBy({ it.first }, { it.second })), places)
        compose.waitFor(title("July 2, 2024"))
    }

    @Test
    fun aPhotoThatCannotBeOpenedSaysWhyUntilItCan() {
        val photos = aFewPhotos()
        start()
        scenario.moveToState(Lifecycle.State.CREATED)
        removeTheStreamOf(photos.today)
        cutTheStreamOf(photos.old)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor(readsAs("Photo, December 26, 2026, 09:12, Not on this phone"))
        compose.waitFor(readsAs("Photo, July 2, 2024, 15:00, This photo is damaged"))
        // It can still be moved to the trash.
        compose.actionOf("Photo, December 26", R.string.photos_move_to_trash)
        compose.waitForText("1 photo moved to the trash")
    }

    @Test
    fun aTimelineThatCannotBeReadSaysSoAndIsReadAgain() {
        aFewPhotos()
        start()
        database.refuseReadsOfShown(PhotoEntity.TABLE)
        database.writeTo(PhotoEntity.TABLE)
        compose.waitForText(words(R.string.photos_could_not_open))
        assertNo(hasContentDescription(words(DesignR.string.shk_more_options)))
        database.acceptReadsOfShown(PhotoEntity.TABLE)
        compose.waitFor(rowMatcher("Photo, December 26"))
    }

    /** A photo that comes in above does not push the grid down. */
    @Test
    fun aNewPhotoShowsAtTheTop() {
        aFewPhotos()
        start()
        photo("2026-12-26T11:59")
        compose.waitFor(readsAs("Photo, December 26, 2026, 11:59"))
        compose.onNode(title("Today")).assertIsDisplayed()
    }

    // Choosing.

    @Test
    fun severalPhotosAreChosenAndGoToTheTrashTogether() {
        aFewPhotos()
        start()
        compose.longPress("Photo, December 26")
        compose.waitFor(title("1 chosen"))
        // Nothing may change under the choosing.
        assertNo(hasText(words(R.string.photos_add)))
        compose.waitFor(rowMatcher("Photo, December 26") and isChosen(true))
        compose.waitFor(rowMatcher("Video, ") and isChosen(false))
        compose.tap(rowMatcher("Video, "))
        compose.waitFor(title("2 chosen"))
        compose.tap(rowMatcher("Photo, December 26"))
        compose.waitFor(title("1 chosen"))
        compose.tap(rowMatcher("Photo, July 2"))
        compose.tap(hasContentDescription(words(R.string.photos_move_to_trash)))
        compose.waitForText("2 photos moved to the trash")
        isGone(rowMatcher("Video, "))
        isGone(rowMatcher("Photo, July 2"))
        compose.waitFor(title(words(R.string.photos_photos)))
        compose.tap("Undo")
        compose.waitFor(rowMatcher("Video, "))
        compose.waitFor(rowMatcher("Photo, July 2"))
    }

    /** The check of a day is there only while photos are chosen, and TalkBack reads it beside the heading. */
    @Test
    fun aWholeDayIsChosenAtItsHeading() {
        aFewPhotos()
        start()
        assertNo(readsAs("All of December 24"))
        compose.longPress("Photo, December 24, 2026, 08:00")
        compose.waitFor(readsAs("All of December 24") and isChosen(false))
        compose.waitFor(readsAs("All of July 2, 2024") and isChosen(false))
        compose.tap(readsAs("All of December 24"))
        compose.waitFor(title("4 chosen"))
        compose.waitFor(readsAs("All of December 24") and isChosen(true))
        compose.waitFor(rowMatcher("Video, ") and isChosen(true))
        compose.tap(readsAs("All of December 24"))
        compose.waitFor(title(words(R.string.photos_photos)))
    }

    @Test
    fun chooseAllCancelAndBack() {
        aFewPhotos()
        start()
        compose.longPress("Video, ")
        compose.openMenu()
        assertNo(hasText(words(R.string.photos_go_to_a_date)))
        compose.tap(R.string.photos_choose_all)
        compose.waitFor(title("6 chosen"))
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.photos_photos)))
        compose.longPress("Video, ")
        compose.tap(hasContentDescription(words(DesignR.string.shk_cancel)))
        compose.waitFor(title(words(R.string.photos_photos)))
        assertFalse("Back leaves Photos", pressBack())
    }

    @Test
    fun talkBackOffersWhatALongPressDoes() {
        aFewPhotos()
        start()
        assertEquals(listOf(words(DesignR.string.shk_choose), "Move to trash"), compose.actionsOf("Video, ").map { it.label })
        compose.actionOf("Video, ", DesignR.string.shk_choose)
        compose.waitFor(title("1 chosen"))
    }

    // Go to a date.

    /** Enough days that the grid has to scroll: the first six days of each month of 2026 to October, and those of [aFewPhotos]. */
    private fun manyDays() {
        aFewPhotos()
        (1..10).forEach { month -> (1..6).forEach { day -> photo("2026-%02d-%02dT10:00".format(month, day), ByteArray(10)) } }
    }

    private fun goTo(day: String) {
        compose.openMenu()
        compose.tap(R.string.photos_go_to_a_date)
        compose.tap(hasText(day, substring = true))
        compose.tap(DesignR.string.shk_ok)
        isGone(DIALOG)
    }

    /** Within the phone's month that shows first, and then within the month of the day at the top. */
    @Test
    fun goToADateShowsThatDayOrTheNextOlderOne() {
        manyDays()
        start()
        compose.openMenu()
        compose.tap(R.string.photos_go_to_a_date)
        compose.waitFor(hasText("December 2026", substring = true))
        pressBackInTheWindowInFront()
        isGone(DIALOG)

        goTo("December 20, 2026")
        compose.waitUntil(WAIT_MILLIS) { topDay() == "Tuesday, October 6" }
        goTo("October 3, 2026")
        compose.waitUntil(WAIT_MILLIS) { topDay() == "Saturday, October 3" }
        // The day that shows is the one it opens on, also in the middle of the timeline.
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(title("Monday, April 6"))
        compose.openMenu()
        compose.tap(R.string.photos_go_to_a_date)
        compose.waitFor(hasText(" 2026", substring = true))
    }

    /** The heading that stands the highest. */
    private fun topDay(): String? {
        val bar = compose.onNode(title(words(R.string.photos_photos))).fetchSemanticsNode().boundsInRoot.bottom
        return compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
            .filter { it.boundsInRoot.top >= bar }
            .minByOrNull { it.boundsInRoot.top }
            ?.config?.get(SemanticsProperties.Text)?.single()?.text
    }

    // The destinations, a turn and a stop.

    @Test
    fun anotherDestinationEndsTheUndo() {
        aFewPhotos()
        start()
        compose.actionOf("Video, ", R.string.photos_move_to_trash)
        compose.waitFor(hasText("Undo"))
        compose.destination(R.string.photos_photos)
        compose.onNode(hasText("Undo")).assertExists()
        compose.destination(R.string.photos_trash)
        isGone(hasText("Undo"))
        compose.waitFor(rowMatcher("Video, "))
        assertNull(testApp.test.services.snackbars.current.value)
    }

    @Test
    fun backFromAnotherDestinationGoesToTheTimelineWhereItWas() {
        manyDays()
        start()
        goTo("December 20, 2026")
        compose.waitUntil(WAIT_MILLIS) { topDay() == "Tuesday, October 6" }
        compose.destination(R.string.photos_settings)
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.photos_photos)))
        compose.waitForTheWork()
        assertEquals("Tuesday, October 6", topDay())
    }

    @Test
    fun aTurnKeepsWhatIsChosen() {
        aFewPhotos()
        start()
        compose.longPress("Video, ")
        scenario.recreate()
        compose.waitFor(title("1 chosen"))
        compose.waitFor(rowMatcher("Video, ") and isChosen(true))
    }

    /** What was chosen is over then, as in Drive, and the destination stays. */
    @Test
    fun afterAStopTheDestinationShowsAgain() {
        aFewPhotos()
        compose.stoppedByAndroid(
            before = {
                compose.longPress("Video, ")
                compose.waitFor(title("1 chosen"))
                compose.destination(R.string.photos_trash)
            },
            after = {
                compose.waitFor(title(words(R.string.photos_trash)))
                compose.destination(R.string.photos_photos)
                compose.waitFor(title(words(R.string.photos_photos)))
            },
        )
    }

    /** Midnight passes, or the phone moves to another zone, while Photos is away. */
    @Test
    fun theDaysFollowTheDateOfThePhone() {
        aFewPhotos()
        start()
        compose.waitFor(title("Today"))
        scenario.moveToState(Lifecycle.State.CREATED)
        testApp.test.clock.advanceBy(24L * 60 * 60 * 1_000)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor(title("Yesterday"))
        isGone(title("Today"))
    }
}
