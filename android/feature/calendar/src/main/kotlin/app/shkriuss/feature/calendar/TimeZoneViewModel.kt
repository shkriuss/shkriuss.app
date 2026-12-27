package app.shkriuss.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDateTime
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

/** What the time zone dialog shows, and the names of time zones for the form and the sheet (docs/apps/calendar/spec.md, "The time zone dialog"). */
data class TimeZoneScreen(
    /** The names of the time zones, or null until they are read. */
    val zones: TimeZones? = null,
    /** True while the dialog is open. */
    val isOpen: Boolean = false,
    /** The field **Search time zones**, as typed. */
    val typed: String = "",
    /** The rows. With none: "No time zone matches." */
    val rows: List<ZoneRow> = emptyList(),
)

/**
 * The ViewModel of the time zone dialog of the event form. [zonesOf] reads
 * the names that Android has in a language, once for each language; tests
 * pass their own. The form takes the choice itself
 * ([EventFormViewModel.onZoneChange]).
 *
 * The reads run in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class TimeZoneViewModel(
    now: CalendarNow,
    work: CoroutineContext = EmptyCoroutineContext,
    locale: () -> Locale = Locale::getDefault,
    zonesOf: (Locale) -> TimeZones = TimeZones::ofThePhone,
) : ViewModel() {
    private data class Dialog(val start: LocalDateTime, val typed: String)

    private val dialog = MutableStateFlow<Dialog?>(null)

    /** What the dialog shows. */
    val state: StateFlow<TimeZoneScreen> = combine(
        now.reading.map { locale() }.distinctUntilChanged().map(zonesOf),
        now.reading.map { it.zone.id }.distinctUntilChanged(),
        dialog,
    ) { zones, phoneZone, open ->
        if (open == null) TimeZoneScreen(zones) else TimeZoneScreen(zones, isOpen = true, open.typed, zones.rows(phoneZone, open.start, open.typed))
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, TimeZoneScreen())

    /** A tap on **Time zone** in the form, whose event starts at [start]. */
    fun open(start: LocalDateTime) {
        dialog.value = Dialog(start, typed = "")
    }

    /** The user typed in **Search time zones**. */
    fun onSearchChange(text: String) {
        dialog.value = dialog.value?.copy(typed = text)
    }

    /** **Cancel**, or a tap on a row, which the form takes. */
    fun close() {
        dialog.value = null
    }
}
