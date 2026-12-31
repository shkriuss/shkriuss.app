package app.shkriuss.core.design

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the screen draws in [bounds], in software, on the background of the
 * light theme. Not captureToImage:
 * after other test classes in the same run, that sometimes gave a part
 * without what it draws on a canvas.
 */
internal fun AndroidComposeTestRule<*, ComponentActivity>.drawnIn(bounds: Rect): PixelMap {
    waitForIdle()
    lateinit var drawn: Bitmap
    runOnUiThread {
        val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        drawn = Bitmap.createBitmap(bounds.width.roundToInt(), bounds.height.roundToInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(drawn)
        // Otherwise a dimmed colour keeps its full value, on nothing.
        canvas.drawColor(LightShkColors.background.toArgb())
        canvas.translate(-bounds.left, -bounds.top)
        content.draw(canvas)
    }
    return drawn.asImageBitmap().toPixelMap()
}

/** The smallest box around every pixel in [color], or null when there is none. */
internal fun PixelMap.boxOf(color: Color): Rect? {
    val found = (0 until height).flatMap { y -> (0 until width).filter { x -> this[x, y].isAbout(color) }.map { x -> x to y } }
    if (found.isEmpty()) return null
    return Rect(
        left = found.minOf { it.first }.toFloat(),
        top = found.minOf { it.second }.toFloat(),
        right = found.maxOf { it.first } + 1f,
        bottom = found.maxOf { it.second } + 1f,
    )
}

/** Whether this is [other], give or take two steps in each channel. */
internal fun Color.isAbout(other: Color): Boolean =
    abs(red - other.red) <= STEP && abs(green - other.green) <= STEP && abs(blue - other.blue) <= STEP

private const val STEP = 2f / 255f
