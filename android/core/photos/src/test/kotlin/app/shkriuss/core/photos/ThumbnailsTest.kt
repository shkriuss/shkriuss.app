package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaDataSource
import android.os.CancellationSignal
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.files.FileWritten
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.NewFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.TestRecords
import app.shkriuss.core.photos.files.read
import app.shkriuss.core.testing.endsTheApp
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.png
import app.shkriuss.core.testing.testPreferences
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * What a thumbnail shows, when it is made, and what follows when it cannot
 * be ("Thumbnails" in docs/architecture/large-files.md), with real keys.
 * Unit tests have no media service, so each video here is one that the test
 * answers for. `ThumbnailsOnAndroidTest` has a real one.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThumbnailsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val keys by lazy { SoftwareKeysApp(File(temporary.newFolder(), "shk-keys"), AppName.of("test")) }
    private val records by lazy { TestRecords() }
    private val usable = MutableStateFlow(true)
    private val reader by lazy { StreamReader(records, keys.crypto, usable, Dispatchers.IO) }

    /** How often a video was asked for its first image. */
    private val asked = AtomicInteger()

    /** What Android answers about a video. */
    @Volatile
    private var image: (MediaDataSource) -> Bitmap? = { createBitmap(640, 480) }

    private fun thumbnails(
        look: ThumbnailLook = WHOLE,
        mostMillis: Long = 60_000,
        fileKeysUsable: Flow<Boolean> = usable,
        decoder: PicturesInTurn = PicturesInTurn(tries, mostMillis),
        ofPicture: (ByteArray, ThumbnailLook) -> ByteArray? = ThumbnailMaker::ofPicture,
    ): Thumbnails {
        val firstImage = { video: MediaDataSource, _: ThumbnailLook ->
            asked.incrementAndGet()
            image(video)
        }
        return Thumbnails(reader, records.store, keys.crypto.files, fileKeysUsable, look, decoder, Dispatchers.IO, mostMillis, firstImage, ofPicture)
    }

    private val tries by lazy { PictureTries(testPreferences()) }

    private val thumbnails by lazy { thumbnails() }

    private fun stored(content: ByteArray): NewFile = runBlocking {
        val written = NewFileWriter(records, keys.crypto.files, MutableStateFlow(true), Mutex()).write { it.write(content) }
        (written as FileWritten.Kept).file.also(records::save)
    }

    private fun video(): NewFile = stored(ByteArray(1_000))

    private suspend fun Thumbnails.ofPicture(file: NewFile, pixels: Int = 1_000) = of(file.id, file.size, "image/jpeg", pixels)

    private suspend fun Thumbnails.ofVideo(file: NewFile) = of(file.id, file.size, "video/mp4", 1_000)

    private fun Bitmap?.size(): Pair<Int, Int>? = this?.let { it.width to it.height }

    private fun inFolder(): Set<String> = records.store.thumbnails.folder.list().orEmpty().toSet()

    /** The decrypted bytes of the stored thumbnail of [file]. */
    private fun webpOf(file: NewFile): ByteArray = checkNotNull(records.store.thumbnails.read(file.id, keys.crypto.files))

    /** The names of the parts of a WebP. Each has four letters and then its length, and is filled up to an even one. */
    private fun partsOf(webp: ByteArray): List<String> = buildList {
        val bytes = ByteBuffer.wrap(webp).order(ByteOrder.LITTLE_ENDIAN)
        bytes.position(12)
        while (bytes.hasRemaining()) {
            add(ByteArray(4).also(bytes::get).decodeToString())
            val length = bytes.getInt()
            bytes.position(bytes.position() + length + length % 2)
        }
    }

    private fun assertColor(expected: Int, actual: Int) {
        val far = listOf(Color.red(expected) - Color.red(actual), Color.green(expected) - Color.green(actual), Color.blue(expected) - Color.blue(actual)).maxOf(::abs)
        assertTrue("${Integer.toHexString(actual)} is not ${Integer.toHexString(expected)}", far < 30 && Color.alpha(actual) == 255)
    }

    /** Red on the left and on the right, blue in the middle square. */
    private fun wide(): Bitmap = createBitmap(1_200, 400).apply {
        eraseColor(Color.RED)
        Canvas(this).drawRect(400f, 0f, 800f, 400f, Paint().apply { color = Color.BLUE })
    }

    private fun Bitmap.asJpeg(): ByteArray = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()

    private suspend fun until(condition: () -> Boolean) = withTimeout(30_000) { while (!condition()) delay(5) }

    // What it shows

    @Test
    fun theWholeOfAPictureOrItsMiddleSquareIsShown() = runBlocking {
        val file = stored(wide().asJpeg())

        val whole = checkNotNull(thumbnails.ofPicture(file))
        assertEquals(320 to 107, whole.size())
        assertColor(Color.RED, whole[20, 50])
        assertColor(Color.BLUE, whole[160, 50])
        assertColor(Color.RED, whole[300, 50])

        records.store.thumbnails.remove(file.id)
        val square = checkNotNull(thumbnails(SQUARE).ofPicture(file))
        assertEquals(360 to 360, square.size())
        listOf(10 to 10, 180 to 180, 350 to 350).forEach { (x, y) -> assertColor(Color.BLUE, square[x, y]) }
    }

    @Test
    fun theFirstImageOfAVideoIsShownTheSameWay() = runBlocking {
        image = { wide() }

        assertEquals(320 to 107, thumbnails.ofVideo(video()).size())
        val square = checkNotNull(thumbnails(SQUARE).ofVideo(video()))
        assertEquals(360 to 360, square.size())
        listOf(10 to 10, 180 to 180, 350 to 350).forEach { (x, y) -> assertColor(Color.BLUE, square[x, y]) }
    }

    @Test
    fun aSmallPictureIsNotEnlargedAndARowGetsNoMoreThanItShows() = runBlocking {
        val small = stored(jpeg(200, 100))
        assertEquals(200 to 100, thumbnails.ofPicture(small).size())
        assertEquals(100 to 100, thumbnails(SQUARE).ofPicture(stored(jpeg(200, 100))).size())
        assertEquals(1 to 1, thumbnails(SQUARE).ofPicture(stored(png(1, 3_000, Color.RED))).size())

        val large = stored(jpeg(1_000, 500))
        assertEquals(50 to 25, thumbnails.ofPicture(large, pixels = 50).size())
        assertEquals("It is stored in its own size", 320 to 160, thumbnails.ofPicture(large).size())
        assertNull(thumbnails.ofPicture(large, pixels = 0))
    }

    @Test
    fun whatIsTransparentIsWhite() = runBlocking {
        val shown = checkNotNull(thumbnails.ofPicture(stored(png(50, 50, Color.TRANSPARENT))))
        assertColor(Color.WHITE, shown[25, 25])
    }

    /** The place and the time of a photo are in its Exif part. */
    @Test
    fun itIsAWebpWithThePixelsAndNothingElse() = runBlocking {
        val jpeg = jpeg(640, 480)
        val exif = "Exif\u0000\u0000".toByteArray() + ByteArray(40) { 7 }
        val withDetails = jpeg.copyOf(2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, (exif.size + 2).toByte()) + exif + jpeg.drop(2)
        val file = stored(withDetails)
        assertNotNull(thumbnails.ofPicture(file))

        val webp = webpOf(file)
        assertEquals("RIFF", webp.decodeToString(0, 4))
        assertEquals("The header, the colour space and the picture", listOf("VP8X", "ICCP", "VP8 "), partsOf(webp))
        assertFalse(webp.toString(Charsets.ISO_8859_1).contains("Exif", ignoreCase = true))
    }

    // When it is made

    @Test
    fun itIsMadeOnceAndThenReadFromTheStorage() = runBlocking {
        val file = video()
        thumbnails.make(file.id, file.size, "video/mp4")
        assertEquals(setOf(file.id), inFolder())

        // Without the file nothing could be made.
        assertTrue(records.store.stream(file.id).delete())
        assertEquals(320 to 240, thumbnails.ofVideo(file).size())
        assertEquals("After the next start too", 320 to 240, thumbnails().ofVideo(file).size())
        assertEquals(1, asked.get())
    }

    @Test
    fun aDamagedThumbnailIsMadeAgain() = runBlocking {
        val file = stored(jpeg())
        thumbnails.ofPicture(file)
        File(records.store.thumbnails.folder, file.id).writeBytes(byteArrayOf(1, 2, 3))

        assertEquals(320 to 240, thumbnails.ofPicture(file).size())
        assertEquals("RIFF", webpOf(file).decodeToString(0, 4))
    }

    /** Rows of a long list ask all at once, and two rows can show the same file. */
    @Test
    fun oneIsMadeAtATimeAndNoneTwice() = runBlocking {
        val now = AtomicInteger()
        val most = AtomicInteger()
        image = {
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            Thread.sleep(20)
            now.decrementAndGet()
            createBitmap(10, 10)
        }
        val files = List(5) { video() }

        val shown = (files + files).map { async { thumbnails.ofVideo(it) } }.awaitAll()

        assertTrue(shown.all { it.size() == 10 to 10 })
        assertEquals(1, most.get())
        assertEquals(5, asked.get())
    }

    /** A list shows at once what it has, also while a slow one is made. */
    @Test
    fun aRowWithAStoredThumbnailWaitsForNoOther() = runBlocking {
        val (stored, slow) = List(2) { video() }
        thumbnails.ofVideo(stored)
        val goOn = CountDownLatch(1)
        image = {
            goOn.await(30, TimeUnit.SECONDS)
            null
        }
        val row = launch { thumbnails.ofVideo(slow) }
        until { asked.get() == 2 }

        assertEquals(320 to 240, withTimeout(20_000) { thumbnails.ofVideo(stored) }.size())
        assertTrue(row.isActive)
        goOn.countDown()
    }

    /** The user scrolls on: what was begun is not lost, and what waits is not made. */
    @Test
    fun aRowThatGoesEndsTheWaitButNotTheWork() = runBlocking {
        val goOn = CountDownLatch(1)
        image = {
            goOn.await(30, TimeUnit.SECONDS)
            createBitmap(10, 10)
        }
        val (first, second) = List(2) { video() }
        val rows = listOf(first, second).map { file -> launch { thumbnails.ofVideo(file) }.also { until { asked.get() == 1 } } }
        delay(50)

        rows.forEach { it.cancel() }
        rows[1].join()
        goOn.countDown()
        rows[0].join()

        assertEquals(setOf(first.id), inFolder())
        assertEquals(1, asked.get())
    }

    // The app lock

    @Test
    fun aRowWaitsForTheUnlockAndAnAddingDoesNot() = runBlocking {
        val file = stored(jpeg())
        usable.value = false
        val row = async { thumbnails.ofPicture(file) }

        thumbnails.make(file.id, file.size, "image/jpeg")
        delay(100)
        assertFalse(row.isCompleted)
        assertEquals(emptySet<String>(), inFolder())

        usable.value = true
        assertEquals(320 to 240, row.await().size())
    }

    /** The video gives no more bytes, nothing is stored, and the row that waits gets it after the unlock. */
    @Test
    fun whatIsBeingMadeWhenTheAppLocksIsGivenUp() = runBlocking {
        val began = CountDownLatch(1)
        val reads = mutableListOf<Int>()
        image = { video ->
            reads += video.readAt(0, ByteArray(10), 0, 10)
            began.countDown()
            while (video.readAt(0, ByteArray(10), 0, 10) > 0) Thread.sleep(5)
            null
        }
        val file = video()
        val row = async(Dispatchers.IO) { thumbnails.ofVideo(file) }
        until { began.count == 0L }

        usable.value = false
        thumbnails.make(file.id, file.size, "video/mp4")
        delay(100)
        assertFalse(row.isCompleted)
        assertEquals(listOf(10), reads)
        assertEquals(emptySet<String>(), inFolder())

        image = { createBitmap(10, 10) }
        usable.value = true
        assertEquals(10 to 10, row.await().size())
    }

    /** An adding asks for it and goes on with the next file: it must not hang until the user is back. */
    @Test
    fun anAddingDoesNotWaitAlsoIfTheAppLocksMeanwhile() = runBlocking {
        image = {
            usable.value = false
            createBitmap(10, 10)
        }
        val file = video()

        withTimeout(20_000) { thumbnails.make(file.id, file.size, "video/mp4") }
        assertEquals("No key is made while it is locked", emptySet<String>(), inFolder())

        usable.value = true
        val row = async(Dispatchers.IO) { thumbnails.ofVideo(file) }
        until { asked.get() == 2 }
        delay(200)
        assertFalse(row.isCompleted)
        image = { createBitmap(10, 10) }
        usable.value = true
        assertEquals(10 to 10, row.await().size())
    }

    /** The app leaves the screen while the thumbnail is read from the storage, and drops its file keys. */
    @Test
    fun aStoredThumbnailDoesNotBringTheKeysBackAfterTheAppLeft() = runBlocking {
        val file = stored(jpeg())
        assertEquals(320 to 240, thumbnails.ofPicture(file).size())
        val loaded = CopyOnWriteArrayList<String>()
        val looks = AtomicInteger()
        val leaves = flow {
            // The first look is the one before the read.
            if (looks.incrementAndGet() == 2) {
                usable.value = false
                keys.crypto.onScreenOff()
                keys.keysetReadFails = { name ->
                    loaded += name
                    false
                }
            }
            emitAll(usable)
        }
        val row = async(Dispatchers.IO) { thumbnails(fileKeysUsable = leaves).ofPicture(file) }

        until { looks.get() == 3 }
        delay(100)
        assertFalse(row.isCompleted)
        assertEquals("No key is loaded", emptyList<String>(), loaded)

        usable.value = true
        assertEquals(320 to 240, row.await().size())
        assertEquals("It is loaded now", setOf("file-key"), loaded.toSet())
    }

    /** Opening a stored one would bring the file keys back into memory. */
    @Test
    fun aRowWhoseTurnComesAfterALockWaitsForTheUnlock() = runBlocking {
        val began = CountDownLatch(1)
        image = { video ->
            began.countDown()
            while (video.readAt(0, ByteArray(10), 0, 10) > 0) Thread.sleep(5)
            null
        }
        val first = video()
        val second = stored(jpeg())
        val busy = async(Dispatchers.IO) { thumbnails.ofVideo(first) }
        until { began.count == 0L }
        val row = async(Dispatchers.IO) { thumbnails.ofPicture(second) }
        delay(200)
        // Meanwhile another one stores it, and the app locks.
        assertEquals(320 to 240, thumbnails().ofPicture(second).size())
        usable.value = false
        delay(300)
        assertFalse(row.isCompleted)

        image = { createBitmap(10, 10) }
        usable.value = true
        assertEquals(320 to 240, row.await().size())
        assertEquals(10 to 10, busy.await().size())
    }

    // What gives none

    @Test
    fun whatIsNoPictureAndNoVideoOrTooLargeIsNotEvenOpened() = runBlocking {
        val file = stored(jpeg())
        val most = ThumbnailLook(320, isSquare = false, mostBytesOfAPicture = file.size)
        assertNull(thumbnails.of(file.id, file.size, "application/pdf", 100))
        assertNull(thumbnails.of(file.id, file.size, "audio/mpeg", 100))
        assertNull(thumbnails(ThumbnailLook(320, isSquare = false, mostBytesOfAPicture = file.size - 1)).ofPicture(file))
        assertNull(thumbnails(most).of(file.id, 0, "image/jpeg", 100))

        assertNotNull(thumbnails(most).ofPicture(file))
    }

    /** Each scroll would else read the whole file again. Another stream of it, as a restore brings one, is another try. */
    @Test
    fun aFileThatGivesNoneIsAskedOnceUntilTheNextStartOrANewStream() = runBlocking {
        val file = video()
        val failures = listOf<() -> Bitmap?>({ null }, { throw IllegalArgumentException("No video") }, { throw OutOfMemoryError() })
        failures.forEachIndexed { index, failure ->
            image = { failure() }
            repeat(3) { assertNull(thumbnails.ofVideo(file)) }
            assertEquals(index + 1, asked.get())
            reader.streamMovedIn(file.id)
        }

        image = { createBitmap(10, 10) }
        val picture = stored("not a picture".toByteArray())
        assertNull(thumbnails.ofPicture(picture))
        assertEquals(10 to 10, thumbnails.ofVideo(file).size())
        assertEquals("Only the good one is stored", setOf(file.id), inFolder())
    }

    /** A video can be made to keep Android busy for good. */
    @Test
    fun aVideoThatTakesTooLongIsGivenUpAndNotTriedAgain() = runBlocking {
        val closed = CountDownLatch(1)
        image = { video ->
            while (video.readAt(0, ByteArray(10), 0, 10) > 0) Thread.sleep(5)
            closed.countDown()
            null
        }
        // Too short for any good one on a slow machine.
        val hasty = thumbnails(mostMillis = 200)
        val slow = video()
        assertNull(hasty.ofVideo(slow))
        assertTrue("It gets no more bytes", closed.await(30, TimeUnit.SECONDS))

        image = { createBitmap(10, 10) }
        assertNull(withTimeout(30_000) { hasty.ofVideo(slow) })
        assertEquals(1, asked.get())
    }

    /** Decodes pictures, but hangs with the bytes of [bomb] until [goesOn], and counts how many are decoded at a time. */
    private class Decoder(private val bomb: ByteArray) {
        val goesOn = CountDownLatch(1)
        val began = CountDownLatch(1)
        private val now = AtomicInteger()
        val most = AtomicInteger()

        fun ofPicture(bytes: ByteArray, look: ThumbnailLook): ByteArray? {
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            try {
                if (!bytes.contentEquals(bomb)) return ThumbnailMaker.ofPicture(bytes, look)
                began.countDown()
                goesOn.await()
                return null
            } finally {
                now.decrementAndGet()
            }
        }
    }

    /** A small picture can be made so that Android takes more than a gigabyte for it. Some of them in a row would end the app. */
    @Test
    fun noPictureIsDecodedWhileOneThatWasGivenUpStillWorks() = runBlocking {
        val bomb = jpeg(50, 50)
        val decoder = Decoder(bomb)
        // Long enough for a good video on a slow machine.
        val thumbnails = thumbnails(mostMillis = 3_000, ofPicture = decoder::ofPicture)
        val file = stored(bomb)
        val stored = stored(jpeg(60, 50))
        assertEquals(60 to 50, thumbnails.ofPicture(stored).size())
        assertNull(thumbnails.ofPicture(file))

        val next = stored(jpeg(70, 50))
        val row = async(Dispatchers.IO) { thumbnails.ofPicture(next) }
        withTimeout(20_000) { thumbnails.make(next.id, next.size, "image/jpeg") }
        assertNull("It is not tried again", thumbnails.ofPicture(file))
        assertEquals("A stored one shows", 60 to 50, thumbnails.ofPicture(stored).size())
        assertEquals("A video is decoded outside the app", 320 to 240, withTimeout(20_000) { thumbnails.ofVideo(video()) }.size())
        delay(700)
        assertFalse(row.isCompleted)

        decoder.goesOn.countDown()
        assertEquals(70 to 50, withTimeout(30_000) { row.await() }.size())
        assertEquals(1, decoder.most.get())
    }

    /** Else its row would end the app at each start. */
    @Test
    fun aPictureThatEndedTheAppTwiceIsNotDecodedAgain() = runBlocking {
        val file = stored(jpeg(50, 50))
        val decoded = AtomicInteger()
        val counted = { bytes: ByteArray, look: ThumbnailLook ->
            decoded.incrementAndGet()
            ThumbnailMaker.ofPicture(bytes, look)
        }
        endsTheApp(file.id, times = 2)
        assertNull(thumbnails(ofPicture = counted).ofPicture(file))
        assertEquals(0, decoded.get())
        assertEquals("Another one shows", 60 to 50, thumbnails(ofPicture = counted).ofPicture(stored(jpeg(60, 50))).size())

        // The user opened it, and it showed.
        tries.decode(file.id) { "a picture" }
        assertEquals(50 to 50, thumbnails.ofPicture(file).size())
    }

    /** One end of the app says little: a swipe of the user does it too. */
    @Test
    fun aPictureThatWasDecodedWhenTheAppEndedOnceIsDecodedAgain() = runBlocking {
        val file = stored(jpeg(50, 50))
        endsTheApp(file.id, times = 1)
        assertEquals(50 to 50, thumbnails.ofPicture(file).size())
        assertFalse("It is forgotten", file.id in testPreferences().all.keys.joinToString())
    }

    /** A view that closes too early leaves its decoder behind, and that one counts as a second end while it works. */
    @Test
    fun aRowWaitsForItsOwnPictureThatWasJustClosed() = runBlocking {
        val file = stored(jpeg(50, 50))
        endsTheApp(file.id, times = 1)
        val goesOn = CountDownLatch(1)
        val closed = CancellationSignal()
        val decoder = PicturesInTurn(tries)
        val view = async(Dispatchers.IO) {
            decoder.ask(file.id, closed, CancellationSignal()) {
                closed.cancel()
                goesOn.await()
                null
            }
        }
        assertNull(view.await())
        val row = async(Dispatchers.IO) { thumbnails(decoder = decoder).ofPicture(file) }
        delay(700)
        assertFalse(row.isCompleted)
        goesOn.countDown()
        assertEquals(50 to 50, withTimeout(30_000) { row.await() }.size())
    }

    /** A video that hangs takes no memory of the app. */
    @Test
    fun aPictureDoesNotWaitForAVideoThatWasGivenUp() = runBlocking {
        val goesOn = CountDownLatch(1)
        image = {
            goesOn.await()
            null
        }
        val thumbnails = thumbnails(mostMillis = 3_000)
        assertNull(thumbnails.ofVideo(video()))
        assertEquals(60 to 50, withTimeout(30_000) { thumbnails.ofPicture(stored(jpeg(60, 50))) }.size())
        goesOn.countDown()
    }

    /** A lock leaves the decoder behind too, and the user can be back before it ends. */
    @Test
    fun afterALockTheNextPictureWaitsForTheDecoderOfBefore() = runBlocking {
        val bomb = jpeg(50, 50)
        val decoder = Decoder(bomb)
        val thumbnails = thumbnails(ofPicture = decoder::ofPicture)
        val first = stored(bomb)
        val row = launch(Dispatchers.IO) { thumbnails.ofPicture(first) }
        until { decoder.began.count == 0L }
        usable.value = false
        delay(300)
        row.cancelAndJoin()
        usable.value = true
        val second = stored(jpeg(60, 50))
        val next = async(Dispatchers.IO) { thumbnails.ofPicture(second) }
        delay(700)
        assertFalse(next.isCompleted)

        decoder.goesOn.countDown()
        assertEquals(60 to 50, withTimeout(30_000) { next.await() }.size())
        assertEquals(1, decoder.most.get())
    }

    /** That says nothing of the file: the next row tries again. */
    @Test
    fun aFileThatCannotBeReadNowIsTriedAgain() = runBlocking {
        val file = stored(jpeg())
        records.isRefusing = true
        assertNull(thumbnails.ofPicture(file))
        records.isRefusing = false
        val stream = records.store.stream(file.id)
        val bytes = stream.readBytes()
        stream.delete()
        assertNull(thumbnails.ofPicture(file))
        stream.writeBytes(bytes)
        assertEquals(320 to 240, thumbnails.ofPicture(file).size())

        assertNull("It was erased", thumbnails.of("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", 5, "image/jpeg", 100))
    }

    /** The service that reads a video hears only of an end, and the app must not take it for one without an image. */
    @Test
    fun aVideoThatTheStorageDoesNotGiveBackIsTriedAgain() = runBlocking {
        val file = stored(ByteArray(3_000_000))
        val stream = records.store.stream(file.id)
        val bytes = stream.readBytes()
        image = { video ->
            // The storage loses the end of the file while it is open.
            RandomAccessFile(stream, "rw").use { it.setLength(1_200_000) }
            if (video.readAt(1_500_000, ByteArray(10), 0, 10) < 0) null else createBitmap(10, 10)
        }
        assertNull(thumbnails.ofVideo(file))

        stream.writeBytes(bytes)
        reader.streamMovedIn(file.id)
        image = { createBitmap(10, 10) }
        assertEquals(10 to 10, thumbnails.ofVideo(file).size())

        val other = stored(ByteArray(3_000_000))
        image = { video ->
            // An interrupted read fails, and says nothing against the file.
            Thread.currentThread().interrupt()
            if (video.readAt(0, ByteArray(10), 0, 10) < 0) null else createBitmap(10, 10)
        }
        assertNull(thumbnails.ofVideo(other))
        assertFalse(reader.isFoundDamaged(other.id))
        image = { createBitmap(10, 10) }
        assertEquals("With no news of its stream", 10 to 10, thumbnails.ofVideo(other).size())
    }

    /** Its stream is open already, so its bytes still come. */
    @Test
    fun nothingIsKeptOfAFileThatIsErasedMeanwhile() = runBlocking {
        val file = video()
        image = {
            records.store.remove(file.id)
            createBitmap(10, 10)
        }

        thumbnails.ofVideo(file)

        assertEquals(1, asked.get())
        assertEquals(emptySet<String>(), inFolder())
    }

    @Test
    fun aDamagedFileIsReadOnce() = runBlocking {
        val file = stored(ByteArray(3_000_000) { it.toByte() })
        val stream = records.store.stream(file.id)
        stream.writeBytes(stream.readBytes().also { it[1_500_000]++ })

        assertNull(thumbnails.ofPicture(file))
        assertTrue(reader.isFoundDamaged(file.id))
        image = { video -> if (video.readAt(1_500_000, ByteArray(10), 0, 10) < 0) null else createBitmap(10, 10) }
        assertNull(thumbnails.ofVideo(file))
        assertEquals("It is not even opened", 0, asked.get())
    }

    @Test
    fun aFullPhoneShowsItAndKeepsNone() = runBlocking {
        val file = video()
        val inTheWay = records.store.thumbnails.folder.apply { writeText("a file where the folder belongs") }
        repeat(2) { assertEquals(320 to 240, thumbnails.ofVideo(file).size()) }
        assertEquals("It is made each time", 2, asked.get())

        inTheWay.delete()
        thumbnails.ofVideo(file)
        assertEquals(setOf(file.id), inFolder())
    }

    private companion object {
        /** As in Drive. */
        val WHOLE = ThumbnailLook(pixels = 320, isSquare = false, mostBytesOfAPicture = 50_000_000)

        /** As in Photos. */
        val SQUARE = ThumbnailLook(pixels = 360, isSquare = true, mostBytesOfAPicture = 100_000_000)
    }
}
