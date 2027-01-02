package app.shkriuss.feature.photos

import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.writeTo
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The destination **Photos** (docs/apps/photos/spec.md, "Photos, the timeline"). */
@RunWith(RobolectricTestRunner::class)
class TimelineViewModelTest {
    private val models = TestModels()
    private val photos = models.photos

    private val christmas = LocalDate.of(2026, 12, 24)
    private val dayBefore = LocalDate.of(2026, 12, 23)

    /** Two photos of 24 December, the latest first, and one of the day before. */
    private val late = photos.photo(clockTime("2026-12-24T20:00"))
    private val early = photos.photo(clockTime("2026-12-24T08:00"))
    private val older = photos.photo(clockTime("2026-12-23T12:00"))

    @After
    fun close() = models.close()

    private val PhotosShown.ids: List<List<String>> get() = photos.days.map { day -> day.photos.map { it.id } }

    private fun shown(): TimelineViewModel = models.timeline().also { it.shows(listOf(late, early), listOf(older)) }

    private fun TimelineViewModel.shows(vararg days: List<String>): PhotosShown = state.await { it.loading == Loading.DONE && it.ids == days.toList() }

    private val TimelineViewModel.chosen: Set<String> get() = state.value.chosen

    @Test
    fun thePhotosShowUnderTheirDaysAndFollowWhatIsStored() {
        assertEquals(Loading.WAITS, PhotosShown().loading)
        val timeline = shown()
        assertEquals(listOf(christmas, dayBefore), timeline.state.value.photos.days.map { it.date })
        photos.trash(older)
        timeline.shows(listOf(late, early))
        photos.trash(late, early)
        timeline.shows()
    }

    @Test
    fun aPhotoIsChosenAndLeftOut() {
        val timeline = shown()
        timeline.choose(late)
        timeline.choose(older)
        assertEquals(setOf(late, older), timeline.chosen)
        timeline.choose(late)
        assertEquals(setOf(older), timeline.chosen)
        timeline.choose(older)
        assertFalse(timeline.state.value.isChoosing)
        timeline.choose(idOf(99))
        assertFalse("It went away under the finger", timeline.state.value.isChoosing)
    }

    @Test
    fun theCheckOfADayChoosesAllOfItOrLeavesAllOut() {
        val timeline = shown()
        timeline.choose(older)
        timeline.choose(early)
        val day = timeline.state.value.photos.days.first()
        assertFalse("One of two", timeline.state.value.isChosen(day))
        timeline.chooseDay(christmas)
        assertEquals(setOf(late, early, older), timeline.chosen)
        assertTrue(timeline.state.value.isChosen(day))
        timeline.chooseDay(christmas)
        assertEquals(setOf(older), timeline.chosen)
        timeline.chooseDay(LocalDate.of(2020, 1, 1))
        assertEquals(setOf(older), timeline.chosen)
        timeline.chooseDay(dayBefore)
        assertFalse(timeline.state.value.isChoosing)
    }

    @Test
    fun chooseAllAndCancel() {
        val timeline = shown()
        timeline.chooseAll()
        assertEquals(setOf(late, early, older), timeline.chosen)
        timeline.endChoosing()
        assertFalse(timeline.state.value.isChoosing)
    }

    /** A write of thousands of photos takes seconds, and the user can choose others meanwhile. */
    @Test
    fun whatWasDoneEndsOnlyItsOwnChoosing() {
        val timeline = shown()
        timeline.choose(late)
        val done = timeline.chosen
        timeline.choose(early)
        timeline.endChoosingAfter(done)
        assertEquals(setOf(late, early), timeline.chosen)
        timeline.choose(early)
        timeline.endChoosingAfter(done)
        assertFalse(timeline.state.value.isChoosing)
    }

    /** What is trashed from elsewhere, such as an open photo, and comes back with its Undo. */
    @Test
    fun whatGoesAwayIsChosenNoMoreAndNewPhotosAreNotChosen() {
        val timeline = shown()
        timeline.chooseAll()
        val trashed = photos.trash(early)
        timeline.shows(listOf(late), listOf(older))
        assertEquals(setOf(late, older), timeline.chosen)
        runBlocking { photos.repository.undo(trashed) }
        timeline.shows(listOf(late, early), listOf(older))
        assertEquals(setOf(late, older), timeline.chosen)
    }

    @Test
    fun photosThatCannotBeReadAreReadAgain() {
        val timeline = shown()
        timeline.chooseAll()
        photos.database.refuseReadsOfShown("photo")
        photos.database.writeTo("photo")
        val failed = timeline.state.await { it.loading == Loading.FAILED }
        assertEquals(emptyList<List<String>>(), failed.ids)
        assertFalse(failed.isChoosing)
        photos.database.acceptReadsOfShown("photo")
        timeline.shows(listOf(late, early), listOf(older))
    }
}
