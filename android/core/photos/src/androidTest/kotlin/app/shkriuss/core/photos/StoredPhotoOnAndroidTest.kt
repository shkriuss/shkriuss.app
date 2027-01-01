package app.shkriuss.core.photos

import android.graphics.ImageDecoder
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
        val original = UltraHdrPhotos.jpeg(width = 640, height = 480)
        assertTrue("Android reads the gain map of the original", UltraHdrPhotos.decoded(original).hasGainmap())
        assertTrue("The original names its gain map", namesAGainMap(original))

        val stored = storedPhotoOf(original)

        val shown = UltraHdrPhotos.decoded(stored)
        assertEquals(640 to 480, shown.width to shown.height)
        assertFalse("Android finds no gain map in the stored photo", shown.hasGainmap())
        assertFalse("Nothing in the stored photo names one", namesAGainMap(stored))
    }

    /** The same for a photo that is made smaller, for which Android reads the gain map at another size. */
    @Test
    fun theGainMapOfALargeUltraHdrPhotoIsNotKept() {
        val original = UltraHdrPhotos.jpeg(width = 4_096, height = 1_024)
        assertTrue("Android reads the gain map of the original", UltraHdrPhotos.decoded(original).hasGainmap())

        val stored = storedPhotoOf(original)

        val shown = UltraHdrPhotos.decoded(stored)
        assertEquals(2_048 to 512, shown.width to shown.height)
        assertFalse("Android finds no gain map in the stored photo", shown.hasGainmap())
        assertFalse("Nothing in the stored photo names one", namesAGainMap(stored))
    }

    private fun storedPhotoOf(original: ByteArray): ByteArray = (PhotoMaker.make(PickedBytes(original)) as Made.Photo).jpeg

    /** True if [jpeg] holds the name that the metadata of a gain map starts with. */
    private fun namesAGainMap(jpeg: ByteArray): Boolean = String(jpeg, Charsets.ISO_8859_1).contains("hdr-gain-map")

    /** A photo as the picker gives one. */
    private class PickedBytes(private val bytes: ByteArray) : PhotoSource {
        override val fromCamera: Boolean = false

        override fun isEmpty(): Boolean = bytes.isEmpty()

        override fun decoderSource(): ImageDecoder.Source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
    }
}
