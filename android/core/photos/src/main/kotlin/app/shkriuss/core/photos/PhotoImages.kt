package app.shkriuss.core.photos

import android.database.SQLException
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.StreamReader
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What became of a photo that was to be shown ([PhotoImages.imageOf]). A
 * read that failed for a moment is never taken for damage: the words for
 * a damaged photo ask the user to remove it.
 */
sealed interface PhotoImage {
    /** The photo, decoded in memory. */
    data class Shown(val bitmap: Bitmap) : PhotoImage

    /** It cannot be opened, and [state] says why. */
    data class CannotOpen(val state: FileState) : PhotoImage

    /** It could not be read or decoded just now, for example because the storage failed or the memory was short. Another try may show it. */
    data object NotNow : PhotoImage
}

/**
 * The images of the photos that [reader] reads, each decrypted and decoded
 * in memory for the place that shows it. Nothing of it is written
 * anywhere.
 */
class PhotoImages(private val reader: StreamReader, private val work: CoroutineContext) {
    /** One image at a time, so that a form full of photos never holds several large ones in memory at once. */
    private val decoding = Mutex()

    /**
     * The photo [id] of [size] bytes, decoded in memory, scaled down to
     * fit a place of [width] by [height] pixels when it is larger, as the
     * photo view shows it; with [cover], scaled down to cover that place
     * and cut to its middle, as a row or a square of the form shows it.
     * One image is decoded at a time. The screens hold it only while they
     * show it (docs/apps/meals/spec.md, "The photo view",
     * point 3).
     */
    suspend fun imageOf(id: String, size: Long, width: Int, height: Int = width, cover: Boolean = false): PhotoImage = withContext(work) {
        when {
            size !in 1..StoredPhoto.MOST_BYTES -> PhotoImage.CannotOpen(FileState.DAMAGED)
            width <= 0 || height <= 0 -> PhotoImage.NotNow
            else -> decoding.withLock { decodeNow(id, size.toInt(), width, height, cover) }
        }
    }

    /** The image of [imageOf], or null when there is none, for a row and a square of the form: they show no words for it. */
    suspend fun decode(id: String, size: Long, width: Int, height: Int = width, cover: Boolean = false): Bitmap? =
        (imageOf(id, size, width, height, cover) as? PhotoImage.Shown)?.bitmap

    private suspend fun decodeNow(id: String, size: Int, placeWidth: Int, placeHeight: Int, cover: Boolean): PhotoImage {
        val bytes = try {
            reader.open(id).use { photo -> readExactly(photo, size) ?: null.also { photo.foundDamage() } }
        } catch (_: IOException) {
            // Also a BlobException, which is one.
            null
        } catch (_: SQLException) {
            return PhotoImage.NotNow
        } catch (_: OutOfMemoryError) {
            return PhotoImage.NotNow
        } ?: return notRead(id, size)
        return try {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                val height = info.size.height
                val across = placeWidth.toFloat() / width
                val down = placeHeight.toFloat() / height
                val scale = if (cover) max(across, down) else min(across, down)
                val shownWidth = if (scale < 1f) (width * scale).roundToInt().coerceAtLeast(1) else width
                val shownHeight = if (scale < 1f) (height * scale).roundToInt().coerceAtLeast(1) else height
                if (scale < 1f) decoder.setTargetSize(shownWidth, shownHeight)
                if (cover) decoder.crop = middleOf(shownWidth, shownHeight, placeWidth, placeHeight)
            }
            PhotoImage.Shown(bitmap)
        } catch (_: IOException) {
            // The bytes are all there and as they were stored: what the decoder refuses is the photo itself.
            PhotoImage.CannotOpen(FileState.DAMAGED)
        } catch (_: RuntimeException) {
            // ImageDecoder refuses some broken images with an unchecked exception of its own.
            PhotoImage.CannotOpen(FileState.DAMAGED)
        } catch (_: OutOfMemoryError) {
            PhotoImage.NotNow
        }
    }

    /** A read of the photo [id] did not give it: its state says why, or, if it can be opened, that the read only failed for a moment. */
    private suspend fun notRead(id: String, size: Int): PhotoImage = try {
        val state = reader.stateOf(id, size.toLong())
        if (state == FileState.READY) PhotoImage.NotNow else PhotoImage.CannotOpen(state)
    } catch (_: SQLException) {
        PhotoImage.NotNow
    }

    private companion object {
        /**
         * The largest part in the middle of an image of [width] by [height]
         * pixels that has the shape of a place of [placeWidth] by
         * [placeHeight]: what a place that the image covers shows of it.
         */
        fun middleOf(width: Int, height: Int, placeWidth: Int, placeHeight: Int): Rect {
            val partWidth = min(width, (height.toLong() * placeWidth / placeHeight).toInt()).coerceAtLeast(1)
            val partHeight = min(height, (width.toLong() * placeHeight / placeWidth).toInt()).coerceAtLeast(1)
            val left = (width - partWidth) / 2
            val top = (height - partHeight) / 2
            return Rect(left, top, left + partWidth, top + partHeight)
        }

        /** The [size] bytes of [input], in one array of that size, or null when it holds fewer or more: such a photo is damaged. */
        fun readExactly(input: InputStream, size: Int): ByteArray? {
            val bytes = ByteArray(size)
            var read = 0
            while (read < size) {
                val count = input.read(bytes, read, size - read)
                if (count < 0) return null
                read += count
            }
            return if (input.read() < 0) bytes else null
        }
    }
}
