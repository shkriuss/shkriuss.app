package app.shkriuss.feature.calendar

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What the section **Calendars** of Settings shows (docs/apps/calendar/spec.md, "Settings"). */
data class CalendarSettings(
    /** False until the first read of the database is in. */
    val loaded: Boolean = false,
    /** True while the database cannot be read: "Could not open your events." It is read again until that works. */
    val failed: Boolean = false,
    /** The calendars of the user, by name. They show between My calendar and the last two rows. */
    val calendars: List<OwnCalendar> = emptyList(),
    /** The ticks of My calendar, **Georgian public holidays** and **Orthodox feasts**. */
    val groups: ShownGroups = ShownGroups(),
) {
    /** True while a calendar with events can be hidden and is: "Events of a calendar that is not shown still remind." shows. */
    val hidesEvents: Boolean
        get() = !groups.mine || calendars.any { !it.shown }
}

/**
 * The ViewModel of the section **Calendars** of Settings. A tap on a
 * calendar of the user and **New calendar** open the
 * [CalendarDialogViewModel]. Each press on a tick counts, also one that
 * comes before the screen shows the last. A write the database refuses
 * changes nothing, and the snackbar says so.
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`.
 */
class SettingsViewModel(
    private val repository: CalendarRepository,
    private val snackbars: CalendarSnackbars,
    now: CalendarNow,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val locale: () -> Locale = Locale::getDefault,
) : ViewModel() {
    /** What the section shows. The order follows the phone's language at each reading of the clock. */
    val state: StateFlow<CalendarSettings> = combine(repository.calendarList(), now.reading) { read, _ ->
        read.fold(
            { CalendarSettings(loaded = true, calendars = it.calendars.inOrder(locale()), groups = it.groups) },
            { CalendarSettings(loaded = true, failed = true) },
        )
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, CalendarSettings())

    /** The tick of the calendar [id]. */
    fun flipShown(id: String) = write { repository.flipShown(id) }

    /** The tick of [group]. */
    fun flipShown(group: ShownGroup) = write { repository.flipShown(group) }

    private fun write(flip: suspend () -> Unit) {
        viewModelScope.launch(work) {
            try {
                flip()
            } catch (_: SQLException) {
                snackbars.show(CalendarMessage.SettingNotSaved)
            }
        }
    }
}
