package app.shkriuss.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter

/**
 * A small picture drawn in code, as a photo would be: a sky, a sun and a
 * hill. Catalog has no image of its own to show, and needs no bitmap for
 * it. Each [number] has its own sky and hill, so that the photos of a grid
 * differ.
 */
@Composable
internal fun rememberSamplePhoto(number: Int = 0): Painter = remember(number) { SamplePhoto(number) }

/** The sample picture: a sky, a sun and a hill, drawn at any size. */
private class SamplePhoto(number: Int) : Painter() {
    private val sky = Color(SKIES[number % SKIES.size])
    private val hill = Color(HILLS[number % HILLS.size])
    private val sun = Offset(SUN_X[number % SUN_X.size], SUN_Y)

    override val intrinsicSize: Size = Size(PHOTO_SIDE, PHOTO_SIDE)

    override fun DrawScope.onDraw() {
        drawRect(sky)
        drawCircle(Color(SUN), radius = size.minDimension / 6, center = Offset(size.width * sun.x, size.height * sun.y))
        drawCircle(hill, radius = size.minDimension * 0.6f, center = Offset(size.width * (1 - sun.x), size.height * 1.2f))
    }
}

/** The side of the sample picture as drawn by itself, in pixels. Whoever shows it draws it at its own size. */
private const val PHOTO_SIDE = 96f

/** The colours of the sample pictures: their skies, the sun and their hills. */
private val SKIES = listOf(0xFF7EC8E3, 0xFF263859, 0xFFF6F7F9, 0xFFFFAB91, 0xFF90A4AE)
private const val SUN = 0xFFFFD54F
private val HILLS = listOf(0xFF4CAF50, 0xFF17223B, 0xFFCFD8DC, 0xFF6D4C41)

/** Where the sun stands, from the left and from the top. The hill is across from it. */
private val SUN_X = listOf(0.7f, 0.3f, 0.5f)
private const val SUN_Y = 0.3f
