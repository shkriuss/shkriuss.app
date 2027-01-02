package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.PixelFormat

/**
 * Decodes the picture of [source] in memory the app can read. Every picture
 * goes through here, because each may come from a stranger, who can make a
 * small file that takes gigabytes of memory. [fit] says how large the
 * picture gets, from its width and its height. It may set a last step of
 * its own (`setPostProcessor`), but never take it away: without one,
 * Android decodes the gain map too.
 *
 * It throws [TooManyPixels] for a picture that Android says has more than
 * 210 million pixels, and what `ImageDecoder` throws: also unchecked
 * exceptions of its own, for some broken pictures, and an `OutOfMemoryError`.
 *
 * It does not find every picture that is made to fill the memory. A raw
 * picture or an icon file can hold much more than the size that Android says
 * ("A picture that fills the memory" in docs/architecture/large-files.md).
 */
fun decodePicture(source: ImageDecoder.Source, fit: (decoder: ImageDecoder, width: Int, height: Int) -> Unit): Bitmap =
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val width = info.size.width
        val height = info.size.height
        if (width.toLong() * height > StoredPhoto.MOST_PIXELS) throw TooManyPixels()
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        // An "Ultra HDR" photo holds a second picture, its gain map. That can be huge in a small photo, and Android does
        // not say its size, so the limit above can't count it. Android decodes none for an app that has a last step of
        // its own. This one changes nothing.
        decoder.setPostProcessor { PixelFormat.UNKNOWN }
        fit(decoder, width, height)
    }

/** A picture has more than 210 million pixels, as its header says: it is not decoded. */
class TooManyPixels : RuntimeException("More than 210 million pixels")
