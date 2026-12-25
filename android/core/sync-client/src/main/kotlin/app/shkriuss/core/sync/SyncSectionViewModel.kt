package app.shkriuss.core.sync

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

/** What the section "Sync" of a data app's Settings shows (docs/apps/water/spec.md, "Settings screen" and "Sync"). */
data class SyncSection(
    /** False until the first read of this phone's own state is in. The section shows nothing until then. */
    val loaded: Boolean = false,
    /** The switch "Sync with your server". After a tap it shows the tapped value until the write has ended. */
    val isOn: Boolean = false,
    /** The line under the switch, only while sync is on. */
    val line: SyncLine? = null,
    /** True while the Sync app is installed and passes the check of the suite: **Open Sync** shows. */
    val canOpenSync: Boolean = false,
    /** The phone's date when the line was read, for "today" and "yesterday". */
    val today: LocalDate? = null,
    /** The time that the line names, on the phone's clock when it was read: when the app last synced, or when a wait ends. */
    val lineTime: LocalDateTime? = null,
    /**
     * True when the first read of this phone's own state failed, as when
     * the database cannot be read: the section counts as read, so the
     * sections beside it show, but Sync shows nothing until a read works.
     */
    val unreadable: Boolean = false,
)

/**
 * The ViewModel of the section "Sync" of a data app's Settings, the same
 * in every app that syncs. The screen calls
 * [refresh] each time it comes to the front, which is also the way back
 * from the Sync app. Turning sync on goes through the first-need dialog of
 * `core/security`, which calls [keysAreThere] once the app has its keys
 * from a recovery key, at once when it has them already.
 *
 * Each change of the switch is written in the app's own scope, once the one
 * before it has ended, and the section is read again after it, so the last
 * tap is the value stored and shown. Leaving the screen does not stop a
 * write. A tap that the database refuses is taken back: the switch shows
 * what is stored. A read that a tap overtakes changes nothing: the switch
 * keeps the tapped value until the tap's own read.
 *
 * A read has two steps: what is on this phone, at once, and then the line,
 * which waits for the Sync app's answer.
 */
class SyncSectionViewModel(
    private val sync: DataAppSync,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val screen = MutableStateFlow(SyncSection())

    /** What the section shows. */
    val state: StateFlow<SyncSection> = screen.asStateFlow()

    /** The read this section started last. The next one waits for it. The screen calls from the main thread only. */
    private var last: Job? = null

    /** How many times the switch was changed. A read that started before the latest change shows nothing of it. Changed on the main thread only. */
    @Volatile
    private var changes = 0

    /** Whether sync is on, as the database last said or took it. Null before its first answer. Only the steps of [inOrder] use it, one by one. */
    private var stored: Boolean? = null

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
        changes++
        val change = changes
        show(on)
        val written = sync.setOnInOrder(on)
        inOrder {
            if (written.await()) {
                stored = on
            } else if (changes == change) {
                // The read after this may fail as well. The switch must not go on showing a tap that was refused.
                stored?.let { show(it) }
            }
            read()
        }
    }

    /** The switch shows [on]. Its line goes when it is off. */
    private fun show(on: Boolean) = screen.update { it.copy(isOn = on, line = if (on) it.line else null) }

    private suspend fun read() {
        val startedAt = changes
        val here = sync.now(withLine = false)
        if (here == null) {
            // Backup and Security show beside Sync only once it is read: they must not wait for a database that fails. A
            // read that fails later keeps what the section showed.
            if (changes == startedAt) screen.update { shown -> if (shown.loaded) shown else shown.copy(loaded = true, unreadable = true) }
            return
        }
        stored = here.isOn
        if (changes != startedAt) return
        screen.update { shown ->
            // The line stays until the Sync app answers, unless sync is off now.
            shown.copy(loaded = true, unreadable = false, isOn = here.isOn, line = if (here.isOn) shown.line else null, canOpenSync = here.canOpenSync)
        }
        if (!here.isOn) return
        val now = sync.now() ?: return
        if (changes != startedAt) return
        val lineTime = when (val line = now.line) {
            is SyncLine.Synced -> sync.local(line.atMillis)
            is SyncLine.DayLimit -> sync.local(line.untilMillis)
            else -> null
        }
        screen.value = SyncSection(true, now.isOn, now.line, now.canOpenSync, sync.today(), lineTime)
    }

    private fun inOrder(step: suspend () -> Unit) {
        val before = last
        last = viewModelScope.launch(work) {
            before?.join()
            step()
        }
    }
}
