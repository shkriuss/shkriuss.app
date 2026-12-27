package app.shkriuss.feature.calendar

import android.database.SQLException
import app.shkriuss.core.data.AppUndo
import app.shkriuss.core.data.UndoSnackbars
import app.shkriuss.core.data.UndoTurns
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope

/** The snackbars of Calendar (docs/apps/calendar/spec.md, "Screens" and "A write fails"). */
sealed interface CalendarMessage {
    /** "Event added", or with the name of a hidden calendar "Event added to Work, which is not shown." */
    data class EventAdded(
        /** Where it went if that is not shown, or null if it is. */
        val hiddenIn: HiddenCalendar? = null,
    ) : CalendarMessage

    /** "Event deleted", "Date deleted" or "Calendar deleted", by [Undo.action], with **Undo**. */
    data class Deleted(val undo: Undo) : CalendarMessage

    /** "Could not change your events. Try again.": a delete or an Undo that the database refused. */
    data object CouldNotChange : CalendarMessage

    /**
     * "Could not change your events. Try again.", with **Undo**: the
     * database refused the write of a pressed Undo. Its Undo stays open in
     * this snackbar, so it can be pressed again, and nothing is wiped until
     * this snackbar goes, as in Notes.
     */
    data class UndoFailed(val undo: Undo) : CalendarMessage

    /** "Could not save the setting. Try again.": a tick of **Show** that the database refused. */
    data object SettingNotSaved : CalendarMessage

    /** "Calendar keeps 20,000 events. Delete some to add more." */
    data object TooManyEvents : CalendarMessage

    /** "Calendar keeps 20,000 single dates. Delete some events to change more." */
    data object TooManyDates : CalendarMessage
}

/** The [Undo] of a snackbar that offers it, or null. */
val CalendarMessage.offeredUndo: Undo?
    get() = when (this) {
        is CalendarMessage.Deleted -> undo
        is CalendarMessage.UndoFailed -> undo
        else -> null
    }

/**
 * The one snackbar of Calendar, which every screen shares, and the end of
 * its **Undo** (docs/apps/calendar/spec.md, "Deleting and the wipe"). When
 * and how that wipes is in [UndoSnackbars].
 */
typealias CalendarSnackbars = UndoSnackbars<CalendarMessage, Undo>

/** The [CalendarSnackbars] on [repository]. Its writes run in [scope], on [work]. */
fun CalendarSnackbars(repository: CalendarRepository, scope: CoroutineScope, work: CoroutineContext): CalendarSnackbars {
    val undo = CalendarUndo(repository)
    return UndoSnackbars(undo, scope, work).also { undo.turns = it }
}

/** What Calendar itself knows of its **Undo**. */
private class CalendarUndo(private val repository: CalendarRepository) : AppUndo<CalendarMessage, Undo> {
    /** The turns of the snackbars that this belongs to, for the write that follows an Undo. */
    lateinit var turns: UndoTurns

    override fun undoOf(message: CalendarMessage): Undo? = message.offeredUndo

    override fun idsOf(undo: Undo): Set<String> = undo.ids

    override fun couldNotUndo(undo: Undo): CalendarMessage = CalendarMessage.UndoFailed(undo)

    override val couldNotChange: CalendarMessage = CalendarMessage.CouldNotChange

    override suspend fun undo(undo: Undo) {
        repository.undo(undo)
    }

    override suspend fun wipe(undo: Undo, whenWiped: () -> Unit) {
        repository.wipe(undo, whenWiped)
    }

    /**
     * A changed occurrence that lost against another phone's waits while an
     * Undo of that occurrence is open (docs/apps/calendar/spec.md,
     * "Deleting and the wipe", point 6). Now it can go. If the database
     * refuses that, the next start does it.
     */
    override suspend fun afterUndo(undo: Undo) {
        try {
            turns.inTurn { openUndo -> repository.deleteLost(openUndo) }
        } catch (_: SQLException) {
            // The sweep of the next start deletes it. It shows nowhere meanwhile.
        }
    }

    /** docs/apps/calendar/spec.md, "A write fails", the wipe. */
    override val wipesAgainAtNextUndo: Boolean = true
}
