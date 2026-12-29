package app.shkriuss.core.testing

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import androidx.core.graphics.createBitmap
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** A JPEG of [width] by [height] pixels in [color], as a camera or the picker gives one. */
fun jpeg(width: Int = 640, height: Int = 480, color: Int = Color.rgb(200, 120, 40)): ByteArray {
    val image = createBitmap(width, height).apply { eraseColor(color) }
    return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}

/** A PNG of [width] by [height] pixels, all of it in [color], transparent if its alpha is 0. */
fun png(width: Int, height: Int, color: Int): ByteArray {
    val image = createBitmap(width, height).apply { eraseColor(color) }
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

/**
 * The capture file of the one camera that a test opened, or a file that is
 * not there when none is left. A test with two cameras names the file it
 * means ([PhotoCamera.captures]).
 */
val PhotoCamera.capture: File
    get() {
        val files = folder.listFiles().orEmpty()
        check(files.size <= 1) { "There are ${files.size} capture files" }
        return files.singleOrNull() ?: File(folder, "none.jpg")
    }

/** True while the app waits for a camera: the camera provider opens its file. */
val PhotoCamera.isWaiting: Boolean
    get() = captures.any { it.isWaiting }
