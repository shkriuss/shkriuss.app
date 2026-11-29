package app.shkriuss.feature.water

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the section "Sync" of Settings shows (docs/apps/water/spec.md, "Settings screen" and "Sync"). */
data class SyncSection(
    /** False until the first read is in. The section shows nothing until then. */
    val loaded: Boolean = false,
    /** The switch "Sync with your server". After a tap it shows the tapped value until the write has ended. */
    val isOn: Boolean = false,
    /** The line under the switch, only while sync is on. */
    val line: SyncLine? = null,
    /** True while the Sync app is installed and passes the check of the suite: **Open Sync** shows. */
    val canOpenSync: Boolean = false,
    /** The phone's date when the line was read, for "today" and "yesterday". */
    val today: LocalDate? = null,
    /** The time that the line names, on the phone's clock when it was read: when Water last synced, or when a wait ends. */
    val lineTime: LocalDateTime? = null,
)

/**
 * The ViewModel of the section "Sync" of Settings. The screen calls
 * [refresh] each time it comes to the front, which is also the way back
 * from the Sync app. Turning sync on goes through the first-need dialog of
 * `core/security`, which calls [keysAreThere] once the app has its keys
 * from a recovery key, at once when it has them already.
 *
 * Each change of the switch is written once the one before it has ended,
 * and the section is read again after it, so the last tap is the value
 * stored and shown.
 */
class SyncViewModel(
    private val sync: WaterSync,
    private val time: WaterTime,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val screen = MutableStateFlow(SyncSection())

    /** What the section shows. */
    val state: StateFlow<SyncSection> = screen.asStateFlow()

    /** The work this section started last. The next one waits for it. The screen calls from the main thread only. */
    private var last: Job? = null

    /** Reads again whether sync is on, the line and whether the Sync app passes. */
    fun refresh() = inOrder { read() }

    /** The keys are there, after the first-need dialog for sync or at once: sync turns on. */
    fun keysAreThere() = setOn(true)

    /** The switch was turned off. */
    fun turnOff() = setOn(false)

    /**
     * **Open Sync**: the Sync app is checked again now, and [open] gets
     * the intent that opens it only if it still passes. Otherwise nothing
     * opens: another app could stand in Sync's place.
     */
    fun openSync(open: (Intent) -> Unit) {
        viewModelScope.launch(work) { sync.openSyncIntent()?.let(open) }
    }

    private fun setOn(on: Boolean) {
        screen.update { it.copy(isOn = on, line = if (on) it.line else null) }
        inOrder {
            sync.setOn(on)
            read()
        }
    }

    private suspend fun read() {
        val now = sync.now() ?: return
        val lineTime = when (val line = now.line) {
            is SyncLine.Synced -> time.local(line.atMillis)
            is SyncLine.DayLimit -> time.local(line.untilMillis)
            else -> null
        }
        screen.value = SyncSection(true, now.isOn, now.line, now.canOpenSync, time.today(), lineTime)
    }

    private fun inOrder(step: suspend () -> Unit) {
        val before = last
        last = viewModelScope.launch(work) {
            before?.join()
            step()
        }
    }
}
