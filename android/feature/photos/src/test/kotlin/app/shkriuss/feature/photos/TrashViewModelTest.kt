package app.shkriuss.feature.photos

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The destination **Trash** (docs/apps/photos/spec.md, "Trash"). */
@RunWith(RobolectricTestRunner::class)
class TrashViewModelTest {
    private val models = TestModels()
    private val photos = models.photos
    private val message get() = models.snackbars.current

    @After
    fun close() = models.close()

    private val TrashScreen.ids: List<String> get() = squares.map { it.photo.id }

    private fun TrashViewModel.shows(vararg ids: String): TrashScreen = state.await { it.loading == Loading.DONE && it.ids == ids.toList() }

    /** Puts a photo of [size] bytes into the trash, after the ones before it, and returns its `id`. */
    private fun trashed(size: Long = 5, type: String = "image/jpeg"): String = photos.photo(size = size, type = type).also {
        photos.clock.advanceBy(1)
        photos.trash(it)
    }

    @Test
    fun theLatestComesFirstAndTheDaysLeftFollowTheTime() {
        val first = trashed()
        photos.clock.advanceBy(2 * DAY)
        val second = trashed()
        assertEquals(Loading.WAITS, TrashScreen().loading)
        val time = MutableStateFlow(timeAt(photos.clock.nowMillis))
        val trash = models.trash(time)
        trash.shows(second, first)
        fun daysLeft() = trash.state.value.squares.map { it.daysLeft }
        assertEquals(listOf(30, 28), daysLeft())
        time.value = timeAt(photos.clock.nowMillis + 27 * DAY + DAY / 2)
        eventually { daysLeft() == listOf(3, 0) }
    }

    @Test
    fun restoreBringsTheChosenBackAndEndsTheChoosing() {
        val a = trashed()
        val b = trashed()
        val c = trashed()
        val trash = models.trash()
        trash.shows(c, b, a)
        trash.choose(a)
        trash.choose(b)
        trash.choose(idOf(99))
        assertEquals(setOf(a, b), trash.state.value.chosen)
        trash.restore(trash.state.value.chosen)
        assertFalse(trash.state.value.isChoosing)
        trash.shows(c)
        assertEquals(PhotosMessage.Restored(2), message.await { it != null })
        assertEquals(setOf(a, b), photos.timeline().toSet())
    }

    @Test
    fun photosAreChosenAndLeftOut() {
        val a = trashed()
        val b = trashed()
        val trash = models.trash()
        trash.shows(b, a)
        trash.choose(a)
        trash.choose(a)
        assertFalse(trash.state.value.isChoosing)
        trash.chooseAll()
        assertEquals(setOf(a, b), trash.state.value.chosen)
        trash.endChoosing()
        assertFalse(trash.state.value.isChoosing)
    }

    /** What is erased by age while photos are chosen, and what comes into the trash. */
    @Test
    fun whatGoesAwayIsChosenNoMoreAndWhatComesIsNotChosen() {
        val a = trashed()
        val b = trashed()
        val trash = models.trash()
        trash.shows(b, a)
        trash.chooseAll()
        photos.erase(a)
        trash.shows(b)
        val c = trashed()
        trash.shows(c, b)
        assertEquals(setOf(b), trash.state.value.chosen)
    }

    @Test
    fun eraseAsksFirstAndErasesWhatItAskedAbout() {
        val picture = trashed(size = 7)
        val video = trashed(size = 3, type = "video/mp4")
        val trash = models.trash()
        trash.shows(video, picture)
        trash.chooseAll()
        trash.askErase(trash.state.value.chosen)
        assertEquals(
            EraseQuestion(setOf(picture, video), PhotosCount(pictures = 1, videos = 1, bytes = 10)),
            trash.state.await { it.erasing != null }.erasing,
        )
        trash.keep()
        assertNull(trash.state.value.erasing)
        trash.erase()
        stays { trash.state.value.squares.size == 2 }

        trash.askErase(setOf(picture, video))
        trash.state.await { it.erasing != null }
        // What comes meanwhile was not asked about.
        val late = trashed()
        trash.erase()
        assertNull("It closes at the press", trash.state.value.erasing)
        assertFalse(trash.state.value.isChoosing)
        trash.shows(late)
        // The records go first, and then the streams.
        eventually { photos.streams() == setOf(late) }
        assertNull("The photos that are gone are the answer", message.value)
    }

    @Test
    fun emptyTrashAsksAboutAllThatIsThere() {
        val a = trashed(size = 1)
        val b = trashed(size = 2)
        val trash = models.trash()
        trash.shows(b, a)
        trash.askEmpty()
        assertEquals(EraseQuestion(setOf(a, b), PhotosCount(pictures = 2, bytes = 3)), trash.state.await { it.erasing != null }.erasing)
    }

    /** The menu goes with the last photo. A late press finds nothing to ask about. */
    @Test
    fun whatIsInTheTrashNoMoreAsksNothing() {
        val a = trashed()
        val trash = models.trash()
        trash.shows(a)
        runBlocking { photos.repository.restore(listOf(a)) }
        trash.askErase(setOf(a))
        trash.shows()
        trash.askEmpty()
        stays { trash.state.value.erasing == null }
        trash.restore(setOf(a))
        stays { message.value == null }
    }

    @Test
    fun whatTheDatabaseRefusesIsSaid() {
        val a = trashed()
        val trash = models.trash()
        trash.shows(a)
        fun saidSo() {
            assertEquals(PhotosMessage.NotChanged, message.await { it != null })
            models.snackbars.gone(PhotosMessage.NotChanged)
        }
        photos.database.refuseWrites("photo")
        trash.restore(setOf(a))
        saidSo()
        trash.askErase(setOf(a))
        trash.state.await { it.erasing != null }
        trash.erase()
        saidSo()
        assertEquals(listOf(a), photos.inTrash())
        photos.database.acceptWrites("photo")
        photos.database.sql("ALTER TABLE photo RENAME TO photo_away")
        trash.askErase(setOf(a))
        saidSo()
        assertNull(trash.state.value.erasing)
        photos.database.sql("ALTER TABLE photo_away RENAME TO photo")
    }

    @Test
    fun aTrashThatCannotBeReadSaysSoAndIsReadAgain() {
        val a = trashed()
        photos.database.sql("ALTER TABLE photo RENAME TO photo_away")
        val trash = models.trash()
        trash.state.await { it.loading == Loading.FAILED }
        photos.database.sql("ALTER TABLE photo_away RENAME TO photo")
        trash.shows(a)
    }
}
