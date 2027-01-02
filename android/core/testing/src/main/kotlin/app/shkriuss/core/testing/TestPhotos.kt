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
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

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

/**
 * The start of a PNG of [width] by [height] pixels: its header, and a
 * first pixel chunk that holds no pixels, so that Android reads the
 * header and fails only when it decodes the pixels.
 */
fun pngHeader(width: Int, height: Int): ByteArray =
    pngOf(width, height, bits = 8, colours = 2, pixels = byteArrayOf(0x78, 0x9C.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00, 0x01))

/**
 * A black PNG of [width] by [height] pixels, each of one bit: a few
 * kilobytes for hundreds of millions of them, and Android reads it line by
 * line.
 */
fun blackPng(width: Int, height: Int): ByteArray {
    val line = ByteArray(1 + (width + 7) / 8)
    val pixels = ByteArrayOutputStream().also { output -> DeflaterOutputStream(output).use { deflater -> repeat(height) { deflater.write(line) } } }
    return pngOf(width, height, bits = 1, colours = 0, pixels = pixels.toByteArray())
}

/** A PNG of [width] by [height] pixels, each of so many [bits] for a colour, with its packed [pixels]. */
private fun pngOf(width: Int, height: Int, bits: Byte, colours: Byte, pixels: ByteArray): ByteArray {
    val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val header = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
        .putInt(width).putInt(height)
        .put(bits).put(colours).put(0).put(0).put(0)
        .array()
    return signature + chunk("IHDR", header) + chunk("IDAT", pixels) + chunk("IEND", ByteArray(0))
}

/** One chunk of a PNG: its length, its type, [data] and its check sum. */
private fun chunk(type: String, data: ByteArray): ByteArray {
    val typed = type.toByteArray(Charsets.US_ASCII) + data
    val crc = CRC32().apply { update(typed) }.value
    return ByteBuffer.allocate(4 + typed.size + 4).order(ByteOrder.BIG_ENDIAN)
        .putInt(data.size).put(typed).putInt(crc.toInt())
        .array()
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
