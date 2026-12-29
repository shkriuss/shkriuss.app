package app.shkriuss.feature.repairs

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale

/**
 * What a notification of Repairs says under its title
 * (docs/apps/repairs/spec.md, "The notification", point 1), in the phone's
 * language and with its 12-hour or 24-hour clock.
 */
internal class ReminderText(private val resources: Resources, private val is24Hour: Boolean) {
    private val language: Locale = resources.configuration.locales[0]

    /** What [alarm] says about a [thing], or about Other with null, whose next one is on [day], at the moment of [phone]. */
    fun of(thing: String?, day: LocalDate, alarm: ReminderAlarm, phone: PhoneReading): String {
        val words = when {
            alarm.endsSnooze -> resources.getString(R.string.repairs_reminder_was_due, dateOf(day, phone.today))
            phone.millis - alarm.atMillis > LATE_AFTER_MILLIS -> resources.getString(R.string.repairs_reminder_missed, whenIt(alarm.atMillis, phone))
            else -> resources.getString(R.string.repairs_reminder_due_today)
        }
        return if (thing == null) words else resources.getString(R.string.repairs_reminder_of_thing, thing, words)
    }

    /** "09:00", or with its date when that is not today. */
    private fun whenIt(atMillis: Long, phone: PhoneReading): String {
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(atMillis), phone.zone)
        val time = written(if (is24Hour) "Hm" else "hm", at)
        if (at.toLocalDate() == phone.today) return time
        return resources.getString(R.string.repairs_reminder_date_and_time, dateOf(at.toLocalDate(), phone.today), time)
    }

    /** "Fri, 24 Dec", with the year when that is not this year. */
    private fun dateOf(day: LocalDate, today: LocalDate): String = written(if (day.year == today.year) "EEEdMMM" else "EEEdMMMy", day)

    /** [value] with the parts of [skeleton], in the order and with the signs that Android has for the language. */
    private fun written(skeleton: String, value: TemporalAccessor): String =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(language, skeleton), language).format(value)

    companion object {
        /** A reminder that shows later than this after its moment was missed. */
        private const val LATE_AFTER_MILLIS = 60_000L

        /** The text as the phone of [context] writes it now. The user can change the language and the clock at any time. */
        fun of(context: Context): ReminderText = ReminderText(context.resources, DateFormat.is24HourFormat(context))
    }
}
