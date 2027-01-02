package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.files.FileWritten
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.NewFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.TestRecords
import app.shkriuss.core.testing.endsTheApp
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.png
import app.shkriuss.core.testing.testPreferences
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What shows of a picture that is open, and when it goes ("Showing a file without writing it out" in docs/architecture/large-files.md), with real keys. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenPicturesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val keys by lazy { SoftwareKeysApp(File(temporary.newFolder(), "shk-keys"), AppName.of("test")) }
    private val records by lazy { TestRecords() }
    private val usable = MutableStateFlow(true)
    private var openStream: (File) -> InputStream = ::FileInputStream
    private val reader by lazy { StreamReader(records, keys.crypto, usable, Dispatchers.IO) { openStream(it) } }
    private val tries by lazy { PictureTries(testPreferences()) }
    private val decoder by lazy { PicturesInTurn(tries) }
    private val pictures by lazy { pictures() }

    private fun pictures(decoder: PicturesInTurn = this.decoder, mostBytes: Long = 50_000_000) =
        OpenPictures(reader, usable, decoder, mostBytes, Dispatchers.IO)

    /** Decodes a picture once [goesOn], and says when it began and how many it decoded. */
    private inner class Slow(decoder: PicturesInTurn = this@OpenPicturesTest.decoder) {
        val goesOn = CountDownLatch(1)
        val began = CountDownLatch(1)
        val decoded = AtomicInteger()
        val pictures = OpenPictures(reader, usable, decoder, mostBytes = 1_000_000, Dispatchers.IO) { _, _ ->
            decoded.incrementAndGet()
            began.countDown()
            goesOn.await()
            createBitmap(10, 10)
        }

        fun awaitBegin() = assertTrue(began.await(30, TimeUnit.SECONDS))
    }

    private fun stored(content: ByteArray): NewFile = runBlocking {
        val written = NewFileWriter(records, keys.crypto.files, MutableStateFlow(true), Mutex()).write { it.write(content) }
        (written as FileWritten.Kept).file.also(records::save)
    }

    private fun OpenPictures.of(file: NewFile, place: IntSize = PLACE, anyway: Boolean = false) = of(file.id, file.size, place, anyway)

    /** What shows of [file] in the end. */
    private suspend fun OpenPictures.shows(file: NewFile, place: IntSize = PLACE, anyway: Boolean = false): OpenPicture =
        withTimeout(60_000) { of(file, place, anyway).filterNotNull().first() }

    private fun OpenPicture.size(): Size = (this as OpenPicture.Shown).picture.intrinsicSize

    /** What a screen draws of it. */
    private fun PictureOnScreen.drawn(): Bitmap {
        val image = ImageBitmap(intrinsicSize.width.toInt(), intrinsicSize.height.toInt())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), intrinsicSize) { draw(intrinsicSize) }
        return image.asAndroidBitmap()
    }

    /** Each thing that a flow gives while the test runs. */
    private fun CoroutineScope.seen(pictures: OpenPictures, file: NewFile): Pair<List<OpenPicture?>, Job> {
        val seen = CopyOnWriteArrayList<OpenPicture?>()
        return seen to launch(Dispatchers.IO) { pictures.of(file).collect { seen += it } }
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(30_000) { while (!condition()) delay(5) }

    @Test
    fun aPictureFitsItsPlaceAndIsNeverEnlarged() = runBlocking {
        val large = stored(jpeg(1_600, 800))
        assertEquals(Size(400f, 200f), pictures.shows(large).size())
        assertEquals(Size(200f, 100f), pictures.shows(large, IntSize(1_000, 100)).size())
        assertEquals(Size(1_600f, 800f), pictures.shows(large, IntSize(4_096, 4_096)).size())
        assertEquals(Size(60f, 50f), pictures.shows(stored(jpeg(60, 50))).size())
    }

    /** A black drawing on nothing would not be seen in the dark theme. */
    @Test
    fun whatIsTransparentIsWhite() = runBlocking {
        val (seen, screen) = seen(pictures, stored(png(20, 20, Color.argb(128, 0, 0, 0))))
        until { seen.size == 2 }
        val grey = (seen[1] as OpenPicture.Shown).picture.drawn()[10, 10]
        assertEquals(255, Color.alpha(grey))
        assertEquals(127f, Color.red(grey).toFloat(), 3f)
        screen.cancelAndJoin()
    }

    @Test
    fun aPictureWithTooManyBytesOrPixelsIsTooLarge() = runBlocking {
        val file = stored(jpeg())
        assertEquals(OpenPicture.TooLarge, pictures(mostBytes = file.size - 1).shows(file))
        assertTrue(pictures(mostBytes = file.size).shows(file) is OpenPicture.Shown)
        assertEquals(OpenPicture.TooLarge, pictures.shows(stored(pngThatSays(21_000, 10_001))))
    }

    @Test
    fun whatAndroidCannotDecodeDoesNotShow() = runBlocking {
        for (content in listOf("not a picture".toByteArray(), ByteArray(0), jpeg().copyOf(100))) {
            assertEquals(OpenPicture.CannotShow, pictures.shows(stored(content)))
        }
        assertEquals("Nothing is left of them", emptyMap<String, Any>(), testPreferences().all)
    }

    /** That says nothing against the file. */
    @Test
    fun aReadThatFailsForAMomentDoesNotShow() = runBlocking {
        val file = stored(jpeg())
        openStream = { throw IOException("The storage failed") }
        assertEquals(OpenPicture.CannotShow, pictures.shows(file))
        openStream = ::FileInputStream
        records.isRefusing = true
        assertEquals(OpenPicture.CannotShow, pictures.shows(file))
        records.isRefusing = false
        assertTrue(pictures.shows(file) is OpenPicture.Shown)
    }

    @Test
    fun aFileThatDoesNotOpenOrIsDamagedSaysSo() = runBlocking {
        val damaged = stored(jpeg())
        val stream = records.store.stream(damaged.id)
        stream.writeBytes(stream.readBytes().also { it[it.size - 1]++ })
        assertEquals(OpenPicture.NotOpened(isFoundDamaged = true), pictures.shows(damaged))

        val noKey = stored(jpeg())
        records.saved[noKey.id] = records.saved.getValue(noKey.id).also { it[it.size - 1]++ }
        assertEquals(OpenPicture.NotOpened(isFoundDamaged = false), pictures.shows(noKey))

        // Its record says another length.
        val other = stored(jpeg())
        assertEquals(OpenPicture.NotOpened(isFoundDamaged = true), withTimeout(60_000) { pictures.of(other.id, other.size + 1, PLACE).filterNotNull().first() })
    }

    /** "Everything decoded is dropped when the file closes, when the app leaves the screen and when it locks." */
    @Test
    fun aPictureIsDroppedWhenTheAppLeavesAndIsThereAgainWhenItIsBack() = runBlocking {
        val (seen, screen) = seen(pictures, stored(png(20, 20, Color.RED)))
        until { seen.size == 2 }
        val first = (seen[1] as OpenPicture.Shown).picture
        assertEquals(Color.RED, first.drawn()[10, 10])

        usable.value = false
        until { seen.size == 3 }
        assertEquals("It draws nothing any more", 0, first.drawn()[10, 10])
        usable.value = true
        until { seen.lastOrNull() is OpenPicture.Shown }
        val second = (seen.last() as OpenPicture.Shown).picture
        assertEquals(Color.RED, second.drawn()[10, 10])

        screen.cancelAndJoin()
        assertEquals("The file was closed", 0, second.drawn()[10, 10])
        assertTrue("Nothing showed in between", seen.filterIsInstance<OpenPicture.Shown>().size == 2)
    }

    @Test
    fun nothingIsReadWhileTheAppIsLockedOrThePlaceHasNoSize() = runBlocking {
        val file = stored(jpeg())
        openStream = { throw AssertionError("It is not read") }
        assertEquals(null, pictures.of(file, IntSize.Zero).first())
        usable.value = false
        val (seen, screen) = seen(pictures, file)
        until { seen.isNotEmpty() }
        delay(200)
        assertEquals(listOf<OpenPicture?>(null), seen)
        screen.cancelAndJoin()
    }

    /** A picture can be made so that Android decodes it for hours. */
    @Test
    fun aPictureThatTakesTooLongDoesNotShowAndKeepsNoOtherWaiting() = runBlocking {
        // The limit counts for the good picture too, and its number is flushed to the disk twice meanwhile.
        val hasty = PicturesInTurn(tries, mostMillis = 3_000, mostMillisLeftBehind = 300)
        val slow = Slow(hasty)
        val file = stored(jpeg())
        assertEquals(OpenPicture.CannotShow, slow.pictures.shows(file))
        assertEquals("It still works, so it counts", mapOf("picture-${file.id}" to 1), testPreferences().all)
        assertEquals("A second tap does not decode it twice", OpenPicture.CannotShow, slow.pictures.shows(file))
        assertTrue(pictures(hasty).shows(stored(jpeg())) is OpenPicture.Shown)

        slow.goesOn.countDown()
        until { testPreferences().all.isEmpty() }
    }

    /** Nothing ends a decoder, and some large photos at once fill the memory: a swipe must not leave one of each photo behind. */
    @Test
    fun aSwipePastManyPicturesDecodesOneAtATime() = runBlocking {
        val patient = PicturesInTurn(tries, mostMillisLeftBehind = 60_000)
        val slow = Slow(patient)
        repeat(4) {
            val (_, screen) = seen(slow.pictures, stored(jpeg()))
            slow.awaitBegin()
            delay(200)
            withTimeout(20_000) { screen.cancelAndJoin() }
        }
        val last = stored(jpeg())
        val stays = async(Dispatchers.IO) { pictures(patient).shows(last) }
        delay(300)
        assertFalse(stays.isCompleted)
        assertEquals(1, slow.decoded.get())
        slow.goesOn.countDown()
        assertTrue(stays.await() is OpenPicture.Shown)
        assertEquals("What closed while it waited was never decoded", 1, slow.decoded.get())
    }

    /** Photos opens the neighbours of a photo too. */
    @Test
    fun aPictureThatHangsAndOpensAgainKeepsNoOtherWaiting() = runBlocking {
        val decoder = PicturesInTurn(tries, mostMillis = 60_000, mostMillisLeftBehind = 300)
        val slow = Slow(decoder)
        val hangs = stored(jpeg())
        val (_, screen) = seen(slow.pictures, hangs)
        slow.awaitBegin()
        screen.cancelAndJoin()
        val (seen, again) = seen(slow.pictures, hangs)
        delay(300)
        val other = stored(jpeg())
        assertTrue(withTimeout(30_000) { pictures(decoder).shows(other) } is OpenPicture.Shown)
        assertEquals("It still waits", listOf<OpenPicture?>(null), seen)
        slow.goesOn.countDown()
        until { seen.size == 2 }
        again.cancelAndJoin()
    }

    /** A tap on another file and back, a lock and an unlock, or a window of another size. */
    @Test
    fun aPictureThatOpensAgainWhileItsDecoderStillWorksShows() = opensAgainWhileItsDecoderStillWorks(ends = 0)

    /** While it is decoded, it counts as one that ended the app a second time. */
    @Test
    fun aPictureThatEndedTheAppOnceAndOpensAgainShowsToo() = opensAgainWhileItsDecoderStillWorks(ends = 1)

    private fun opensAgainWhileItsDecoderStillWorks(ends: Int) = runBlocking {
        val slow = Slow()
        val file = stored(jpeg())
        endsTheApp(file.id, times = ends)
        val (_, screen) = seen(slow.pictures, file)
        slow.awaitBegin()
        screen.cancelAndJoin()
        val (seen, again) = seen(slow.pictures, file)
        delay(300)
        assertEquals("It waits", listOf<OpenPicture?>(null), seen)
        slow.goesOn.countDown()
        until { seen.size == 2 }
        assertTrue(seen[1] is OpenPicture.Shown)
        again.cancelAndJoin()
    }

    /** Two large ones in memory at once could end the app. */
    @Test
    fun aPictureWaitsForTheThumbnailOfAnother() = runBlocking {
        val goesOn = CountDownLatch(1)
        val began = CountDownLatch(1)
        val look = ThumbnailLook(320, isSquare = false, mostBytesOfAPicture = 1_000_000)
        val thumbnails = Thumbnails(reader, records.store, keys.crypto.files, usable, look, decoder, Dispatchers.IO) { bytes, asked ->
            began.countDown()
            goesOn.await()
            ThumbnailMaker.ofPicture(bytes, asked)
        }
        val row = stored(jpeg())
        val thumbnail = async(Dispatchers.IO) { thumbnails.of(row.id, row.size, "image/jpeg", 100) }
        assertTrue(began.await(30, TimeUnit.SECONDS))
        val opened = stored(jpeg())
        val open = async(Dispatchers.IO) { pictures.shows(opened) }
        delay(500)
        assertFalse(open.isCompleted)
        goesOn.countDown()
        assertTrue(open.await() is OpenPicture.Shown)
        assertEquals(100, thumbnail.await()?.width)
    }

    @Test
    fun aPictureThatEndedTheAppTwiceOpensOnlyIfTheUserAsks() = runBlocking {
        val file = stored(jpeg())
        endsTheApp(file.id, times = 1)
        assertTrue(pictures.shows(file) is OpenPicture.Shown)
        endsTheApp(file.id, times = 2)
        assertEquals(OpenPicture.ClosedTheApp, pictures.shows(file))
        assertEquals("It stays so", OpenPicture.ClosedTheApp, pictures.shows(file))
        assertTrue(pictures.shows(file, anyway = true) is OpenPicture.Shown)
        assertTrue("It did not end the app", pictures.shows(file) is OpenPicture.Shown)
    }

    private companion object {
        val PLACE = IntSize(400, 300)

        /** A PNG with no pixels in it that says that it has [width] by [height]. */
        fun pngThatSays(width: Int, height: Int): ByteArray {
            val png = ByteBuffer.wrap(png(1, 1, Color.RED))
            png.putInt(16, width).putInt(20, height)
            // The header says its own check sum.
            png.putInt(29, CRC32().apply { update(png.array(), 12, 17) }.value.toInt())
            return png.array()
        }
    }
}
