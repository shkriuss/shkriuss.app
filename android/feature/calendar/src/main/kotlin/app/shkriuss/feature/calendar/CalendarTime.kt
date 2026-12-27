package app.shkriuss.feature.calendar

import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.ScreenClock
import app.shkriuss.core.data.millisToNextMinute
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/** The days a record can hold: from 1 January 1970, day 0, to 31 December 9999, day 2,932,896 (docs/apps/calendar/spec.md, "Table `event`"). */
object StoredDays {
    /** The last day: 31 December 9999. No occurrence ends after it. */
    val LAST: LocalDate = LocalDate.of(9999, 12, 31)

    /** The days as stored, in days since 1970-01-01. */
    val RANGE: IntRange = 0..Math.toIntExact(LAST.toEpochDay())

    /** [day] as stored. Throws [ArithmeticException] for a day far outside every calendar. `CalendarRules` checks the rest. */
    fun of(day: LocalDate): Int = Math.toIntExact(day.toEpochDay())

    /** The stored day [epochDay] as a date. */
    fun dateOf(epochDay: Int): LocalDate = LocalDate.ofEpochDay(epochDay.toLong())
}

/** The days Calendar shows, and that the form can choose. An occurrence outside them shows nowhere (docs/apps/calendar/spec.md, "Limits, defaults and units"). */
object ShownDays {
    /** 1 January 1970. */
    val FIRST: LocalDate = LocalDate.of(1970, 1, 1)

    /** 31 December 2100. */
    val LAST: LocalDate = LocalDate.of(2100, 12, 31)

    /** [day], or the nearer end if it is outside. */
    fun held(day: LocalDate): LocalDate = day.coerceIn(FIRST, LAST)
}

/** The minutes of a day, after midnight. */
val MINUTES_OF_A_DAY: IntRange = 0..1_439

/** The clock time [minute] minutes after midnight. */
fun timeOf(minute: Int): LocalTime = LocalTime.ofSecondOfDay(minute * 60L)

/** The minutes after midnight of this clock time. */
val LocalTime.minuteOfDay: Int
    get() = hour * 60 + minute

/**
 * The time zone named [name], or null if this phone does not know it, as
 * one from a phone with newer data (docs/apps/calendar/spec.md, "Time",
 * point 5).
 */
fun zoneOf(name: String): ZoneId? = try {
    ZoneId.of(name)
} catch (_: DateTimeException) {
    null
}

/** From when to when, as two points in time that are the same on every phone. */
data class Moments(
    /** When it starts. */
    val start: Instant,
    /** When it ends. Never before [start]. The same for one with no length. */
    val end: Instant,
)

/**
 * The moments of this span on a phone in the zone [phone]
 * (docs/apps/calendar/spec.md, "Time"). They are worked out each time and
 * never stored (ADR 0055).
 *
 * All day is from midnight to midnight in the phone's zone. Clock times
 * count in their own zone, or in the phone's if the phone does not know
 * it. A time that the clock jumps over moves later by the jump, and one
 * that happens twice is the first. An end that so falls before its start is
 * at the start.
 */
fun Span.momentsOn(phone: ZoneId): Moments {
    if (times == null) return Moments(startDay.atStartOfDay(phone).toInstant(), endDay.plusDays(1).atStartOfDay(phone).toInstant())
    val zone = zoneOf(times.zone) ?: phone
    val start = momentOf(startDay.atTime(timeOf(times.startMinute)), zone)
    val end = momentOf(endDay.atTime(timeOf(times.endMinute)), zone)
    return Moments(start, maxOf(start, end))
}

/** When something is, as the clock of another place shows it, and where that differs. */
data class TimesElsewhere(
    /** The start there. */
    val start: LocalDateTime,
    /** The end there. */
    val end: LocalDateTime,
    /** True if a date differs too, so that the dates show with the times. */
    val otherDay: Boolean,
)

/** These moments as a clock in [zone] shows them, or null if a clock in [than] shows the same. */
fun Moments.timesIn(zone: ZoneId, than: ZoneId): TimesElsewhere? {
    val there = listOf(start, end).map { it.atZone(zone).toLocalDateTime() }
    val here = listOf(start, end).map { it.atZone(than).toLocalDateTime() }
    if (there == here) return null
    return TimesElsewhere(there[0], there[1], otherDay = there.map { it.toLocalDate() } != here.map { it.toLocalDate() })
}

/** `ZonedDateTime.of` moves a time in a gap later by the gap, and takes the first of a time that happens twice. */
internal fun momentOf(time: LocalDateTime, zone: ZoneId): Instant = ZonedDateTime.of(time, zone).toInstant()

/**
 * What the phone's clock showed at one moment: the moment, and the time
 * zone of that moment. Every rule of Calendar that needs today or the
 * phone's zone reads one, so that it never mixes two readings of the
 * clock.
 */
data class CalendarClock(
    /** The moment, in milliseconds since 1970 UTC. */
    val millis: Long,
    /** The phone's time zone at that moment. */
    val zone: ZoneId,
) {
    /** The moment. */
    val now: Instant
        get() = Instant.ofEpochMilli(millis)

    /** The phone's date and clock time now. */
    val local: LocalDateTime
        get() = LocalDateTime.ofInstant(now, zone)

    /**
     * Today: the phone's date, or the nearer end of the days Calendar shows
     * when the clock is set outside them (docs/apps/calendar/spec.md, "The
     * clock or the time zone changes").
     */
    val today: LocalDate
        get() = ShownDays.held(local.toLocalDate())
}

/**
 * The phone's clock for the screens of Calendar, read again at each whole
 * minute while a screen is there, so today moves at midnight and Upcoming
 * drops what ended.
 */
typealias CalendarNow = ScreenClock<CalendarClock>

/** The [CalendarNow] on [clock]. [scope] lives as long as the app. [zone] and [wait] are the time zone and the pause, which tests pass. */
fun CalendarNow(
    clock: Clock,
    scope: CoroutineScope,
    zone: () -> ZoneId = ZoneId::systemDefault,
    wait: suspend (millis: Long) -> Unit = { delay(it) },
): CalendarNow = ScreenClock(scope, { CalendarClock(clock.nowMillis(), zone()) }, clock::millisToNextMinute, wait)
