package app.shkriuss.core.sync

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * The times and spans that the line of the section "Sync" shows
 * (docs/apps/water/spec.md, "The line", points 1 and 5): times in the
 * phone's 12-hour or 24-hour format, dates in its language, and numbers
 * in its format.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class SyncLineFormat(
    private val resources: Resources,
    private val locale: Locale,
    private val is24Hour: Boolean,
) {
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val clock = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hm"), locale)
    private val shortDate = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale)
    private val shortDateWithYear = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMMy"), locale)

    /** The time of day of [at]: "14:05", or "2:05 PM". */
    fun timeOf(at: LocalDateTime): String = clock.format(at.toLocalTime())

    /**
     * When the app last synced, from [today]: "today at 14:05", "yesterday
     * at 09:10", or "on Mon, 16 Nov", with the year only when it is not
     * this year.
     */
    fun syncedWhen(at: LocalDateTime, today: LocalDate): String {
        val day = at.toLocalDate()
        return when (day) {
            today -> resources.getString(R.string.appsync_today_at, timeOf(at))
            today.minusDays(1) -> resources.getString(R.string.appsync_yesterday_at, timeOf(at))
            else -> resources.getString(R.string.appsync_on_day, if (day.year == today.year) shortDate.format(day) else shortDateWithYear.format(day))
        }
    }

    /**
     * How far off the phone's clock is, from [offsetMillis] of either sign:
     * whole minutes, rounded up, below 2 hours; whole hours below 2 days;
     * then whole days. "7 minutes", "2 hours".
     */
    fun clockOff(offsetMillis: Long): String {
        val off = abs(offsetMillis)
        val minutes = maxOf(1, (off + MINUTE_MILLIS - 1) / MINUTE_MILLIS)
        if (minutes < 2 * MINUTES_PER_HOUR) return quantity(R.plurals.appsync_minutes, minutes)
        // From 2 hours on, also for what rounds up to 120 minutes.
        val hours = maxOf(2, off / HOUR_MILLIS)
        if (hours < 2 * HOURS_PER_DAY) return quantity(R.plurals.appsync_hours, hours)
        return quantity(R.plurals.appsync_days, off / DAY_MILLIS)
    }

    private fun quantity(plurals: Int, count: Long): String =
        resources.getQuantityString(plurals, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), numbers.format(count))

    private companion object {
        const val MINUTES_PER_HOUR = 60
        const val HOURS_PER_DAY = 24
        const val MINUTE_MILLIS = 60_000L
        const val HOUR_MILLIS = 60 * MINUTE_MILLIS
        const val DAY_MILLIS = 24 * HOUR_MILLIS
    }
}

/** A [SyncLineFormat] for the phone's language and clock now. It is made again when they change. */
@Composable
internal fun rememberSyncLineFormat(): SyncLineFormat {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    return remember(resources, locale, is24Hour) { SyncLineFormat(resources, locale, is24Hour) }
}
