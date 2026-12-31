package app.shkriuss.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDateTime
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
 * The names and the rows are worked out in [work], on top of the
 * ViewModel's scope. What is typed is in the [state] at once, on the thread
 * of the press, and its rows follow: a field that shows an older text for a
 * moment would mix up what is typed next. Tests pass
 * `Dispatchers.Unconfined`.
 */
class TimeZoneViewModel(
    now: CalendarNow,
    work: CoroutineContext = Dispatchers.Default,
    locale: () -> Locale = Locale::getDefault,
    zonesOf: (Locale) -> TimeZones = TimeZones::ofThePhone,
) : ViewModel() {
    private data class Dialog(val start: LocalDateTime, val typed: String)

    private val dialog = MutableStateFlow<Dialog?>(null)

    private val screen = MutableStateFlow(TimeZoneScreen())

    /** What the dialog shows. It opens with its first rows. */
    val state: StateFlow<TimeZoneScreen> = screen.asStateFlow()

    init {
        viewModelScope.launch(work) {
            combine(
                now.reading.map { locale() }.distinctUntilChanged().map(zonesOf),
                now.reading.map { it.zone.id }.distinctUntilChanged(),
                dialog,
            ) { zones, phoneZone, open -> show(zones, open, open?.let { zones.rows(phoneZone, it.start, it.typed) }.orEmpty()) }.collect()
        }
    }

    /** Shows [rows], worked out for [open]. Meanwhile the user may have typed on, or closed the dialog. */
    private fun show(zones: TimeZones, open: Dialog?, rows: List<ZoneRow>) = screen.update { shown ->
        val latest = dialog.value
        when {
            latest == null -> TimeZoneScreen(zones)
            // The rows of the text before stay until those of the new one are there.
            latest == open || shown.isOpen -> TimeZoneScreen(zones, isOpen = true, latest.typed, rows)
            // Opened again meanwhile: its own rows come next.
            else -> TimeZoneScreen(zones)
        }
    }

    /** A tap on **Time zone** in the form, whose event starts at [start]. */
    fun open(start: LocalDateTime) {
        dialog.value = Dialog(start, typed = "")
    }

    /** The user typed in **Search time zones**. */
    fun onSearchChange(text: String) {
        dialog.value = dialog.value?.copy(typed = text) ?: return
        screen.update { if (it.isOpen) it.copy(typed = text) else it }
    }

    /** **Cancel**, or a tap on a row, which the form takes. */
    fun close() {
        dialog.value = null
        screen.update { TimeZoneScreen(it.zones) }
    }
}
