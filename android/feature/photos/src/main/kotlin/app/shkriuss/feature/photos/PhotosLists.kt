package app.shkriuss.feature.photos

import android.icu.text.Collator
import app.shkriuss.feature.photos.data.AlbumSquare
import app.shkriuss.feature.photos.data.PhotoSquare
import java.time.LocalDate
import java.util.Locale

/** The photos of one day, under its heading. */
class PhotoDay(
    /** The day. */
    val date: LocalDate,
    /** Its photos, the latest first. Never empty. */
    val photos: List<PhotoSquare>,
)

/**
 * The timeline or an open album by day (docs/apps/photos/spec.md, "Photos,
 * the timeline"). [photos] are in the order in which they show, the latest
 * first.
 */
class PhotoDays(photos: List<PhotoSquare>) {
    /** How many photos they are. */
    val count: Int = photos.size

    /** The days that have photos, the latest first. */
    val days: List<PhotoDay> = buildList {
        var start = 0
        while (start < photos.size) {
            val date = ClockTime.dayOf(photos[start].takenAt)
            var end = start + 1
            while (end < photos.size && ClockTime.dayOf(photos[end].takenAt) == date) end++
            add(PhotoDay(date, photos.subList(start, end)))
            start = end
        }
    }

    /**
     * **Go to a date**: where in [days] the day is that shows for [date]. It
     * is that day, or the next older one that has photos, or else the oldest.
     * Null if there are no photos.
     */
    fun goTo(date: LocalDate): Int? {
        // The days go down, so the first one that is not after the date is the nearest.
        val found = days.binarySearch { date.compareTo(it.date) }
        return if (days.isEmpty()) null else (if (found >= 0) found else -found - 1).coerceAtMost(days.lastIndex)
    }
}

/** The order of the albums: by name, as the [language] of the phone orders them, then by `id` (docs/apps/photos/spec.md, "Albums", point 1). */
class AlbumOrder(private val language: Locale) {
    /** [albums] in order. */
    fun inOrder(albums: List<AlbumSquare>): List<AlbumSquare> {
        val collator = Collator.getInstance(language)
        // One key for each name: a collator compares two texts much slower than two keys.
        return albums.map { collator.getCollationKey(it.name) to it }.sortedWith(compareBy({ it.first }, { it.second.id })).map { it.second }
    }
}
