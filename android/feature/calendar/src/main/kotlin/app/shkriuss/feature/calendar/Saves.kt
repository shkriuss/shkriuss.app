package app.shkriuss.feature.calendar

import java.time.LocalDate

/** What a write that may change nothing did. */
enum class Written {
    /** It wrote the change. */
    WRITTEN,

    /** Nothing changed: nothing was written. */
    NOTHING,

    /** The record is deleted or not stored: nothing was written. */
    GONE,
}

/**
 * Which event, or which of its dates, a sheet, a form or a dialog is about.
 * It names no record of an occurrence, so whatever counts for that date at
 * the moment of a press is what the press acts on (docs/apps/calendar/spec.md,
 * "A press twice or late").
 */
data class EventRef(
    /** The `id` of the event. It may be deleted or not stored: a changed occurrence then stands alone. */
    val eventId: String,
    /** The original day, or null for an event that does not repeat. */
    val originalDay: LocalDate?,
)

/** Where [occurrence][Occurrence] is found again later. */
val Occurrence.ref: EventRef
    get() = EventRef(item.eventId, originalDay.takeUnless { item.changedDay == null && item.timing.repeat == null })

/** One event or one of its dates as it is stored now: what the event sheet and the form open on. */
data class OpenedItem(
    /** What counts: the event, or its changed occurrence. */
    val item: Item,
    /** The original day. For an event that does not repeat, its start day. */
    val originalDay: LocalDate,
    /** The event, or null if it is deleted or not stored: then [item] is a changed occurrence that stands alone. */
    val event: Item?,
    /** The calendar it shows in, or null for My calendar. */
    val calendar: OwnCalendar?,
) {
    /**
     * True if **Edit** and **Delete** ask whether only this date or all are
     * meant: for a repeating event, and for a changed occurrence whose event
     * is here (docs/apps/calendar/spec.md, "The event sheet", point 5).
     */
    val asksWhich: Boolean
        get() = event != null && (item.changedDay != null || event.timing.repeat != null)
}

/** A changed occurrence that a new timing of its event leaves out, as the question named it (docs/apps/calendar/spec.md, "The event form", rule 9). */
class LeftOutDate internal constructor(
    /** The changed occurrence. It holds the date that the question names. */
    val item: Item,
    /** Each record of that date that Save deletes, with its change number: one that changed after the question was asked stays. */
    internal val records: Map<String, Long>,
)

/** The calendar of a new event that Month and Upcoming do not show. */
sealed interface HiddenCalendar {
    /** My calendar, whose name is a string resource. */
    data object Mine : HiddenCalendar

    /** A calendar of the user. */
    data class Own(val calendar: OwnCalendar) : HiddenCalendar
}

/** What a Save of the form did. */
sealed interface Saved {
    /** It wrote the change. */
    data object Stored : Saved

    /** It added the event. */
    data class Added(
        /** The calendar it went to if Month and Upcoming do not show that, or null if they do. */
        val hiddenIn: HiddenCalendar?,
    ) : Saved

    /** Nothing changed: nothing was written. */
    data object NoChange : Saved

    /** The event is deleted, or the occurrence is cancelled or no longer one: nothing was written. */
    data object Gone : Saved

    /** 20,000 events, or 20,000 single dates, are kept: nothing was written. */
    data object TooMany : Saved

    /**
     * The new repeat has no date to show: each was deleted alone, or comes
     * after 31 December 2100. Nothing was written, since the event would
     * show nowhere and could not be opened again (spec, "The event form",
     * rule 14).
     */
    data object NoDateLeft : Saved

    /** Nothing was written yet: the new timing leaves out [dates], and Save asks first (rule 9). */
    class AsksFirst(val dates: List<LeftOutDate>) : Saved

    /**
     * The event was made all day, or no longer all day, elsewhere, and the
     * form changed the timing or the reminders but not both. Nothing was
     * written. The form shows [timing] and [reminders], as they are stored
     * now (rule 8).
     */
    data class ChangedElsewhere(val timing: Timing, val reminders: List<Int>) : Saved
}

/** What **Delete** of one date did. */
sealed interface DateDelete {
    /** It is deleted, and [undo] brings it back. */
    class Deleted(val undo: Undo) : DateDelete

    /** There was no such date any more: nothing was written. */
    data object Gone : DateDelete

    /** 20,000 single dates are kept: nothing was written. */
    data object TooMany : DateDelete
}
