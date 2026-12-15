package app.shkriuss.feature.water

import app.shkriuss.core.data.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The phone's local day and time, from a [Clock] and a time zone. A day
 * starts at midnight on the phone's clock (docs/apps/water/spec.md,
 * "Units", point 11). Tests pass a clock and a zone they control.
 */
class WaterTime(
    private val clock: Clock,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** Now, in milliseconds since 1970. */
    fun nowMillis(): Long = clock.nowMillis()

    /** The local date and time now. */
    fun now(): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), zone())

    /** Today, on the phone's clock, held to the days Water keeps ([dayOf]). */
    fun today(): LocalDate = dayOf(now())

    /**
     * The day that Water gives the local date and time [time]: its date,
     * held to [WATER_DAYS]. A clock before 1970 gives 1970-01-01, and one
     * past the year 9999 gives 9999-12-31 (docs/apps/water/spec.md,
     * "Units", point 12). Every backup and every other phone refuse a
     * drink or a goal on any other day.
     */
    fun dayOf(time: LocalDateTime): LocalDate = time.toLocalDate().heldToWaterDays()

    /** The day that Water gives the moment [millis], in milliseconds since 1970 ([dayOf]). */
    fun dayAt(millis: Long): LocalDate = dayOf(local(millis))

    /** The minute of now, in minutes after midnight. */
    fun minuteNow(): Int = now().let { it.hour * 60 + it.minute }

    /** The local date and time of the moment [millis], in milliseconds since 1970. */
    fun local(millis: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone())

    /** The moment [millis], in milliseconds since 1970, in the phone's time zone. */
    fun zoned(millis: Long): ZonedDateTime = Instant.ofEpochMilli(millis).atZone(zone())

    /** Now, in the phone's time zone. The rule of the next reminder counts from it ([NextReminder]). */
    fun nowZoned(): ZonedDateTime = zoned(clock.nowMillis())

    /** The moment of the local date and time [time], in milliseconds since 1970. A time in a gap of summer time moves forward. */
    fun millisOf(time: LocalDateTime): Long = time.atZone(zone()).toInstant().toEpochMilli()

    /**
     * The moment of the next midnight on the phone's clock after which
     * [today] can change, in milliseconds since 1970. Before 1970, today
     * is 1970-01-01 until its own midnight. Past the year 9999, today
     * stays 9999-12-31, and this is the clock's next midnight.
     */
    fun nextMidnightMillis(): Long {
        val now = now()
        return maxOf(dayOf(now), now.toLocalDate()).plusDays(1).atStartOfDay(zone()).toInstant().toEpochMilli()
    }

    /** How long until the next midnight, in milliseconds, at least one second. */
    fun millisToNextDay(): Long {
        val now = clock.nowMillis()
        return (nextMidnightMillis() - now).coerceAtLeast(MIN_WAIT_MILLIS)
    }

    private companion object {
        const val MIN_WAIT_MILLIS = 1_000L
    }
}

/**
 * The days a record of Water can hold (`intake.day`, `goal.fromDay`):
 * from 1970-01-01, day 0, to 9999-12-31 (docs/apps/water/spec.md, "Data
 * model"). A backup with another day is refused. Without the limit, one
 * record with a far day would make History build a row for every day up
 * to today.
 */
val WATER_DAYS: IntRange = 0..2_932_896

/** This date, or the nearer end of [WATER_DAYS] if it lies outside them. */
fun LocalDate.heldToWaterDays(): LocalDate =
    LocalDate.ofEpochDay(toEpochDay().coerceIn(WATER_DAYS.first.toLong(), WATER_DAYS.last.toLong()))

/** This date as a day of the database: days since 1970-01-01 (`intake.day`, `goal.fromDay`). */
fun LocalDate.asWaterDay(): Int = Math.toIntExact(toEpochDay())

/** The date of a day of the database. */
fun waterDayDate(day: Int): LocalDate = LocalDate.ofEpochDay(day.toLong())
