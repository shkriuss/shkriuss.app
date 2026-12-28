package app.shkriuss.core.photos

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.FileWritten
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.NewFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.photos.files.TestRecords
import app.shkriuss.core.testing.jpeg
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The image of a stored photo, and why there is none, with records of an
 * app in memory. The tests of Meals show the rest of it with its database
 * (`PhotoFilesTest`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoImagesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val crypto by lazy { SoftwareKeysApp(File(folder, "shk-keys"), AppName.of("test")).crypto }
    private val records by lazy { TestRecords(StreamStore(File(folder, "photos"))) }
    private val usable = MutableStateFlow(true)

    /** How many streams were opened. */
    private val reads = AtomicInteger()
    private val images by lazy {
        PhotoImages(
            StreamReader(records, crypto, usable, Dispatchers.IO) { file ->
                reads.incrementAndGet()
                file.inputStream()
            },
            Dispatchers.IO,
        )
    }

    private fun stored(content: ByteArray): NewFile = runBlocking {
        val written = NewFileWriter(records, crypto.files, usable, Mutex()).write { it.write(content) }
        (written as FileWritten.Kept).file.also(records::save)
    }

    @Test
    fun aPhotoIsDecodedToFitItsPlaceAndNeverEnlarged() = runBlocking {
        val photo = stored(jpeg(640, 480))

        val small = images.imageOf(photo.id, photo.size, 100) as PhotoImage.Shown
        val whole = images.imageOf(photo.id, photo.size, 2_000) as PhotoImage.Shown

        assertEquals(100 to 75, small.bitmap.width to small.bitmap.height)
        assertEquals(640 to 480, whole.bitmap.width to whole.bitmap.height)
    }

    /** Its bytes are as they were stored, so another try would not show it either. */
    @Test
    fun aStoredPhotoThatIsNoImageIsDamaged() = runBlocking {
        val photo = stored("not a photo".toByteArray())

        assertEquals(PhotoImage.CannotOpen(FileState.DAMAGED), images.imageOf(photo.id, photo.size, 100))
        assertNull(images.decode(photo.id, photo.size, 100))
    }

    /** A whole stream that holds more or less than its record says is not the photo of that record, also if it starts with one. */
    @Test
    fun aStreamThatHoldsAnotherLengthThanItsRecordIsDamaged() = runBlocking {
        val jpeg = jpeg()
        listOf(jpeg + 0, jpeg.dropLast(1).toByteArray()).forEach { content ->
            val photo = stored(content)

            assertEquals(PhotoImage.CannotOpen(FileState.DAMAGED), images.imageOf(photo.id, jpeg.size.toLong(), 100))
        }
    }

    /** The length comes from a record, which a backup or sync may have brought: the app must not take so much memory for it. */
    @Test
    fun aPhotoOfALengthThatNoAppStoresIsNotEvenRead() = runBlocking {
        val photo = stored(jpeg())

        listOf(0L, -1L, StoredPhoto.MOST_BYTES + 1, Long.MAX_VALUE).forEach { size ->
            assertEquals("$size bytes", PhotoImage.CannotOpen(FileState.DAMAGED), images.imageOf(photo.id, size, 100))
        }
        assertEquals("A place with no room", PhotoImage.NotNow, images.imageOf(photo.id, photo.size, 0))
        assertEquals(0, reads.get())
    }
}
