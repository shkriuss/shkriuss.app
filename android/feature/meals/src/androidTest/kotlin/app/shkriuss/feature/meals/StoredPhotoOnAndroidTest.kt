package app.shkriuss.feature.meals

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stored photo, made by the image code of a real Android
 * (docs/apps/meals/spec.md, "Making the stored photo", point 3: nothing of
 * the original but its pixels is kept). An "Ultra HDR" photo holds a gain
 * map, a second image of the same scene, and Android writes it into each
 * JPEG it makes of that photo. The unit tests cannot show that: their
 * Android neither reads nor writes a gain map.
 */
class StoredPhotoOnAndroidTest {
    @Test
    fun theGainMapOfAnUltraHdrPhotoIsNotKept() {
        val original = ultraHdrJpeg(width = 640, height = 480)
        assertTrue("Android reads the gain map of the original", decoded(original).hasGainmap())
        assertTrue("The original names its gain map", namesAGainMap(original))

        val stored = storedPhotoOf(original)

        val shown = decoded(stored)
        assertEquals(640 to 480, shown.width to shown.height)
        assertFalse("Android finds no gain map in the stored photo", shown.hasGainmap())
        assertFalse("Nothing in the stored photo names one", namesAGainMap(stored))
    }

    /** The same for a photo that is made smaller, for which Android reads the gain map at another size. */
    @Test
    fun theGainMapOfALargeUltraHdrPhotoIsNotKept() {
        val original = ultraHdrJpeg(width = 4_096, height = 1_024)
        assertTrue("Android reads the gain map of the original", decoded(original).hasGainmap())

        val stored = storedPhotoOf(original)

        val shown = decoded(stored)
        assertEquals(2_048 to 512, shown.width to shown.height)
        assertFalse("Android finds no gain map in the stored photo", shown.hasGainmap())
        assertFalse("Nothing in the stored photo names one", namesAGainMap(stored))
    }

    private fun storedPhotoOf(original: ByteArray): ByteArray = (PhotoMaker.make(PickedBytes(original)) as Made.Photo).jpeg

    /** A JPEG of [width] by [height] pixels with a gain map a quarter as wide and high, as a phone's camera writes one. */
    private fun ultraHdrJpeg(width: Int, height: Int): ByteArray {
        val photo = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 120, 40)) }
        val brighter = Bitmap.createBitmap(width / 4, height / 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        photo.gainmap = Gainmap(brighter).apply {
            setRatioMax(4f, 4f, 4f)
            displayRatioForFullHdr = 4f
        }
        return ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private fun decoded(jpeg: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(jpeg))) { decoder, _, _ -> decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }

    /** True if [jpeg] holds the name that the metadata of a gain map starts with. */
    private fun namesAGainMap(jpeg: ByteArray): Boolean = String(jpeg, Charsets.ISO_8859_1).contains("hdr-gain-map")

    /** A photo as the picker gives one. */
    private class PickedBytes(private val bytes: ByteArray) : PhotoSource {
        override val fromCamera: Boolean = false

        override fun isEmpty(): Boolean = bytes.isEmpty()

        override fun decoderSource(): ImageDecoder.Source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
    }
}
