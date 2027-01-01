package app.shkriuss.feature.photos

import app.shkriuss.feature.photos.data.AlbumSquare
import app.shkriuss.feature.photos.data.PhotoSquare
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The days of the timeline, **Go to a date**, and the order of the albums (docs/apps/photos/spec.md, "Photos, the timeline" and "Albums"). */
@RunWith(RobolectricTestRunner::class)
class PhotosListsTest {
    private fun daysOf(vararg times: String) = PhotoDays(times.map { PhotoSquare(it, "image/jpeg", 5, clockTime(it)) })

    @Test
    fun eachDayHasItsPhotosInTheirOrder() {
        val times = arrayOf("2026-12-24T14:05:00", "2026-12-24T00:00:00", "2026-12-23T23:59:59", "1969-12-31T10:00:00", "1969-12-31T09:00:00")
        assertEquals(
            listOf("2026-12-24" to times.slice(0..1), "2026-12-23" to times.slice(2..2), "1969-12-31" to times.slice(3..4)),
            daysOf(*times).days.map { day -> day.date.toString() to day.photos.map { it.id } },
        )
        assertEquals(emptyList<PhotoDay>(), daysOf().days)
    }

    @Test
    fun goToADateFindsThatDayOrTheNextOlderOneOrTheOldest() {
        val days = daysOf("2026-12-24T14:05:00", "2026-12-20T10:00:00", "2026-11-01T10:00:00")
        mapOf(
            "2026-12-24" to 0,
            "2026-12-20" to 1,
            "2026-11-01" to 2,
            "2027-01-01" to 0,
            "2026-12-23" to 1,
            "2026-12-21" to 1,
            "2026-12-19" to 2,
            "1800-01-01" to 2,
        ).forEach { (date, index) -> assertEquals(date, index, days.goTo(LocalDate.parse(date))) }
        assertNull(daysOf().goTo(LocalDate.parse("2026-12-24")))
    }

    @Test
    fun theAlbumsAreInTheOrderOfTheLanguageAndThenOfTheirIds() {
        // They come in the reverse order of their `id`s.
        fun order(language: Locale, vararg names: String) =
            AlbumOrder(language).inOrder(names.mapIndexed { number, name -> AlbumSquare("$number", name, 0, null) }.reversed()).map { it.name to it.id }
        assertEquals(listOf("apple", "Öl", "Zug"), order(Locale.GERMAN, "Zug", "Öl", "apple").map { it.first })
        assertEquals("Swedish has its Ö after Z", listOf("apple", "Zug", "Öl"), order(Locale.forLanguageTag("sv"), "Zug", "Öl", "apple").map { it.first })
        assertEquals(listOf("Trips" to "0", "Trips" to "1", "Trips" to "2"), order(Locale.ENGLISH, "Trips", "Trips", "Trips"))
    }
}
