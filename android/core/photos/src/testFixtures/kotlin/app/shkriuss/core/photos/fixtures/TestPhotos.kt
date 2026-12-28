package app.shkriuss.core.photos.fixtures

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import app.shkriuss.core.photos.PhotoSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** A JPEG of [width] by [height] pixels in [color], as a camera or the picker gives one. */
fun jpeg(width: Int = 640, height: Int = 480, color: Int = Color.rgb(200, 120, 40)): ByteArray {
    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}

/** A PNG of [width] by [height] pixels, all of it in [color], transparent if its alpha is 0. */
fun png(width: Int, height: Int, color: Int): ByteArray {
    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

/** The size of the image in [bytes], as `ImageDecoder` reads it. */
fun sizeOf(bytes: ByteArray): Pair<Int, Int> {
    var size = 0 to 0
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { _, info, _ -> size = info.size.width to info.size.height }
    return size
}

/** A photo that a test gives: [bytes] as the picker or the camera gave them. [fails] makes its read fail, as after a stop. */
class TestSource(
    private val bytes: ByteArray = jpeg(),
    override val fromCamera: Boolean = false,
    private val fails: Boolean = false,
) : PhotoSource {
    override fun isEmpty(): Boolean = bytes.isEmpty()

    override fun decoderSource(): ImageDecoder.Source {
        if (fails) throw IOException("Android stopped the app meanwhile")
        return ImageDecoder.createSource(ByteBuffer.wrap(bytes))
    }
}
