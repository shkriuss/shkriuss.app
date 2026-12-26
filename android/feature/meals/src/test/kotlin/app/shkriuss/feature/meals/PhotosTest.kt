package app.shkriuss.feature.meals

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import app.shkriuss.core.crypto.StreamLength
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The files of Meals (docs/apps/meals/spec.md, "On this phone only") and
 * the stored photo made from an image ("Making the stored photo").
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val store by lazy { PhotoStore(File(folder, "photos"), File(folder, "camera")) }

    @Test
    fun aStreamIsWrittenAsAPartAndRenamedWhenItIsFinished() {
        val writer = store.startPart("photo-1")
        writer.output.write(byteArrayOf(1, 2, 3))
        assertTrue(store.part("photo-1").isFile)
        assertFalse(store.has("photo-1"))

        writer.finish()

        assertFalse(store.part("photo-1").exists())
        assertArrayEquals(byteArrayOf(1, 2, 3), store.stream("photo-1").readBytes())
        assertEquals(1L, store.changeCount)
    }

    @Test
    fun anAbandonedPartLeavesNothing() {
        val writer = store.startPart("photo-1")
        writer.output.write(byteArrayOf(1, 2, 3))

        writer.abandon()

        assertFalse(store.part("photo-1").exists())
        assertFalse(store.has("photo-1"))
    }

    @Test
    fun aStreamIsWholeOnlyAtTheLengthOfItsSize() {
        store.folder.mkdirs()
        store.stream("photo-1").writeBytes(ByteArray(StreamLength.of(2_400).toInt()))

        assertTrue(store.isWhole("photo-1", 2_400))
        assertFalse(store.isWhole("photo-1", 2_401))
        assertFalse(store.isWhole("photo-2", 2_400))
    }

    @Test
    fun aSweepRemovesEveryStreamAndPartItIsNotToKeep() {
        store.folder.mkdirs()
        listOf("kept", "kept.part", "gone", "gone.part").forEach { File(store.folder, it).writeBytes(byteArrayOf(1)) }

        assertTrue(store.removeAllBut(checkNotNull(store.list()), setOf("kept")))

        assertEquals(setOf("kept", "kept.part"), store.folder.list()!!.toSet())
    }

    @Test
    fun aFolderThatIsNotThereYetListsNothing() {
        assertEquals(emptyList<File>(), store.list())
    }

    @Test
    fun removingAStreamThatIsNotThereIsDone() {
        assertTrue(store.remove("photo-1"))
        assertEquals(0L, store.changeCount)
    }

    @Test
    fun aStreamMovedInReplacesTheOldOne() {
        store.folder.mkdirs()
        store.stream("photo-1").writeBytes(byteArrayOf(1))
        val restored = File(folder, "restored").apply { writeBytes(byteArrayOf(2, 2)) }

        store.moveIn("photo-1") { target -> assertTrue(restored.renameTo(target)) }

        assertArrayEquals(byteArrayOf(2, 2), store.stream("photo-1").readBytes())
        assertEquals(1L, store.changeCount)
    }

    @Test
    fun aNewCaptureFileIsEmptyAndCutsAnOldOneToZero() {
        val first = store.newCapture()
        first.writeBytes(jpeg())

        val second = store.newCapture()

        assertEquals(first, second)
        assertEquals(0L, second.length())
        assertEquals("camera", second.parentFile!!.name)
    }

    @Test
    fun theCaptureFileIsRemoved() {
        store.newCapture().writeBytes(jpeg())

        assertTrue(store.removeCapture())

        assertFalse(store.capture.exists())
        assertTrue("Nothing to remove is done", store.removeCapture())
    }

    @Test
    fun aCaptureFileThatIsLeftGoesButNotTheOneThatTheCameraHas() {
        val capture = store.newCapture()
        assertTrue(store.removeLeftCapture())
        assertTrue("The camera has it", capture.exists())

        // Another run of Meals knows nothing of that camera: the file is one that was left.
        assertTrue(PhotoStore(store.folder, checkNotNull(capture.parentFile)).removeLeftCapture())
        assertFalse(capture.exists())
        assertTrue(store.removeCapture())
        assertTrue("Nothing to remove is done", store.removeLeftCapture())
    }

    @Test
    fun noFolderForTheCameraThrows() {
        val blocked = PhotoStore(File(folder, "photos"), File(folder, "camera").apply { writeBytes(byteArrayOf(1)) })

        val thrown = runCatching { blocked.newCapture() }.exceptionOrNull()

        assertTrue(thrown is IOException)
    }

    @Test
    fun theStoredPhotoIsAJpegOfThePixels() {
        val made = PhotoMaker.make(TestSource(jpeg(640, 480)))

        val jpeg = (made as Made.Photo).jpeg
        assertEquals(640 to 480, sizeOf(jpeg))
        assertTrue("A JPEG starts with FF D8", jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte())
    }

    @Test
    fun aLargeImageIsScaledDownToAtMost2048PixelsOnItsLongerSideKeepingItsShape() {
        val wide = PhotoMaker.make(TestSource(jpeg(4_096, 1_024))) as Made.Photo
        val tall = PhotoMaker.make(TestSource(png(1_000, 3_000, Color.BLUE))) as Made.Photo

        assertEquals(2_048 to 512, sizeOf(wide.jpeg))
        assertEquals(683 to 2_048, sizeOf(tall.jpeg))
    }

    @Test
    fun aSmallImageIsNeverEnlarged() {
        val made = PhotoMaker.make(TestSource(png(20, 10, Color.RED))) as Made.Photo

        assertEquals(20 to 10, sizeOf(made.jpeg))
    }

    @Test
    fun transparentPartsBecomeWhite() {
        val made = PhotoMaker.make(TestSource(png(16, 16, Color.TRANSPARENT))) as Made.Photo

        val pixel = BitmapFactory.decodeByteArray(made.jpeg, 0, made.jpeg.size).getPixel(8, 8)
        assertTrue("Near white, as a JPEG keeps it", Color.red(pixel) > 245 && Color.green(pixel) > 245 && Color.blue(pixel) > 245)
    }

    @Test
    fun nothingOfTheOriginalButItsPixelsIsKept() {
        val original = withComment(jpeg(64, 64), "Tbilisi, 16 December")

        val made = PhotoMaker.make(TestSource(original)) as Made.Photo

        assertFalse(String(made.jpeg, Charsets.ISO_8859_1).contains("Tbilisi"))
    }

    /** A camera held upright stores the photo sideways, and says so in its EXIF data, beside the place, the time and the camera. */
    @Test
    fun aPhotoStoredSidewaysIsTurnedUprightAndItsExifDataIsNotKept() {
        val sideways = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        Canvas(sideways).apply {
            drawColor(Color.RED)
            drawRect(32f, 0f, 64f, 32f, Paint().apply { color = Color.BLUE })
        }
        val jpeg = ByteArrayOutputStream().also { sideways.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()

        val made = PhotoMaker.make(TestSource(withExif(jpeg, camera = "Tbilisi Camera", orientation = 6))) as Made.Photo

        assertEquals("Turned a quarter", 32 to 64, sizeOf(made.jpeg))
        val shown = BitmapFactory.decodeByteArray(made.jpeg, 0, made.jpeg.size)
        val top = shown.getPixel(16, 8)
        val bottom = shown.getPixel(16, 56)
        assertTrue("The left side of the stored image is the top", Color.red(top) > 200 && Color.blue(top) < 60)
        assertTrue("The right side is the bottom", Color.blue(bottom) > 200 && Color.red(bottom) < 60)
        val bytes = String(made.jpeg, Charsets.ISO_8859_1)
        assertFalse("No EXIF data", bytes.contains("Exif"))
        assertFalse(bytes.contains("Tbilisi"))
    }

    @Test
    fun anEmptyCaptureAddsNothing() {
        assertSame(Made.Nothing, PhotoMaker.make(TestSource(ByteArray(0), fromCamera = true)))
        assertSame(Made.Nothing, PhotoMaker.make(CapturedPhoto(File(folder, "none.jpg"))))
    }

    @Test
    fun theCaptureFileIsReadAsThePhoto() {
        val capture = store.newCapture().apply { writeBytes(jpeg(300, 200)) }

        val made = PhotoMaker.make(CapturedPhoto(capture)) as Made.Photo

        assertEquals(300 to 200, sizeOf(made.jpeg))
    }

    @Test
    fun bytesThatAreNoImageCannotBeRead() {
        assertSame(Made.CannotDecode, PhotoMaker.make(TestSource("not a photo".toByteArray())))
    }

    @Test
    fun anImageOfMoreThan200MillionPixelsIsTooLargeFromItsHeaderAlone() {
        assertSame(Made.TooLarge, PhotoMaker.make(TestSource(pngHeader(20_000, 10_001))))
    }

    @Test
    fun aSourceThatFailsAsItIsReadIsAFailedRead() {
        assertSame(Made.ReadFailed, PhotoMaker.make(TestSource(fails = true)))
    }

    /** [jpeg] with a comment segment after its start, as a camera writes one. */
    private fun withComment(jpeg: ByteArray, comment: String): ByteArray =
        withSegment(jpeg, marker = 0xFE, comment.toByteArray(Charsets.ISO_8859_1))

    /** [jpeg] with EXIF data after its start: the name of the [camera] and the [orientation], 6 for a photo to turn a quarter clockwise. */
    private fun withExif(jpeg: ByteArray, camera: String, orientation: Int): ByteArray {
        val name = camera.toByteArray(Charsets.US_ASCII) + 0
        val entries = 2
        val nameAt = 8 + 2 + entries * 12 + 4
        val data = ByteBuffer.allocate(nameAt + name.size).order(ByteOrder.BIG_ENDIAN)
            // The header of the data, and where its one list of entries starts.
            .put("MM".toByteArray(Charsets.US_ASCII)).putShort(42).putInt(8)
            .putShort(entries.toShort())
            // Model, a text of so many bytes, at its place after the list.
            .putShort(0x0110).putShort(2).putInt(name.size).putInt(nameAt)
            // Orientation, one short number, and two bytes that fill its place.
            .putShort(0x0112).putShort(3).putInt(1).putShort(orientation.toShort()).putShort(0)
            // No second list.
            .putInt(0)
            .put(name)
            .array()
        return withSegment(jpeg, marker = 0xE1, "Exif".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0) + data)
    }

    /** [jpeg] with a segment of the type [marker] that holds [data] after its start. */
    private fun withSegment(jpeg: ByteArray, marker: Int, data: ByteArray): ByteArray {
        val length = data.size + 2
        val segment = byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) + data
        return jpeg.copyOfRange(0, 2) + segment + jpeg.copyOfRange(2, jpeg.size)
    }

    /**
     * The start of a PNG of [width] by [height] pixels: its header, and a
     * first pixel chunk that holds no pixels, so that Android reads the
     * header and fails only when it decodes the pixels.
     */
    private fun pngHeader(width: Int, height: Int): ByteArray {
        val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val header = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
            .putInt(width).putInt(height)
            .put(8).put(2).put(0).put(0).put(0)
            .array()
        val noPixels = byteArrayOf(0x78, 0x9C.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00, 0x01)
        return signature + chunk("IHDR", header) + chunk("IDAT", noPixels) + chunk("IEND", ByteArray(0))
    }

    /** One chunk of a PNG: its length, its type, [data] and its check sum. */
    private fun chunk(type: String, data: ByteArray): ByteArray {
        val typed = type.toByteArray(Charsets.US_ASCII) + data
        val crc = CRC32().apply { update(typed) }.value
        return ByteBuffer.allocate(4 + typed.size + 4).order(ByteOrder.BIG_ENDIAN)
            .putInt(data.size).put(typed).putInt(crc.toInt())
            .array()
    }
}
