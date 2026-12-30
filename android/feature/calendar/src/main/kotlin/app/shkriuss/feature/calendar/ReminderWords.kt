package app.shkriuss.feature.calendar

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import app.shkriuss.core.design.shkDateTimeFormatter
import java.text.NumberFormat
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The words of a reminder's notification (docs/apps/calendar/spec.md, "The
 * notification"), in the phone's language and with its 12-hour or 24-hour
 * clock. Every time in them is on the phone's clock, in the zone it is in
 * now.
 */
internal class ReminderWords(private val resources: Resources, private val locale: Locale, is24Hour: Boolean) {
    private val timeOfDay = formatter(if (is24Hour) "Hm" else "hm")

    /**
     * When [occurrence] is, seen from [now], the moment the reminder shows,
     * and its place after it: "Tomorrow, 14:00 · Room 2".
     */
    fun text(occurrence: Occurrence, now: CalendarClock): String {
        val whenItIs = if (occurrence.span.allDay) allDay(occurrence.span, now.local.toLocalDate()) else timed(occurrence.moments, now)
        val place = occurrence.item.place
        return if (place.isEmpty()) whenItIs else resources.getString(R.string.calendar_reminder_and_place, whenItIs, place)
    }

    /** The label of the button: "Snooze 10 min". */
    fun snooze(minutes: Int): String =
        resources.getQuantityString(R.plurals.calendar_reminder_snooze, minutes, NumberFormat.getIntegerInstance(locale).format(minutes))

    /** An all-day event is on its dates everywhere, so only the date on the phone counts. */
    private fun allDay(span: Span, today: LocalDate): String = when {
        today < span.startDay && span.startDay == today.plusDays(1) -> resources.getString(R.string.calendar_reminder_tomorrow)
        today < span.startDay -> date(span.startDay, today)
        today > span.endDay -> resources.getString(R.string.calendar_reminder_missed, date(span.startDay, today))
        today == span.startDay -> resources.getString(R.string.calendar_reminder_today)
        else -> resources.getString(R.string.calendar_reminder_since, date(span.startDay, today))
    }

    private fun timed(moments: Moments, now: CalendarClock): String {
        val today = now.local.toLocalDate()
        val start = LocalDateTime.ofInstant(moments.start, now.zone)
        return when {
            now.now < moments.start ->
                if (start.toLocalDate() == today.plusDays(1)) {
                    dayAndTime(resources.getString(R.string.calendar_reminder_tomorrow), start.toLocalTime())
                } else {
                    timeAndPerhapsDate(start, today)
                }
            now.now < moments.start + FIRST_MINUTE -> resources.getString(R.string.calendar_reminder_now)
            now.now < moments.end -> resources.getString(R.string.calendar_reminder_started, timeAndPerhapsDate(start, today))
            else -> resources.getString(R.string.calendar_reminder_missed, timeAndPerhapsDate(start, today))
        }
    }

    /** "14:00", or "Fri 20 Nov, 14:00" when that is not [today]. */
    private fun timeAndPerhapsDate(at: LocalDateTime, today: LocalDate): String =
        if (at.toLocalDate() == today) timeOfDay.format(at) else dayAndTime(date(at.toLocalDate(), today), at.toLocalTime())

    private fun dayAndTime(day: String, time: LocalTime): String = resources.getString(R.string.calendar_reminder_day_and_time, day, timeOfDay.format(time))

    /** "Fri 20 Nov", with the year when it is not this year. */
    private fun date(day: LocalDate, today: LocalDate): String = formatter(if (day.year == today.year) "EEEdMMM" else "EEEdMMMy").format(day)

    /** Android's pattern for the parts in [skeleton], in the order and with the signs of the language. */
    private fun formatter(skeleton: String): DateTimeFormatter = shkDateTimeFormatter(locale, skeleton)

    companion object {
        private val FIRST_MINUTE: Duration = Duration.ofMinutes(1)

        /** The words as the phone of [context] shows them now. The user can change the language and the clock at any moment. */
        fun of(context: Context): ReminderWords =
            ReminderWords(context.resources, context.resources.configuration.locales[0], DateFormat.is24HourFormat(context))
    }
}
