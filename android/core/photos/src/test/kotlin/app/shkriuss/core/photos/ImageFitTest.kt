package app.shkriuss.core.photos

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** How an image goes into a place: the photos on the screen and the thumbnails share it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageFitTest {
    /** Three squares, each [side] wide and high, side by side or one below the other: red, blue and green. */
    private fun threeParts(side: Int, isTall: Boolean): Bitmap =
        createBitmap(if (isTall) side else 3 * side, if (isTall) 3 * side else side).apply {
            listOf(Color.RED, Color.BLUE, Color.GREEN).forEachIndexed { index, part ->
                val at = (index * side).toFloat()
                val length = side.toFloat()
                val (left, top) = if (isTall) 0f to at else at to 0f
                Canvas(this).drawRect(left, top, left + length, top + length, Paint().apply { color = part })
            }
        }

    private fun drawn(image: Bitmap, pixels: Int, cover: Boolean): Bitmap = ImageFit(image.width, image.height, pixels, pixels, cover).drawn(image)

    private fun assertFitsAndCovers(side: Int, isTall: Boolean) {
        val case = "$side, tall: $isTall"
        val image = threeParts(side, isTall)
        val whole = drawn(image, 300, cover = false)
        val length = minOf(300, 3 * side)
        assertEquals(case, if (isTall) length / 3 to length else length to length / 3, whole.width to whole.height)
        val parts = listOf(1, 3, 5).map { if (isTall) whole[length / 6, it * length / 6] else whole[it * length / 6, length / 6] }
        assertEquals(case, listOf(Color.RED, Color.BLUE, Color.GREEN), parts)

        val middle = drawn(image, 100, cover = true)
        val square = minOf(100, side)
        assertEquals(case, square to square, middle.width to middle.height)
        val inside = listOf(2, square / 2, square - 3)
        assertEquals(case, setOf(Color.BLUE), inside.flatMap { x -> inside.map { y -> middle[x, y] } }.toSet())
    }

    @Test
    fun aDrawnImageFitsOrCoversItsPlace() {
        for (side in listOf(50, 100, 400)) {
            assertFitsAndCovers(side, isTall = false)
            assertFitsAndCovers(side, isTall = true)
        }
    }
}
