package app.shkriuss.core.photos

import android.graphics.Color
import android.graphics.ImageDecoder
import android.util.Base64
import androidx.core.graphics.get
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a real Android decodes of a picture ("A picture that fills the memory"
 * in docs/architecture/large-files.md). A small photo can hold a huge gain map,
 * and Android does not say how large it is. So no limit could count it, and
 * Android must leave it out. The unit tests cannot show that: their Android
 * does not say that a picture has one.
 */
class PictureDecoderOnAndroidTest {
    private fun decoded(photo: ByteArray, asks: (ImageDecoder, Int, Int) -> Unit) = decodePicture(ImageDecoder.createSource(ByteBuffer.wrap(photo)), asks)

    @Test
    fun theGainMapOfAnUltraHdrPhotoIsNotDecoded() {
        for ((width, height) in listOf(200 to 160, 1_600 to 1_200)) {
            val photo = UltraHdrPhotos.jpeg(width, height)
            assertTrue("Android reads the gain map of the photo", UltraHdrPhotos.decoded(photo).hasGainmap())

            val whole = decoded(photo) { _, _, _ -> }
            assertEquals(width to height, whole.width to whole.height)
            assertFalse("Not of the whole photo", whole.hasGainmap())
            assertFalse("Not of one that is made smaller", decoded(photo) { decoder, _, _ -> decoder.setTargetSize(100, 80) }.hasGainmap())
        }
    }

    /** Phones take photos of this type. Android's media service decodes it, which the unit tests do not have. */
    @Test
    fun aHeicPictureIsDecoded() {
        val image = decoded(Base64.decode(HEIC, Base64.DEFAULT)) { _, _, _ -> }

        assertEquals(64 to 64, image.width to image.height)
        val colour = image[32, 32]
        val orange = Color.red(colour) in 190..210 && Color.green(colour) in 109..129 && Color.blue(colour) in 31..51
        assertTrue("The orange it was made of: ${Integer.toHexString(colour)}", orange)
    }

    private companion object {
        /** A HEIC picture of 64 by 64 pixels in one colour, made for the tests of Photos. */
        const val HEIC =
            "AAAAHGZ0eXBoZWljAAAAAG1pZjFoZWljbWlhZgAAAZdtZXRhAAAAAAAAACFoZGxyAAAAAAAAAABwaWN0AAAAAAAAAAAAAAAAAAAAADRpbG9jAAAAAERAAAIA" +
            "AQAAAAABuwABAAAAAAAAABcAAgAAAAAB0gABAAAAAAAAAFIAAAA4aWluZgAAAAAAAgAAABVpbmZlAgAAAAABAABodmMxAAAAABVpbmZlAgAAAQACAABFeGlm" +
            "AAAAAA5waXRtAAAAAAABAAAA1mlwcnAAAAC3aXBjbwAAAHhodmNDAQNwAAAAkAAAAAAAHvAA/P34+AAADwNgAAEAGEABDAH//wNwAAADAJAAAAMAAAMAHroC" +
            "QGEAAQArQgEBA3AAAAMAkAAAAwAAAwAeoCCBBZbqSSmubgIaDAgAAAMAyAAAAwAIQGIAAQAHRAHBcrAiQAAAABNjb2xybmNseAABAA0ABoAAAAAUaXNwZQAA" +
            "AAAAAABAAAAAQAAAABBwaXhpAAAAAAMICAgAAAAXaXBtYQAAAAAAAAABAAEEgQIDBAAAABppcmVmAAAAAAAAAA5jZHNjAAIAAQABAAAAcW1kYXQAAAATKAGv" +
            "BBj8eTjr7YgD+bQFjKEdDgAAAAZFeGlmAABNTQAqAAAACAABh2kABAAAAAEAAAAaAAAAAAACkAMAAgAAABQAAAA0kpEAAgAAAAQzNDUAMjAyNjoxMjoyNCAx" +
            "NDowNToxMgA="
    }
}
