package app.shkriuss.feature.calendar

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import app.shkriuss.feature.calendar.data.SettingsEntity
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.UUID

/**
 * The content of the four record types, byte for byte as
 * docs/apps/calendar/spec.md, "Backup contents", fixes it. A released app
 * must read it for ever: any change of it is a new data version. The record
 * fields travel in the container. Numbers are big-endian. An ID is 16
 * bytes, and 16 zero bytes for `""`. A text is its length in two bytes,
 * unsigned, and then its UTF-8. The name of a time zone has one byte for
 * its length, and is ASCII. A day or a time that is not there is -1, and a
 * reminder that is not there is the smallest 32-bit number.
 *
 * `calendar`: `colour` (1), `shown` (1), then the name.
 *
 * `event`: `calendarId` (16), `allDay` (1), `startDay`, `startMinute`,
 * `endDay` and `endMinute` (4 each), `repeat`, `every` and `weekdays` (1
 * each), `lastDay` (4), the three reminders (4 each), then the time zone,
 * the title, the place and the note.
 *
 * `occurrence`: `eventId` (16), `originalDay` (4), `cancelled` and `allDay`
 * (1 each), the four days and times, the three reminders and the texts as
 * in `event`.
 *
 * `settings`: `showMine`, `showHolidays`, `showFeasts` (1 each).
 */
object CalendarBackupCodec {
    private const val CALENDAR_LENGTH_WITHOUT_NAME = 4
    private const val EVENT_LENGTH_WITHOUT_TEXTS = 59
    private const val OCCURRENCE_LENGTH_WITHOUT_TEXTS = 57
    private const val SETTINGS_LENGTH = 3

    /** [row] as a record of a backup. */
    fun encode(row: Record<*>): BackupRecord = when (row) {
        is CalendarEntity -> BackupRecord(CalendarEntity.TABLE, row.record, content(row))
        is EventEntity -> BackupRecord(EventEntity.TABLE, row.record, content(row))
        is OccurrenceEntity -> BackupRecord(OccurrenceEntity.TABLE, row.record, content(row))
        is SettingsEntity -> BackupRecord(SettingsEntity.TABLE, row.record, content(row))
        else -> error("Calendar has only the four record types")
    }

    private fun content(row: CalendarEntity): ByteArray {
        val name = row.name.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(CALENDAR_LENGTH_WITHOUT_NAME + name.size)
            .put(row.colour.toByte())
            .put(row.shown.toByte())
            .putText(name)
            .array()
    }

    private fun content(row: EventEntity): ByteArray {
        val texts = Texts(row.zone, row.title, row.place, row.note)
        return ByteBuffer.allocate(EVENT_LENGTH_WITHOUT_TEXTS + texts.size)
            .putId(row.calendarId)
            .put(row.allDay.toByte())
            .putInt(row.startDay).putTime(row.startMinute).putInt(row.endDay).putTime(row.endMinute)
            .put(row.repeat.toByte()).put(row.every.toByte()).put(row.weekdays.toByte())
            .putInt(row.lastDay ?: NO_DAY_OR_TIME)
            .putReminder(row.remind1).putReminder(row.remind2).putReminder(row.remind3)
            .putTexts(texts)
            .array()
    }

    private fun content(row: OccurrenceEntity): ByteArray {
        val texts = Texts(row.zone, row.title, row.place, row.note)
        return ByteBuffer.allocate(OCCURRENCE_LENGTH_WITHOUT_TEXTS + texts.size)
            .putId(row.eventId)
            .putInt(row.originalDay)
            .put(row.cancelled.toByte())
            .put(row.allDay.toByte())
            .putInt(row.startDay).putTime(row.startMinute).putInt(row.endDay).putTime(row.endMinute)
            .putReminder(row.remind1).putReminder(row.remind2).putReminder(row.remind3)
            .putTexts(texts)
            .array()
    }

    private fun content(row: SettingsEntity): ByteArray = byteArrayOf(row.showMine.toByte(), row.showHolidays.toByte(), row.showFeasts.toByte())

    /**
     * The calendar, the event, the single date or the settings that [record]
     * holds, with a change number that `takeFromBackup` replaces. It throws
     * [UnreadableBackupException] at anything that Calendar would never have
     * written there (spec, "Backup contents", point 2).
     */
    fun decode(record: BackupRecord): Record<*> {
        // takeFromBackup does not check the form of an ID.
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        if (!record.fields.timesAreWithinLimits) throw UnreadableBackupException("a ${record.type} record with a time outside the limits")
        val content = ByteBuffer.wrap(record.content)
        return when (record.type) {
            CalendarEntity.TABLE -> decodeCalendar(record, content).also { checkLimits(CalendarRules.mayBeTaken(it), record) }
            EventEntity.TABLE -> decodeEvent(record, content).also { checkLimits(CalendarRules.mayBeTaken(it), record) }
            OccurrenceEntity.TABLE -> decodeOccurrence(record, content).also { checkLimits(CalendarRules.mayBeTaken(it), record) }
            SettingsEntity.TABLE -> decodeSettings(record, content).also { checkLimits(CalendarRules.mayBeTaken(it), record) }
            else -> throw UnreadableBackupException("a record of the type ${record.type}")
        }.also { if (content.hasRemaining()) throw wrongLength(record) }
    }

    // The arguments below are read in the order of the bytes.

    private fun decodeCalendar(record: BackupRecord, content: ByteBuffer): CalendarEntity {
        if (content.remaining() < CALENDAR_LENGTH_WITHOUT_NAME) throw wrongLength(record)
        return CalendarEntity(record.fields, NO_CHANGE_NUMBER, colour = content.byte(), shown = content.byte(), name = content.text(record))
    }

    private fun decodeEvent(record: BackupRecord, content: ByteBuffer): EventEntity {
        if (content.remaining() < EVENT_LENGTH_WITHOUT_TEXTS) throw wrongLength(record)
        return EventEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            calendarId = content.id(),
            allDay = content.byte(),
            startDay = content.int,
            startMinute = content.dayOrTime(),
            endDay = content.int,
            endMinute = content.dayOrTime(),
            repeat = content.byte(),
            every = content.byte(),
            weekdays = content.byte(),
            lastDay = content.dayOrTime(),
            remind1 = content.reminder(),
            remind2 = content.reminder(),
            remind3 = content.reminder(),
            zone = content.zone(record),
            title = content.text(record),
            place = content.text(record),
            note = content.text(record),
        )
    }

    private fun decodeOccurrence(record: BackupRecord, content: ByteBuffer): OccurrenceEntity {
        if (content.remaining() < OCCURRENCE_LENGTH_WITHOUT_TEXTS) throw wrongLength(record)
        return OccurrenceEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            eventId = content.id(),
            originalDay = content.int,
            cancelled = content.byte(),
            allDay = content.byte(),
            startDay = content.int,
            startMinute = content.dayOrTime(),
            endDay = content.int,
            endMinute = content.dayOrTime(),
            remind1 = content.reminder(),
            remind2 = content.reminder(),
            remind3 = content.reminder(),
            zone = content.zone(record),
            title = content.text(record),
            place = content.text(record),
            note = content.text(record),
        )
    }

    private fun decodeSettings(record: BackupRecord, content: ByteBuffer): SettingsEntity {
        if (content.remaining() < SETTINGS_LENGTH) throw wrongLength(record)
        return SettingsEntity(record.fields, NO_CHANGE_NUMBER, showMine = content.byte(), showHolidays = content.byte(), showFeasts = content.byte())
    }

    /** The texts of an event or a single date as their bytes. */
    private class Texts(zone: String, title: String, place: String, note: String) {
        /** One byte for each character: a stored name of a time zone is ASCII. */
        val zone: ByteArray = zone.toByteArray(Charsets.US_ASCII)
        val others: List<ByteArray> = listOf(title, place, note).map { it.toByteArray(Charsets.UTF_8) }

        /** Their bytes, without those of their lengths. */
        val size: Int = this.zone.size + others.sumOf { it.size }
    }

    private fun ByteBuffer.putTexts(texts: Texts): ByteBuffer = apply {
        put(texts.zone.size.toByte()).put(texts.zone)
        texts.others.forEach { putText(it) }
    }

    private fun ByteBuffer.putText(text: ByteArray): ByteBuffer = putShort(text.size.toShort()).put(text)

    private fun ByteBuffer.putId(id: String): ByteBuffer {
        val uuid = if (id.isEmpty()) NO_ID else UUID.fromString(id)
        return putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits)
    }

    private fun ByteBuffer.putTime(minute: Int?): ByteBuffer = putInt(minute ?: NO_DAY_OR_TIME)

    private fun ByteBuffer.putReminder(minutes: Int?): ByteBuffer = putInt(minutes ?: NO_REMINDER)

    /** The next byte, unsigned. */
    private fun ByteBuffer.byte(): Int = get().toInt() and BYTE_MASK

    /** The next ID, or `""` for 16 zero bytes. `CalendarRules` refuses one that is no version 4 UUID, and `""` where an ID has to be. */
    private fun ByteBuffer.id(): String = UUID(long, long).let { if (it == NO_ID) "" else it.toString() }

    /** The next number, or null for -1. `CalendarRules` refuses any other negative one. */
    private fun ByteBuffer.dayOrTime(): Int? = int.takeUnless { it == NO_DAY_OR_TIME }

    private fun ByteBuffer.reminder(): Int? = int.takeUnless { it == NO_REMINDER }

    /** The next name of a time zone. A byte that is not ASCII gives a character that `CalendarRules` refuses. */
    private fun ByteBuffer.zone(record: BackupRecord): String {
        val length = if (hasRemaining()) byte() else throw wrongLength(record)
        return String(bytes(length, record), Charsets.ISO_8859_1)
    }

    /** The next text, with its length before it. */
    private fun ByteBuffer.text(record: BackupRecord): String {
        val length = if (remaining() >= Short.SIZE_BYTES) short.toInt() and SHORT_MASK else throw wrongLength(record)
        return try {
            // A new decoder refuses what is not UTF-8. `String` would put U+FFFD in its place.
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes(length, record))).toString()
        } catch (_: CharacterCodingException) {
            throw UnreadableBackupException("a ${record.type} record with a text that is not UTF-8")
        }
    }

    private fun ByteBuffer.bytes(length: Int, record: BackupRecord): ByteArray {
        if (remaining() < length) throw wrongLength(record)
        return ByteArray(length).also { get(it) }
    }

    private fun checkLimits(areKept: Boolean, record: BackupRecord) {
        if (!areKept) throw UnreadableBackupException("a ${record.type} record with a value outside its limits")
    }

    private fun wrongLength(record: BackupRecord) =
        UnreadableBackupException("a ${record.type} record of ${record.content.size} bytes, which is not the length of its fields")

    private val NO_ID = UUID(0, 0)
    private const val NO_DAY_OR_TIME = -1
    private const val NO_REMINDER = Int.MIN_VALUE
    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff
    private const val NO_CHANGE_NUMBER = 0L
}
