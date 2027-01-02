package app.shkriuss.feature.photos

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The section **Photos** of Settings (docs/apps/photos/spec.md, "Settings"). */
@RunWith(RobolectricTestRunner::class)
class SettingsViewModelTest {
    private val models = TestModels()
    private val photos = models.photos

    @After
    fun close() = models.close()

    @Test
    fun itCountsThePhotosTheTrashAndTheFreeRoom() {
        photos.photo(size = 7)
        photos.photo(size = 20, type = "video/mp4")
        photos.trash(photos.photo(size = 3))
        val free = AtomicLong(100)
        val settings = models.settings { free.get() }
        assertEquals(
            PhotosSetting(Loading.DONE, PhotosTotals(shown = PhotosCount(1, 1, 27), trash = PhotosCount(1, 0, 3)), free = 100),
            settings.photos.await { it.loading == Loading.DONE },
        )
        free.set(90)
        stays { settings.photos.value.free == 100L }
        settings.lookAgain()
        settings.photos.await { it.free == 90L }
        free.set(80)
        photos.photo(size = 1)
        settings.photos.await { it.free == 80L && it.totals.shown == PhotosCount(2, 1, 28) }
    }

    /** The folder of the streams is made with the first one, and Android answers 0 for what is not there. */
    @Test
    fun theFreeRoomIsKnownBeforeTheFirstPhoto() {
        val folder = File(context.noBackupFilesDir, "not/there")
        fun free(answer: (File) -> Long) = models.settings(folder, answer).photos.await { it.loading == Loading.DONE }.free
        assertEquals(5L, free { if (it == folder.parentFile) 5 else 0 })
        assertEquals("Nothing is said of it then", null, free { 0 })
    }

    @Test
    fun totalsThatCannotBeReadAreReadAgain() {
        photos.photo(size = 7)
        photos.database.sql("ALTER TABLE photo RENAME TO photo_away")
        val settings = models.settings { 1 }
        settings.photos.await { it.loading == Loading.FAILED }
        photos.database.sql("ALTER TABLE photo_away RENAME TO photo")
        assertEquals(PhotosCount(1, 0, 7), settings.photos.await { it.loading == Loading.DONE }.totals.shown)
    }
}
