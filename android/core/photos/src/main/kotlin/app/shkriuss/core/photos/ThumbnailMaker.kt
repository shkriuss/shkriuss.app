package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import app.shkriuss.core.photos.files.FileBytes
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max

/** What the thumbnails of an app look like. Its specification says it. */
class ThumbnailLook(
    /** The longer side of a thumbnail, in pixels, at most. */
    val pixels: Int,
    /** True if a thumbnail shows the middle square of the image, false if it shows the whole. */
    val isSquare: Boolean,
    /** A picture with more bytes than this has no thumbnail: it is read into memory. */
    val mostBytesOfAPicture: Long,
) {
    internal fun fit(width: Int, height: Int): ImageFit = ImageFit(width, height, pixels, pixels, cover = isSquare)
}

/**
 * Makes the small picture that is a thumbnail, and decodes it. It holds the
 * pixels and nothing else of the file: no place, no time, no camera and no
 * gain map, which can still show what an editor covered.
 */
internal object ThumbnailMaker {
    private const val QUALITY = 80

    /** All [size] bytes of a picture, or null if there is no memory for them. */
    fun allOf(picture: FileBytes, size: Long): ByteArray? = try {
        ByteArray(size.toInt()).also { DataInputStream(picture.asStream()).readFully(it) }
    } catch (_: OutOfMemoryError) {
        null
    }

    /** The thumbnail of the picture in [bytes], or null if Android cannot decode it. Of an animation it is the first image. */
    fun ofPicture(bytes: ByteArray, look: ThumbnailLook): ByteArray? = ofImage(look) { decoded(bytes, look) }

    /** The picture in [bytes], as large as its thumbnail. Throws if it is too large, and what Android's decoder throws. */
    fun decoded(bytes: ByteArray, look: ThumbnailLook): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            check(width.toLong() * height <= StoredPhoto.MOST_PIXELS) { "Too many pixels" }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            look.fit(width, height).applyTo(decoder)
            // An "Ultra HDR" photo holds a second picture, its gain map. That can be huge in a small photo, and Android does
            // not say its size, so the limit above can't count it. Android decodes none for an app that has a last step of
            // its own. This one changes nothing.
            decoder.setPostProcessor { PixelFormat.UNKNOWN }
        }

    /** The thumbnail of the image that [decode] gives, or null if it gives none or cannot be decoded. */
    fun ofImage(look: ThumbnailLook, decode: () -> Bitmap?): ByteArray? = try {
        decode()?.let { image ->
            val thumbnail = look.fit(image.width, image.height).drawn(image)
            val output = ByteArrayOutputStream()
            if (thumbnail.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, output)) output.toByteArray() else null
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // The decoders of Android refuse some broken files with unchecked exceptions of their own.
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /**
     * The first image of [video], upright, or null if it has none. Android
     * scales down a large one and keeps its shape. The size that is asked for
     * is a square, because the width and the height that the video says are
     * those before its image is turned.
     */
    fun firstImage(video: MediaDataSource, look: ThumbnailLook): Bitmap? = MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(video)
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
        if (width <= 0 || height <= 0) return null
        val fit = look.fit(width, height)
        // Without them some versions of Android give fewer colours.
        val colours = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
        if (fit.isSmaller) {
            val side = max(fit.width, fit.height)
            retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side, colours)
        } else {
            retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, colours)
        }
    }

    /** The thumbnail [webp], at most [pixels] wide and high. */
    fun shown(webp: ByteArray, pixels: Int): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(webp))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            ImageFit(info.size.width, info.size.height, pixels, pixels, cover = false).applyTo(decoder)
        }
    } catch (_: IOException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}
