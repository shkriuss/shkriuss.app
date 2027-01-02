package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import androidx.core.graphics.get
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.png
import app.shkriuss.core.testing.pngHeader
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The one way in which a picture is decoded ("A picture that fills the memory" in
 * docs/architecture/large-files.md). The unit tests can't see a gain map:
 * `PictureDecoderOnAndroidTest` shows that none is decoded.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PictureDecoderTest {
    private fun source(bytes: ByteArray) = ImageDecoder.createSource(ByteBuffer.wrap(bytes))

    @Test
    fun aPictureIsDecodedAsTheAppAsksInMemoryItCanRead() {
        val half = decodePicture(source(jpeg(640, 480, Color.BLUE))) { decoder, width, height -> decoder.setTargetSize(width / 2, height / 2) }

        assertEquals(320 to 240, half.width to half.height)
        assertEquals("A bitmap of the graphics chip has no pixels to read", Bitmap.Config.ARGB_8888, half.config)
        assertTrue(Color.blue(half[160, 120]) > 200)
    }

    /** Each app puts its own ground behind it. */
    @Test
    fun whatIsTransparentStaysSo() {
        val image = decodePicture(source(png(16, 16, Color.TRANSPARENT))) { _, _, _ -> }

        assertEquals(Color.TRANSPARENT, image[8, 8])
        assertTrue(image.hasAlpha())
        assertFalse(decodePicture(source(jpeg(16, 16))) { _, _, _ -> }.hasAlpha())
    }

    @Test
    fun aPictureOfMoreThan210MillionPixelsIsRefusedFromItsHeaderAlone() {
        for ((width, height) in listOf(21_000 to 10_001, 50_000 to 50_000)) {
            assertThrows(TooManyPixels::class.java) { decodePicture(source(pngHeader(width, height))) { _, _, _ -> error("Nobody asks for its size") } }
        }
        // The most there may be, and the photos of a phone of "200 megapixels". Here Android only finds no pixels in them.
        for ((width, height) in listOf(21_000 to 10_000, 16_384 to 12_288)) {
            assertThrows(ImageDecoder.DecodeException::class.java) { decodePicture(source(pngHeader(width, height))) { decoder, _, _ -> decoder.setTargetSize(20, 10) } }
        }
    }

    /** Android decodes the gain map of a photo only for an app that has no last step of its own. */
    @Test
    fun everyPictureHasALastStepThatChangesNothing() {
        decodePicture(source(jpeg(64, 64))) { decoder, _, _ ->
            val last = checkNotNull(decoder.postProcessor) { "Android would decode a gain map, however large it is" }
            assertEquals(PixelFormat.UNKNOWN, last.onPostProcess(android.graphics.Canvas()))
        }
    }

    /** A second call of `ImageDecoder` would have no limit, and would decode the gain map. */
    @Test
    fun nothingElseInThisModuleDecodesAPicture() {
        val module = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "build-logic").isDirectory }.let { File(it, "core/photos/src/main") }
        val sources = module.walkTopDown().filter { it.extension == "kt" }.toList()
        val decoding = sources.filter { file -> DECODERS.any { it in file.readText() } }.map { it.name }

        assertEquals(listOf("PictureDecoder.kt"), decoding)
    }

    private companion object {
        val DECODERS = listOf("ImageDecoder.decode", "BitmapFactory.decode", "BitmapRegionDecoder")
    }
}
