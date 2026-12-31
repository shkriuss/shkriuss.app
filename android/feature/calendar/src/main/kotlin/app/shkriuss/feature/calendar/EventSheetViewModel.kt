package app.shkriuss.feature.calendar

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What the event sheet says about the item's own time zone, if anything (docs/apps/calendar/spec.md, "The event sheet", point 2). */
sealed interface OwnZone {
    /** "11:00 – 12:00 in Berlin": the item's zone shows another clock time than the phone. */
    data class OtherTimes(
        /** The name of the item's time zone. */
        val zone: String,
        /** The times there. */
        val times: TimesElsewhere,
    ) : OwnZone

    /** "The time zone Mars/Base is not known to this phone. The times show as they were typed." */
    data class Unknown(
        /** The name of the item's time zone. */
        val zone: String,
    ) : OwnZone
}

/** The dialog that asks which dates are meant, "Edit the event" or "Delete the event". */
enum class WhichDates {
    /** After **Edit**. */
    EDIT,

    /** After **Delete**: "All dates" has under it "This also deletes the dates you changed." */
    DELETE,
}

/** The event sheet (docs/apps/calendar/spec.md, "The event sheet"). */
data class EventSheet(
    /** What it shows, as it is stored now. */
    val opened: OpenedItem,
    /** When it takes place on this phone. */
    val occurrence: Occurrence,
    /** The line about the item's own time zone, or null for none. */
    val ownZone: OwnZone?,
    /** The dialog that is open over the sheet, or null. */
    val asks: WhichDates?,
)

/**
 * The ViewModel of the event sheet, a bottom sheet at every width, which a
 * row of Month or Upcoming opens. It reads what counts for that date after
 * each write. Once it is gone, the sheet and its dialog close (point 6).
 *
 * **Edit** closes the sheet and gives the form that it means to [openForm].
 * **Delete** closes the sheet at once, so a second press does nothing, and
 * offers **Undo** in [snackbars]. It is written in [deletes], a scope that
 * lives as long as the app: the sheet is gone by then, so a delete that
 * waits for other work must not go with the screen.
 *
 * Every other change runs in [work] on top of the ViewModel's scope. Tests
 * pass `Dispatchers.Unconfined`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EventSheetViewModel(
    private val repository: CalendarRepository,
    private val snackbars: CalendarSnackbars,
    now: CalendarNow,
    private val openForm: (FormTarget) -> Unit,
    private val deletes: CoroutineScope,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val open = MutableStateFlow<EventRef?>(null)
    private val asks = MutableStateFlow<WhichDates?>(null)

    /** What is stored for the open sheet, read after each write. */
    private val stored = open.flatMapLatest { ref ->
        if (ref == null) flowOf(null) else repository.opened(ref).map { read -> ref to read }
    }

    /** What the last read that worked gave, and for which sheet. */
    private val shown = MutableStateFlow<Pair<EventRef, OpenedItem>?>(null)

    /** The sheet, while it is open. A tap on a row that was deleted in that moment opens nothing. */
    val state: StateFlow<EventSheet?> = combine(open, shown, asks, now.reading) { ref, read, which, reading ->
        val opened = read?.takeIf { it.first == ref }?.second ?: return@combine null
        val occurrence = Occurrences.of(opened.item, opened.originalDay, opened.calendar, reading.zone)
        EventSheet(opened, occurrence, ownZoneOf(occurrence, reading.zone), which.takeIf { opened.asksWhich })
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch(work) {
            stored.collectLatest { read ->
                val (ref, answer) = read ?: return@collectLatest
                answer.fold(
                    { opened -> if (opened == null) closeIfOpenOn(ref) else shown.value = ref to opened },
                    // A sheet that shows keeps what it shows. One that never opened does not come up later by itself.
                    { if (shown.value?.first != ref) closeIfOpenOn(ref) },
                )
            }
        }
    }

    /** A tap on the row of [occurrence]. While a sheet is open it does nothing. */
    fun open(occurrence: Occurrence) {
        if (open.value != null) return
        asks.value = null
        shown.value = null
        open.value = occurrence.ref
    }

    /** A swipe down, Back or a tap outside. */
    fun close() {
        open.value = null
        asks.value = null
    }

    /** **Edit**: the form, or first the dialog that asks which dates. */
    fun edit() {
        val sheet = state.value ?: return
        if (sheet.opened.asksWhich) asks.value = WhichDates.EDIT else closeAndEdit(FormTarget.Event(sheet.opened.item.eventId), sheet.opened)
    }

    /** **Delete**: deletes the event, or first the dialog that asks which dates. */
    fun delete() {
        val sheet = state.value ?: return
        if (sheet.opened.asksWhich) asks.value = WhichDates.DELETE else closeAndDelete(sheet.opened, all = sheet.opened.event != null)
    }

    /** **Only Mon 16 Nov** in the dialog. It acts on the record that counts now. */
    fun onlyThisDate() = answer { opened, which ->
        when (which) {
            WhichDates.EDIT -> closeAndEdit(FormTarget.Date(opened.item.eventId, opened.originalDay), opened)
            WhichDates.DELETE -> closeAndDelete(opened, all = false)
        }
    }

    /** **All dates** in the dialog. */
    fun allDates() = answer { opened, which ->
        when (which) {
            WhichDates.EDIT -> closeAndEdit(FormTarget.Event(opened.item.eventId), opened)
            WhichDates.DELETE -> closeAndDelete(opened, all = true)
        }
    }

    /** **Cancel** in the dialog: the sheet stays. */
    fun cancelQuestion() {
        asks.value = null
    }

    private fun answer(act: (OpenedItem, WhichDates) -> Unit) {
        val sheet = state.value ?: return
        act(sheet.opened, sheet.asks ?: return)
    }

    /** A changed occurrence whose event is not here has only a form of its own. */
    private fun closeAndEdit(target: FormTarget, opened: OpenedItem) {
        close()
        openForm(if (opened.event == null) FormTarget.Date(opened.item.eventId, opened.originalDay) else target)
    }

    private fun closeAndDelete(opened: OpenedItem, all: Boolean) {
        close()
        val eventId = opened.item.eventId
        // Read where the press arrives: a leave while the delete waits for other work ends its Undo.
        val pressed = snackbars.leaveCount()
        deletes.launch {
            try {
                snackbars.offer(pressed, deleting = eventId) {
                    if (all) {
                        repository.deleteEvent(eventId)?.let(CalendarMessage::Deleted)
                    } else {
                        when (val deleted = repository.deleteDate(eventId, opened.originalDay)) {
                            is DateDelete.Deleted -> CalendarMessage.Deleted(deleted.undo)
                            DateDelete.Gone -> null
                            DateDelete.TooMany -> CalendarMessage.TooManyDates
                        }
                    }
                }
            } catch (_: SQLException) {
                snackbars.show(CalendarMessage.CouldNotChange)
            }
        }
    }

    private fun closeIfOpenOn(ref: EventRef) {
        if (open.compareAndSet(ref, null)) asks.value = null
    }

    private companion object {
        /** What the sheet says about the own time zone of [occurrence] on a phone in [phone]. */
        fun ownZoneOf(occurrence: Occurrence, phone: ZoneId): OwnZone? {
            val times = occurrence.span.times ?: return null
            val zone = zoneOf(times.zone) ?: return OwnZone.Unknown(times.zone)
            return occurrence.moments.timesIn(zone, than = phone)?.let { OwnZone.OtherTimes(times.zone, it) }
        }
    }
}
