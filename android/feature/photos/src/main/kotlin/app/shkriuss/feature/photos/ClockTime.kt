package app.shkriuss.feature.photos

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The clock time of a photo: a date and a time as a clock showed them where
 * it was taken, with no time zone (docs/apps/photos/spec.md, "The time of a
 * photo"). It is kept as the milliseconds from 1970-01-01 00:00 to that date
 * and time, counted as if there were no time zones. So no photo moves to
 * another day when the phone travels.
 */
object ClockTime {
    /** The first one that a photo can have: 1 January 1800, 00:00. */
    const val FIRST: Long = -5_364_662_400_000L

    /** The last one: the end of the year 9999. */
    const val LAST: Long = 253_402_300_799_999L

    /** True if a photo can have [millis]. */
    fun allows(millis: Long): Boolean = millis in FIRST..LAST

    /** What a clock in [zone] shows at [moment], in milliseconds since 1970 UTC, or null if a photo cannot have it. */
    fun at(moment: Long, zone: ZoneId): Long? = try {
        of(LocalDateTime.ofInstant(Instant.ofEpochMilli(moment), zone))
    } catch (_: DateTimeException) {
        null
    }

    /** [dateTime] as a clock time, or null if a photo cannot have it. */
    fun of(dateTime: LocalDateTime): Long? = dateTime.takeIf { it.year in YEARS }?.toInstant(ZoneOffset.UTC)?.toEpochMilli()

    /** The date and the time of the clock time [millis]. */
    fun dateTimeOf(millis: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC)

    /** The day of the clock time [millis]. */
    fun dayOf(millis: Long): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(millis, DAY))

    /** The years from [FIRST] to [LAST]. The milliseconds of a year far outside them fit in no number. */
    private val YEARS = 1800..9999

    private const val DAY = 24L * 60 * 60 * 1_000
}

/** Where the clock time of a photo comes from. The order of these is what is [stored]: never change it. */
enum class TakenFrom {
    /** The photo holds it. */
    PHOTO,

    /** The photo holds none: it is when the file last changed. */
    FILE,

    /** No time was known: it is when the photo was added. */
    ADDED,

    /** The user set it. */
    USER,
    ;

    /** What the column `takenFrom` holds for it. */
    val stored: Int get() = ordinal

    /** The way back. */
    companion object {
        /** What the column holds as [stored]. Nothing outside 0 to 3 is ever there (`PhotosRules`). */
        fun of(stored: Int): TakenFrom = entries[stored]
    }
}

/** A clock time of a photo, and where it comes from. */
data class TakenTime(
    /** The [ClockTime]. */
    val at: Long,
    /** Where it comes from. */
    val from: TakenFrom,
)
