package app.shkriuss.core.photos

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where a photo to add comes from (docs/apps/meals/spec.md, "Taking a
 * photo" and "Choosing photos"). The app keeps no lasting permission: it
 * reads the image once, when its photo is made.
 */
interface PhotoSource {
    /** True for a capture file of the camera, false for a photo the photo picker gave. The words of a failed read differ. */
    val fromCamera: Boolean

    /**
     * True if the source holds nothing, as a capture file that the camera
     * left empty: then nothing is added (spec, "Taking a photo", point 5).
     */
    fun isEmpty(): Boolean

    /** The source for Android's `ImageDecoder`. It is read only when the image is decoded. */
    fun decoderSource(): ImageDecoder.Source
}

/** The photo that the system camera wrote into [capture]. That file is removed once the photo is made. */
class CapturedPhoto(val capture: CaptureFile) : PhotoSource {
    override val fromCamera: Boolean = true

    override fun isEmpty(): Boolean = !capture.file.isFile || capture.file.length() == 0L

    override fun decoderSource(): ImageDecoder.Source = ImageDecoder.createSource(capture.file)
}

/**
 * A photo that Android's photo picker gave, as a `content:` address of
 * another app's provider (spec, "Choosing photos", point 1). It is read
 * through [resolver].
 */
class PickedPhoto(private val resolver: ContentResolver, private val uri: Uri) : PhotoSource {
    override val fromCamera: Boolean = false

    override fun isEmpty(): Boolean = false

    override fun decoderSource(): ImageDecoder.Source = ImageDecoder.createSource(resolver, uri)
}

/** What every stored photo is, in every app (docs/apps/meals/spec.md, "Limits, defaults and units"). */
object StoredPhoto {
    /** An image to add with more pixels than this is refused. */
    const val MOST_PIXELS: Long = 200_000_000L

    /** The longer side of a stored photo, in pixels, at most. */
    const val LONGER_SIDE: Int = 2_048

    /** The quality of the JPEG of a stored photo. */
    const val JPEG_QUALITY: Int = 85

    /** The largest stored photo, in bytes. At 2,048 pixels a JPEG never reaches it. */
    const val MOST_BYTES: Long = 10_000_000L
}

/** What making the stored photo gave (docs/apps/meals/spec.md, "Making the stored photo"). */
sealed interface Made {
    /** The stored photo: a JPEG of [jpeg]'s bytes, at most 2,048 pixels on its longer side, with nothing of the original but its pixels. */
    class Photo(val jpeg: ByteArray) : Made

    /** The source holds nothing, as a capture file that the camera left empty. */
    data object Nothing : Made

    /** The image is too large: more than 200 million pixels, too large to hold, or a JPEG over 10,000,000 bytes. */
    data object TooLarge : Made

    /** Android cannot decode the image. */
    data object CannotDecode : Made

    /** The source could not be read now, as when Android stopped the app and the picker's grant went. */
    data object ReadFailed : Made
}

/**
 * Makes the stored photo from an image: Android's `ImageDecoder` reads it
 * and turns it upright by its orientation, at a size whose longer side is
 * at most 2,048 pixels, keeping the shape and never enlarging it, in sRGB;
 * transparent parts become white, and of an animation the first frame is
 * kept. Then `Bitmap.compress` writes a JPEG at quality 85 into memory.
 * Nothing of the original but its pixels is kept: no place, time, camera,
 * comment, thumbnail or gain map (docs/apps/meals/spec.md, "Making the stored
 * photo"). The decoded image is dropped once the JPEG is written.
 */
object PhotoMaker {
    /** Makes the stored photo from [source]. It holds the decoded image in memory while it works. */
    fun make(source: PhotoSource): Made {
        if (source.isEmpty()) return Made.Nothing
        val decoded = try {
            decode(source)
        } catch (_: TooManyPixels) {
            return Made.TooLarge
        } catch (decode: ImageDecoder.DecodeException) {
            // A source that failed as it was read is a read that failed; anything else is an image Android cannot read.
            return if (decode.error == ImageDecoder.DecodeException.SOURCE_EXCEPTION) Made.ReadFailed else Made.CannotDecode
        } catch (_: IOException) {
            return Made.ReadFailed
        } catch (_: SecurityException) {
            return Made.ReadFailed
        } catch (_: OutOfMemoryError) {
            return Made.TooLarge
        } catch (_: RuntimeException) {
            // ImageDecoder refuses some broken images with an unchecked exception of its own.
            return Made.CannotDecode
        }
        return try {
            val jpeg = jpegOf(decoded)
            when {
                jpeg == null -> Made.CannotDecode
                jpeg.size > StoredPhoto.MOST_BYTES -> Made.TooLarge
                else -> Made.Photo(jpeg)
            }
        } catch (_: OutOfMemoryError) {
            Made.TooLarge
        } finally {
            decoded.recycle()
        }
    }

    /** Decodes [source] at the size of the stored photo, upright, in sRGB, in memory the app can read. */
    private fun decode(source: PhotoSource): Bitmap =
        ImageDecoder.decodeBitmap(source.decoderSource()) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            if (width.toLong() * height > StoredPhoto.MOST_PIXELS) throw TooManyPixels()
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val longer = max(width, height)
            if (longer > StoredPhoto.LONGER_SIDE) {
                val scale = StoredPhoto.LONGER_SIDE.toDouble() / longer
                decoder.setTargetSize(
                    (width * scale).roundToInt().coerceIn(1, StoredPhoto.LONGER_SIDE),
                    (height * scale).roundToInt().coerceIn(1, StoredPhoto.LONGER_SIDE),
                )
            }
        }

    /** The JPEG of [image], on white where it is transparent, or null if Android wrote none. */
    private fun jpegOf(image: Bitmap): ByteArray? {
        val opaque = if (image.hasAlpha()) onWhite(image) else image
        // An "Ultra HDR" photo holds a gain map: a second, smaller image of the same scene. Android reads it with the
        // photo and would write it into the JPEG, with its own metadata. It can still show what an editor covered.
        opaque.gainmap = null
        try {
            val output = ByteArrayOutputStream()
            return if (opaque.compress(Bitmap.CompressFormat.JPEG, StoredPhoto.JPEG_QUALITY, output)) output.toByteArray() else null
        } finally {
            if (opaque !== image) opaque.recycle()
        }
    }

    /** [image] drawn on white, in sRGB, with no transparency left. */
    private fun onWhite(image: Bitmap): Bitmap {
        val opaque = createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888, hasAlpha = false, ColorSpace.get(ColorSpace.Named.SRGB))
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(image, 0f, 0f, null)
        }
        return opaque
    }

    /** An image with more than 200 million pixels, found from its header before it is decoded. */
    private class TooManyPixels : RuntimeException()
}
