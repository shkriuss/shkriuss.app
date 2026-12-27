package app.shkriuss.feature.calendar

import app.shkriuss.core.data.RecordFields
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import java.time.DayOfWeek

// How the rows of the database become what the rules and the screens use, and back.
// Each part of an event is written by one function here, so no part can be forgotten when it is saved.

/** The calendar of this row. */
internal fun CalendarEntity.toCalendar(): OwnCalendar =
    OwnCalendar(record.id, name, CalendarColour.ofCode(colour) ?: CalendarColour.BLUE, shown = shown != 0, createdAt = record.createdAt)

/** The event of this row. */
internal fun EventEntity.toItem(): Item = Item(
    id = record.id,
    eventId = record.id,
    changedDay = null,
    calendarId = calendarId,
    title = title,
    place = place,
    note = note,
    timing = timing,
    reminders = listOfNotNull(remind1, remind2, remind3),
    createdAt = record.createdAt,
)

/** The changed occurrence of this row. [eventCalendarId] is the `calendarId` of its event, or null if that is deleted or not stored. */
internal fun OccurrenceEntity.toItem(eventCalendarId: String?): Item = Item(
    id = record.id,
    eventId = eventId,
    changedDay = StoredDays.dateOf(originalDay),
    calendarId = eventCalendarId ?: MY_CALENDAR,
    title = title,
    place = place,
    note = note,
    timing = Timing(spanOf(startDay, startMinute, endDay, endMinute, zone), repeat = null),
    reminders = listOfNotNull(remind1, remind2, remind3),
    createdAt = record.createdAt,
)

/** When the event of this row takes place. */
internal val EventEntity.timing: Timing
    get() = Timing(
        spanOf(startDay, startMinute, endDay, endMinute, zone),
        RepeatKind.ofCode(repeat)?.let { kind ->
            EventRepeat(
                kind = kind,
                every = every,
                weekdays = DayOfWeek.entries.filterTo(HashSet()) { weekdays and CalendarRules.bitOf(it) != 0 },
                lastDay = lastDay?.let(StoredDays::dateOf),
            )
        },
    )

private fun spanOf(startDay: Int, startMinute: Int?, endDay: Int, endMinute: Int?, zone: String): Span = Span(
    StoredDays.dateOf(startDay),
    StoredDays.dateOf(endDay),
    if (startMinute == null || endMinute == null) null else Times(startMinute, endMinute, zone),
)

/** This row with the whole of [timing]. */
internal fun EventEntity.with(timing: Timing): EventEntity = copy(
    allDay = if (timing.span.allDay) 1 else 0,
    startDay = StoredDays.of(timing.span.startDay),
    startMinute = timing.span.times?.startMinute,
    endDay = StoredDays.of(timing.span.endDay),
    endMinute = timing.span.times?.endMinute,
    zone = timing.span.times?.zone.orEmpty(),
    repeat = timing.repeat?.kind?.code ?: CalendarRules.ONCE,
    every = timing.repeat?.every ?: 0,
    weekdays = timing.repeat?.weekdays.orEmpty().sumOf(CalendarRules::bitOf),
    lastDay = timing.repeat?.lastDay?.let(StoredDays::of),
)

/** This row with [reminders], the smallest first. */
internal fun EventEntity.with(reminders: List<Int>): EventEntity {
    requireReminders(reminders)
    return copy(remind1 = reminders.getOrNull(0), remind2 = reminders.getOrNull(1), remind3 = reminders.getOrNull(2))
}

/** This changed occurrence with [span]. */
internal fun OccurrenceEntity.with(span: Span): OccurrenceEntity = copy(
    allDay = if (span.allDay) 1 else 0,
    startDay = StoredDays.of(span.startDay),
    startMinute = span.times?.startMinute,
    endDay = StoredDays.of(span.endDay),
    endMinute = span.times?.endMinute,
    zone = span.times?.zone.orEmpty(),
)

/** This changed occurrence with [reminders], the smallest first. */
internal fun OccurrenceEntity.with(reminders: List<Int>): OccurrenceEntity {
    requireReminders(reminders)
    return copy(remind1 = reminders.getOrNull(0), remind2 = reminders.getOrNull(1), remind3 = reminders.getOrNull(2))
}

private fun requireReminders(reminders: List<Int>) =
    require(reminders.size <= CalendarLimits.MOST_REMINDERS) { "At most ${CalendarLimits.MOST_REMINDERS} reminders" }

/** This event's row with the parts of [edit] that are not null. */
internal fun EventEntity.edited(edit: EventEdit): EventEntity = copy(
    title = edit.title ?: title,
    place = edit.place ?: place,
    note = edit.note ?: note,
    calendarId = edit.calendarId ?: calendarId,
)
    .let { if (edit.timing == null) it else it.with(edit.timing) }
    .let { if (edit.reminders == null) it else it.with(edit.reminders) }

/** This changed occurrence with the parts of [edit] that are not null. It has no calendar and no repeat of its own. */
internal fun OccurrenceEntity.edited(edit: EventEdit): OccurrenceEntity {
    require(edit.calendarId == null && edit.timing?.repeat == null) { "One occurrence has no calendar and no repeat of its own" }
    return copy(title = edit.title ?: title, place = edit.place ?: place, note = edit.note ?: note)
        .let { if (edit.timing == null) it else it.with(edit.timing.span) }
        .let { if (edit.reminders == null) it else it.with(edit.reminders) }
}

/** This record, cancelled or changed, with everything that [other], a record of the same occurrence, holds. */
internal fun OccurrenceEntity.withContentOf(other: OccurrenceEntity): OccurrenceEntity = other.copy(record = record, changeNumber = changeNumber)

/** This record as a changed occurrence that holds what [event] has on its original day: what it starts from when it is changed on its own. */
internal fun OccurrenceEntity.asOccurrenceOf(event: EventEntity): OccurrenceEntity =
    copy(cancelled = 0, title = event.title, place = event.place, note = event.note)
        .with(event.timing.span.startingOn(StoredDays.dateOf(originalDay)))
        .with(listOfNotNull(event.remind1, event.remind2, event.remind3))

/** The row of a new event, with the record fields [fields] and the change number [changeNumber]. */
internal fun NewEvent.toRow(fields: RecordFields, changeNumber: Long): EventEntity = EventEntity(
    record = fields,
    changeNumber = changeNumber,
    calendarId = calendarId,
    title = title,
    place = place,
    note = note,
    allDay = 0,
    startDay = 0,
    startMinute = null,
    endDay = 0,
    endMinute = null,
    zone = "",
    repeat = CalendarRules.ONCE,
    every = 0,
    weekdays = 0,
    lastDay = null,
    remind1 = null,
    remind2 = null,
    remind3 = null,
).with(timing).with(reminders)
