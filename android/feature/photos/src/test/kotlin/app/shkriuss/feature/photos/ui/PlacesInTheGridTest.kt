package app.shkriuss.feature.photos.ui

import app.shkriuss.feature.photos.PhotoDays
import app.shkriuss.feature.photos.clockTime
import app.shkriuss.feature.photos.data.PhotoSquare
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where **Go to a date** finds a day in the grid, and which day it opens on. */
class PlacesInTheGridTest {
    private fun december(day: Int) = LocalDate.of(2026, 12, day)

    /** What stands above all is at 0. Three photos of the 24th follow, one of the 20th, and two of the 3rd, each day with its heading. */
    private val days = PhotoDays(
        listOf(24, 24, 24, 20, 3, 3).mapIndexed { index, day -> PhotoSquare("$index", "image/jpeg", 5, clockTime("${december(day)}T12:00")) },
    )

    @Test
    fun eachDayIsFoundAtItsHeading() {
        assertEquals(listOf(1, 5, 7), days.days.indices.map(days::placeOf))
    }

    @Test
    fun eachPlaceBelongsToTheDayAboveIt() {
        val expected = listOf(24, 24, 24, 24, 24, 20, 20, 3, 3, 3)
        assertEquals(expected.map(::december), expected.indices.map(days::dayAt))
        assertEquals("The room under the last photo", december(3), days.dayAt(10))
    }
}
