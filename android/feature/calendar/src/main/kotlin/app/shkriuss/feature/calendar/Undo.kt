package app.shkriuss.feature.calendar

import app.shkriuss.feature.calendar.data.OccurrenceEntity

/**
 * What **Undo** acts on: the records of one snackbar, each with the change
 * number that the action's write gave it (docs/apps/calendar/spec.md,
 * "Deleting and the wipe", point 2, and "A press twice or late"). A record
 * changed since then has another change number and stays as it is. When the
 * Undo ends, pressed or not, the records of the action that are still
 * deleted are wiped ([CalendarRepository.wipe]).
 */
class Undo internal constructor(
    /** What the action did. */
    val action: Action,
    /** What it did to each record. */
    internal val steps: List<UndoStep>,
) {
    /** The three actions with **Undo**. */
    enum class Action {
        /** **Delete** of an event, of all its dates, or of the last date it had: "Event deleted". */
        EVENT_DELETED,

        /** **Delete** of only one date: "Date deleted". */
        DATE_DELETED,

        /** **Delete** of a calendar with its events: "Calendar deleted". */
        CALENDAR_DELETED,
    }

    /** The `id` of every record of the action. The sweep leaves them alone while the Undo is open. */
    val ids: Set<String>
        get() = steps.mapTo(HashSet()) { it.id }
}

/** What the action of an [Undo] did to one record, and the change number it gave it. */
internal sealed interface UndoStep {
    val id: String
    val changeNumber: Long

    /**
     * It was marked deleted. Undo brings it back if [comesBack]. A record
     * that did not count, because another one of the same occurrence did,
     * showed nowhere: it stays deleted and is wiped.
     */
    data class Deleted(val table: UndoTable, override val id: String, override val changeNumber: Long, val comesBack: Boolean = true) : UndoStep

    /** A changed occurrence was made a cancelled one, which holds no words. Undo writes back [before], which is kept in memory only. */
    data class Cancelled(override val id: String, override val changeNumber: Long, val before: OccurrenceEntity) : UndoStep {
        /** It holds the user's words, which never go into a log or an error text (CLAUDE.md, hard rule 10). */
        override fun toString(): String = "Cancelled($changeNumber)"
    }

    /** A cancelled occurrence was made. Undo deletes and wipes it. */
    data class Made(override val id: String, override val changeNumber: Long) : UndoStep
}

/** The tables whose records an [Undo] brings back. */
internal enum class UndoTable { CALENDAR, EVENT, OCCURRENCE }
