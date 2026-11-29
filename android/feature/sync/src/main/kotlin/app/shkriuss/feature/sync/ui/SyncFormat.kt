package app.shkriuss.feature.sync.ui

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.feature.sync.R
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Every time, size and code that Sync's screens show, and the words
 * TalkBack reads for them (docs/apps/sync/spec.md, "Units" and
 * "TalkBack"). Times are stored in UTC and shown in [zone], in the phone's
 * 12-hour or 24-hour format. Sizes are bytes, in steps of 1,000.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class SyncFormat(
    private val resources: Resources,
    private val locale: Locale,
    private val is24Hour: Boolean,
    private val zone: ZoneId,
) {
    private val clock = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hm"), locale)
    private val dayOfWeek = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale)
    private val dayOfWeekWithYear = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMMy"), locale)
    private val dayMonth = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale)
    private val dayMonthYear = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMy"), locale)
    private val spokenDate = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMMy"), locale)
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val decimals = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }

    private fun dateOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    /** The time of day of [millis]: "14:05", or "2:05 PM". */
    fun time(millis: Long): String = clock.format(Instant.ofEpochMilli(millis).atZone(zone))

    /** When [millis] was, from [now]: "today at 14:05", "yesterday at 09:10", "on Mon 16 Nov", with the year only when it is not this year. */
    fun whenWas(millis: Long, now: Long): String {
        val day = dateOf(millis)
        val today = dateOf(now)
        return when (day) {
            today -> resources.getString(R.string.sync_today_at, time(millis))
            today.minusDays(1) -> resources.getString(R.string.sync_yesterday_at, time(millis))
            else -> resources.getString(R.string.sync_on_day, if (day.year == today.year) dayOfWeek.format(day) else dayOfWeekWithYear.format(day))
        }
    }

    /** Since when, for "Could not reach the server since 14:05.": "14:05", "yesterday at 09:10", or "Mon 16 Nov". */
    fun since(millis: Long, now: Long): String {
        val day = dateOf(millis)
        val today = dateOf(now)
        return when (day) {
            today -> time(millis)
            today.minusDays(1) -> resources.getString(R.string.sync_yesterday_at, time(millis))
            else -> if (day.year == today.year) dayOfWeek.format(day) else dayOfWeekWithYear.format(day)
        }
    }

    /** When a device was added, by the server's clock, as a date: "16 Nov 2026". */
    fun added(millis: Long): String = dayMonthYear.format(dateOf(millis))

    /** The UTC day a device was last seen, as that date, with the year only when it is not this year: "14 Nov". */
    fun seenDay(dayMillis: Long, now: Long): String {
        val day = Instant.ofEpochMilli(dayMillis).atZone(ZoneOffset.UTC).toLocalDate()
        return if (day.year == dateOf(now).year) dayMonth.format(day) else dayMonthYear.format(day)
    }

    /** A date as TalkBack reads it: "16 November 2026". */
    fun dateSpoken(millis: Long): String = spokenDate.format(dateOf(millis))

    /** The UTC day a device was last seen, as TalkBack reads it: "14 November 2026", with no short month to spell out. */
    fun seenDaySpoken(dayMillis: Long): String = spokenDate.format(Instant.ofEpochMilli(dayMillis).atZone(ZoneOffset.UTC).toLocalDate())

    /** A clock that is off by [offset] milliseconds: whole minutes, rounded up, below 2 hours; whole hours below 2 days; then days. */
    fun clockOff(offset: Long): String {
        val off = abs(offset)
        val minutes = (off + MINUTE - 1) / MINUTE
        if (minutes < 2 * MINUTES_PER_HOUR) return quantity(R.plurals.sync_minutes, minutes)
        // From 2 hours on, also for what rounds up to 120 minutes.
        val hours = maxOf(2, off / HOUR)
        if (hours < 2 * HOURS_PER_DAY) return quantity(R.plurals.sync_hours, hours)
        return quantity(R.plurals.sync_days, off / DAY)
    }

    /** [bytes] in steps of 1,000: "120 MB", "1.2 GB". */
    fun size(bytes: Long): String {
        val shown = scaled(bytes)
        return resources.getString(SIZE_UNITS[shown.unit], shown.text)
    }

    /** [bytes] as TalkBack reads it: "120 megabytes", "1.2 gigabytes". */
    fun sizeSpoken(bytes: Long): String {
        val shown = scaled(bytes)
        return resources.getQuantityString(SPOKEN_SIZE_UNITS[shown.unit], shown.whole ?: FRACTION_COUNT, shown.text)
    }

    /** A count in the phone's format: "1,250". */
    fun count(count: Long): String = numbers.format(count)

    /** [code] as TalkBack reads it, one character at a time: "A, B, C, D, 2, 3, 4, 5". */
    fun codeSpoken(code: String): String = code.toList().joinToString(", ")

    private fun quantity(plural: Int, count: Long): String {
        val value = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return resources.getQuantityString(plural, value, numbers.format(count))
    }

    /** A size as shown: its number, the index of its unit, and the number as a whole one, or null when it has a fraction. */
    private class Shown(val text: String, val unit: Int, val whole: Int?)

    /** The number shown and its unit: below 10 with one decimal, else whole. */
    private fun scaled(bytes: Long): Shown {
        var unit = 0
        while (unit < POWERS.lastIndex && bytes >= POWERS[unit + 1]) unit++
        if (unit == 0) return Shown(numbers.format(bytes), 0, bytes.toInt())
        val value = bytes.toDouble() / POWERS[unit]
        // A value that would round to 1,000 is shown in the next unit, as 1.0.
        if (value >= ROUNDS_UP && unit < POWERS.lastIndex) return Shown(decimals.format(1.0), unit + 1, null)
        if (value < 10) return Shown(decimals.format(value), unit, null)
        val rounded = Math.round(value)
        return Shown(numbers.format(rounded), unit, rounded.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val MINUTES_PER_HOUR = 60L
        const val HOURS_PER_DAY = 24L
        const val ROUNDS_UP = 999.5

        /** A quantity that picks the plural of a number with a fraction, "other" in English. */
        const val FRACTION_COUNT = 2

        val POWERS = longArrayOf(1, 1_000, 1_000_000, 1_000_000_000, 1_000_000_000_000)
        val SIZE_UNITS = intArrayOf(R.string.sync_bytes, R.string.sync_kilobytes, R.string.sync_megabytes, R.string.sync_gigabytes, R.string.sync_terabytes)
        val SPOKEN_SIZE_UNITS = intArrayOf(
            R.plurals.sync_bytes_spoken,
            R.plurals.sync_kilobytes_spoken,
            R.plurals.sync_megabytes_spoken,
            R.plurals.sync_gigabytes_spoken,
            R.plurals.sync_terabytes_spoken,
        )
    }
}

/** The [SyncFormat] of the screen: the phone's language, its 12-hour or 24-hour clock, and the time zone [zone]. */
@Composable
internal fun rememberSyncFormat(zone: ZoneId): SyncFormat {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    return remember(resources, locale, is24Hour, zone) { SyncFormat(resources, locale, is24Hour, zone) }
}
