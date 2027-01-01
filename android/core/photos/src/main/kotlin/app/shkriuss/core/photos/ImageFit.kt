package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How an image of some size goes into a place of [placeWidth] by
 * [placeHeight] pixels: scaled down to fit it when it is larger; with
 * [cover], scaled down to cover it and cut to its middle. It is never
 * enlarged. The photos on the screen and the thumbnails share it.
 */
internal class ImageFit(imageWidth: Int, imageHeight: Int, private val placeWidth: Int, private val placeHeight: Int, private val cover: Boolean) {
    private val scale = run {
        val across = placeWidth.toFloat() / imageWidth
        val down = placeHeight.toFloat() / imageHeight
        if (cover) max(across, down) else min(across, down)
    }

    /** True if the image is larger than the place needs it. */
    val isSmaller: Boolean = scale < 1f

    /** The size of the whole image, scaled down, before it is cut. */
    val width: Int = if (isSmaller) (imageWidth * scale).roundToInt().coerceAtLeast(1) else imageWidth
    val height: Int = if (isSmaller) (imageHeight * scale).roundToInt().coerceAtLeast(1) else imageHeight

    /** What shows of the scaled image: with [cover] the largest part in its middle that has the shape of the place, else all of it. */
    private val part: Rect = if (cover) middle() else Rect(0, 0, width, height)

    private fun middle(): Rect {
        val partWidth = min(width, (height.toLong() * placeWidth / placeHeight).toInt()).coerceAtLeast(1)
        val partHeight = min(height, (width.toLong() * placeHeight / placeWidth).toInt()).coerceAtLeast(1)
        val left = (width - partWidth) / 2
        val top = (height - partHeight) / 2
        return Rect(left, top, left + partWidth, top + partHeight)
    }

    /** Makes [decoder] give the image like this: it then never holds the whole of a large one in memory. */
    fun applyTo(decoder: ImageDecoder) {
        if (isSmaller) decoder.setTargetSize(width, height)
        if (cover) decoder.crop = part
    }

    /** [image], the whole one, like this: in sRGB, and on white where it is transparent. */
    fun drawn(image: Bitmap): Bitmap {
        val target = createBitmap(part.width(), part.height(), Bitmap.Config.ARGB_8888, hasAlpha = false, ColorSpace.get(ColorSpace.Named.SRGB))
        val canvas = Canvas(target)
        canvas.drawColor(Color.WHITE)
        canvas.translate(-part.left.toFloat(), -part.top.toFloat())
        canvas.drawBitmap(image, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        return target
    }
}
