package app.shkriuss.feature.calendar

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.isDeleted
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import app.shkriuss.feature.calendar.data.SettingsEntity
import java.time.DayOfWeek

/** The limits of docs/apps/calendar/spec.md, "Limits, defaults and units" and "Data". */
object CalendarLimits {
    /** **New calendar** adds none while this many are not deleted. A restore or sync can bring more. */
    const val MOST_CALENDARS: Int = 20

    /** The form adds no event while this many are not deleted. A restore or sync can bring more. */
    const val MOST_EVENTS: Int = 20_000

    /** No date is changed or cancelled on its own while this many records of shown events are kept. A restore or sync can bring more. */
    const val MOST_SINGLE_DATES: Int = 20_000

    /** The longest name of a calendar, in code points. */
    const val MOST_NAME: Int = 60

    /** The longest title and place, in code points. */
    const val MOST_LINE: Int = 200

    /** The longest note, in code points. */
    const val MOST_NOTE: Int = 2_000

    /** An event ends at most this many days after the day it starts. */
    const val MOST_DAYS: Long = 366

    /** A repeating event ends at most this many days after the day it starts. */
    const val MOST_DAYS_OF_A_REPEAT: Long = 31

    /** Every n-th day, week, month or year. */
    val EVERY: IntRange = 1..99

    /** How many reminders an event can have. */
    const val MOST_REMINDERS: Int = 3

    /** The reminders of an event that is not all day, in minutes before the start: up to four weeks. */
    val REMINDERS: IntRange = 0..40_320

    /** The reminders of an all-day event, in minutes before 00:00 of its first day. A negative one is on that day. */
    val REMINDERS_OF_ALL_DAY: IntRange = -1_439..40_320
}

/** Why a text is refused at Save: the words under its field. */
enum class TextProblem {
    /** "Enter a title." or "Enter a name." A place and a note may be empty. */
    EMPTY,

    /** "Use at most 200 characters.", "A note has at most 2,000 characters." or "A name has at most 60 characters." */
    TOO_LONG,
}

/**
 * A text the user types, of up to [mostCodePoints] characters
 * (docs/apps/calendar/spec.md, "The event form", rule 1). In a text of one
 * line, line breaks and control characters become spaces. In one of
 * several [lines], every line break becomes `\n`, and every other control
 * character goes. Spaces, and line breaks, at both ends go at Save.
 */
class TextRules(private val mostCodePoints: Int, private val mayBeEmpty: Boolean, private val lines: Boolean = false) {
    /** [typed] as the field keeps it. */
    fun typed(typed: String): String =
        if (lines) typed.replace(LINE_BREAK, "\n").replace(CONTROL_BUT_NEW_LINE, "") else typed.replace(LINE_BREAK, " ").replace(CONTROL, " ")

    /** The text as stored: [typed], without the spaces and line breaks at both ends. */
    fun saved(typed: String): String = typed(typed).trim { it in SPACES || it == '\n' }

    /** Why [typed] is refused at Save, or null if it is not. */
    fun problemOf(typed: String): TextProblem? {
        val text = saved(typed)
        return when {
            text.isEmpty() && !mayBeEmpty -> TextProblem.EMPTY
            text.codePointCount(0, text.length) > mostCodePoints -> TextProblem.TOO_LONG
            else -> null
        }
    }

    /** True if [text] is as it is stored, within its limits. */
    fun isStored(text: String): Boolean = text == saved(text) && problemOf(text) == null

    /** The rules of the four texts of Calendar. */
    companion object {
        /** A calendar's name: 1 to 60 code points, one line. */
        val NAME: TextRules = TextRules(CalendarLimits.MOST_NAME, mayBeEmpty = false)

        /** A title: 1 to 200 code points, one line. */
        val TITLE: TextRules = TextRules(CalendarLimits.MOST_LINE, mayBeEmpty = false)

        /** A place: 0 to 200 code points, one line. */
        val PLACE: TextRules = TextRules(CalendarLimits.MOST_LINE, mayBeEmpty = true)

        /** A note: 0 to 2,000 code points, on as many lines as it needs. */
        val NOTE: TextRules = TextRules(CalendarLimits.MOST_NOTE, mayBeEmpty = true, lines = true)

        /** `\r\n`, which is one line break, `\n`, `\r`, and Unicode's line and paragraph separators. */
        private val LINE_BREAK = Regex("\\r\\n|[\\n\\r\\u2028\\u2029]")
        private val CONTROL = Regex("\\p{Cc}")
        private val CONTROL_BUT_NEW_LINE = Regex("(?!\\n)\\p{Cc}")

        /**
         * The characters that are spaces: those of Unicode's category "space
         * separator", written out. `trim()` asks Android, and Android 15 and
         * 16 also count U+180E as one. A phone would then refuse in sync, or
         * in a backup, what another phone stored.
         */
        private val SPACES = (listOf('\u0020', '\u00A0', '\u1680', '\u202F', '\u205F', '\u3000') + ('\u2000'..'\u200A')).toSet()
    }
}

/**
 * The limits of every column of the four tables, also the rules that join
 * two columns, the wiped form of each, and which of several records counts
 * (docs/apps/calendar/spec.md, "Data", "The wiped form" and "Every stored
 * value has limits"). The repository never writes a value outside them,
 * and a restore refuses one.
 */
object CalendarRules {
    private val ZONE_NAME = Regex("[A-Za-z0-9/_+:-]{1,64}")
    private val FLAG = 0..1

    /** The bits of a day of the week in `event.weekdays`: Monday 1 to Sunday 64. */
    fun bitOf(day: DayOfWeek): Int = 1 shl day.ordinal

    /** True if [name] can be stored as the name of a time zone, also one that this phone does not know. */
    fun isZoneName(name: String): Boolean = ZONE_NAME.matches(name)

    /** True if the calendar [row] can be stored, not deleted. Its record fields are not checked here. */
    fun isStored(row: CalendarEntity): Boolean =
        TextRules.NAME.isStored(row.name) && CalendarColour.ofCode(row.colour) != null && row.shown in FLAG

    /** True if the event [row] can be stored, not deleted. Its record fields are not checked here. */
    fun isStored(row: EventEntity): Boolean =
        (row.calendarId == MY_CALENDAR || RecordIds.allows(row.calendarId)) &&
            areTexts(row.title, row.place, row.note) &&
            isSpan(
                row.allDay,
                row.startDay,
                row.startMinute,
                row.endDay,
                row.endMinute,
                row.zone,
                mostDays = if (row.repeat == ONCE) CalendarLimits.MOST_DAYS else CalendarLimits.MOST_DAYS_OF_A_REPEAT,
            ) &&
            isRepeat(row) &&
            areReminders(row.allDay, row.remind1, row.remind2, row.remind3)

    /**
     * True if the occurrence [row] can be stored, not deleted: a changed
     * one with content as an event that does not repeat, or a cancelled one
     * with none. Nothing here joins it to its event, since records arrive
     * in any order. Its record fields are not checked here.
     */
    fun isStored(row: OccurrenceEntity): Boolean =
        RecordIds.allows(row.eventId) &&
            row.originalDay in StoredDays.RANGE &&
            when (row.cancelled) {
                0 -> areTexts(row.title, row.place, row.note) &&
                    isSpan(row.allDay, row.startDay, row.startMinute, row.endDay, row.endMinute, row.zone, CalendarLimits.MOST_DAYS) &&
                    areReminders(row.allDay, row.remind1, row.remind2, row.remind3)
                1 -> row == cancelled(row)
                else -> false
            }

    /** True if the settings [row] can be stored. A settings record is never deleted. */
    fun isStored(row: SettingsEntity): Boolean = row.showMine in FLAG && row.showHolidays in FLAG && row.showFeasts in FLAG

    /**
     * True if a restore may take the calendar [row]: its content is within
     * the limits, deleted or not, or it is deleted and exactly in its wiped
     * form. One that is partly wiped is refused (spec, "The wiped form",
     * point 1). Its record fields are not checked here.
     */
    fun mayBeTaken(row: CalendarEntity): Boolean = isStored(row) || (row.record.isDeleted && row == wiped(row))

    /** True if a restore may take the event [row], as for a calendar. */
    fun mayBeTaken(row: EventEntity): Boolean = isStored(row) || (row.record.isDeleted && row == wiped(row))

    /** True if a restore may take the occurrence [row], as for a calendar. */
    fun mayBeTaken(row: OccurrenceEntity): Boolean = isStored(row) || (row.record.isDeleted && row == wiped(row))

    /** True if a restore may take the settings [row]: within the limits and not deleted. Calendar never deletes one. */
    fun mayBeTaken(row: SettingsEntity): Boolean = isStored(row) && !row.record.isDeleted

    /** [row] in its wiped form (spec, "The wiped form"). The record fields stay. */
    fun wiped(row: CalendarEntity): CalendarEntity = row.copy(name = "", colour = 0, shown = 0)

    /** [row] in its wiped form (spec, "The wiped form"). The record fields stay. */
    fun wiped(row: EventEntity): EventEntity = row.copy(
        calendarId = "",
        title = "",
        place = "",
        note = "",
        allDay = 0,
        startDay = 0,
        startMinute = null,
        endDay = 0,
        endMinute = null,
        zone = "",
        repeat = ONCE,
        every = 0,
        weekdays = 0,
        lastDay = null,
        remind1 = null,
        remind2 = null,
        remind3 = null,
    )

    /** [row] in its wiped form (spec, "The wiped form"). The record fields stay. */
    fun wiped(row: OccurrenceEntity): OccurrenceEntity = cancelled(row).copy(eventId = "", originalDay = 0, cancelled = 0)

    /** [row] as a cancelled occurrence: it names its event and its original day, and holds nothing else. */
    fun cancelled(row: OccurrenceEntity): OccurrenceEntity = row.copy(
        cancelled = 1,
        title = "",
        place = "",
        note = "",
        allDay = 0,
        startDay = 0,
        startMinute = null,
        endDay = 0,
        endMinute = null,
        zone = "",
        remind1 = null,
        remind2 = null,
        remind3 = null,
    )

    /**
     * The settings record in use: not deleted, the newest `updatedAt`, and
     * of two with the same `updatedAt`, the larger `id`, as in Water. Null
     * if there is none: then everything is shown.
     */
    fun settingsInUse(records: List<SettingsEntity>): SettingsEntity? =
        records.filter { !it.record.isDeleted }.maxWithOrNull(compareBy({ it.record.updatedAt }, { it.record.id }))

    /**
     * The record that counts among [records], all of one occurrence: not
     * deleted, the later `updatedAt`, then the larger `id`, on every phone
     * (spec, "One occurrence alone", point 2). Null if none does.
     */
    fun theOneThatCounts(records: List<OccurrenceEntity>): OccurrenceEntity? =
        records.filter { !it.record.isDeleted }.maxWithOrNull(compareBy({ it.record.updatedAt }, { it.record.id }))

    private fun areTexts(title: String, place: String, note: String): Boolean =
        TextRules.TITLE.isStored(title) && TextRules.PLACE.isStored(place) && TextRules.NOTE.isStored(note)

    /** All day has no times and no zone, and anything else has all three. It ends when it starts or later, at most [mostDays] days later. */
    private fun isSpan(allDay: Int, startDay: Int, startMinute: Int?, endDay: Int, endMinute: Int?, zone: String, mostDays: Long): Boolean {
        if (startDay !in StoredDays.RANGE || endDay !in StoredDays.RANGE || endDay - startDay !in 0..mostDays) return false
        return when (allDay) {
            0 -> startMinute != null && startMinute in MINUTES_OF_A_DAY &&
                endMinute != null && endMinute in MINUTES_OF_A_DAY &&
                (startDay < endDay || startMinute <= endMinute) &&
                isZoneName(zone)
            1 -> startMinute == null && endMinute == null && zone.isEmpty()
            else -> false
        }
    }

    /** The parts of a repeat are all there or all missing. A weekly one starts on one of its days, and the last date is not before the start. */
    private fun isRepeat(row: EventEntity): Boolean {
        if (row.repeat == ONCE) return row.every == 0 && row.weekdays == 0 && row.lastDay == null
        val kind = RepeatKind.ofCode(row.repeat) ?: return false
        val startsOn = bitOf(StoredDays.dateOf(row.startDay).dayOfWeek)
        return row.every in CalendarLimits.EVERY &&
            (if (kind == RepeatKind.WEEKLY) row.weekdays in WEEKDAYS && row.weekdays and startsOn != 0 else row.weekdays == 0) &&
            (row.lastDay == null || row.lastDay in row.startDay..StoredDays.RANGE.last)
    }

    /** In order, each once, with no gap, and negative only for all day. */
    private fun areReminders(allDay: Int, first: Int?, second: Int?, third: Int?): Boolean {
        val reminders = listOfNotNull(first, second, third)
        val range = if (allDay == 1) CalendarLimits.REMINDERS_OF_ALL_DAY else CalendarLimits.REMINDERS
        return listOf(first, second, third).take(reminders.size) == reminders &&
            reminders.all { it in range } &&
            reminders.zipWithNext().all { (sooner, later) -> sooner < later }
    }

    /** `event.repeat` of an event that does not repeat. */
    const val ONCE: Int = 0

    /** The values of `event.weekdays` for every week: at least one day. */
    private val WEEKDAYS = 1..127
}
