package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * "Ultra HDR" photos for the tests. Such a photo holds a gain map, a second
 * image of the same scene, which only a real Android writes and shows.
 */
internal object UltraHdrPhotos {
    /** A JPEG of [width] by [height] pixels with a gain map a quarter as wide and high, as a phone's camera writes one. */
    fun jpeg(width: Int, height: Int): ByteArray {
        val photo = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 120, 40)) }
        val brighter = Bitmap.createBitmap(width / 4, height / 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        photo.gainmap = Gainmap(brighter).apply {
            setRatioMax(4f, 4f, 4f)
            displayRatioForFullHdr = 4f
        }
        return ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    /** The picture in [jpeg] as Android decodes it when nobody asks for anything else: with its gain map. */
    fun decoded(jpeg: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(jpeg))) { decoder, _, _ -> decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
}
