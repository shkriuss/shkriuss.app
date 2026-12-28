package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/** A short message of Settings, shown once. */
enum class SettingsMessage {
    /** "Could not reach the server. Try again." */
    UNREACHABLE,

    /** "Sync could not save. Try again." */
    NOT_SAVED,
}

/** What Settings shows. */
data class SettingsScreen(
    /** **Files on mobile data**. */
    val filesOnMobile: Boolean = false,
    /** The server's address, as the screen names it, or null when there is none. */
    val address: String? = null,
    /** **Close the server** is offered: only a joined phone can close its server. */
    val canClose: Boolean = false,
    /** A close goes. */
    val closing: Boolean = false,
    /** A close got no answer that ended it: it goes again at each start of Sync until the server answers. **Cancel** is offered. */
    val closeWaits: Boolean = false,
    /** **Cancel** of that close goes. */
    val cancelling: Boolean = false,
    val message: SettingsMessage? = null,
)

/**
 * The ViewModel of Sync's Settings (docs/apps/sync/spec.md, "Settings"):
 * **Files on mobile data**, the server, and **Close the server**. A close
 * that ends shows its dialog from the stored state, so it shows again at
 * the next start until it is read. One that got no answer shows that it
 * waits, with **Cancel**.
 */
class SyncSettingsViewModel(
    private val services: SyncServices,
    private val work: CoroutineContext = Dispatchers.IO,
) : ViewModel() {
    private val local = MutableStateFlow(Local())

    /** [filesOnMobile]: the value of the last tap, until its write ended. */
    private data class Local(
        val closing: Boolean = false,
        val cancelling: Boolean = false,
        val message: SettingsMessage? = null,
        val filesOnMobile: Boolean? = null,
    )

    /** The taps of **Files on mobile data**, counted on the main thread. */
    private var taps = 0

    /** What Settings shows. */
    val state: StateFlow<SettingsScreen> = combine(services.store.state, local) { state, local ->
        SettingsScreen(
            filesOnMobile = local.filesOnMobile ?: state.filesOnMobile,
            address = state.address?.let(ServerAddress::shown),
            canClose = state.stage == Stage.JOINED,
            closing = local.closing,
            // While a close of this screen goes, nothing waits yet.
            closeWaits = state.closeWaits && !local.closing,
            cancelling = local.cancelling,
            message = local.message,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsScreen())

    /** **Files on mobile data**: the change takes effect at the next chunk request. */
    fun setFilesOnMobile(on: Boolean) {
        val tap = ++taps
        // The switch shows the tap at once, so that a quick second tap sends the other value.
        local.update { it.copy(filesOnMobile = on) }
        // On the scope of Sync's services, in the order of the taps: the tap is stored also when the screen goes at once.
        val write = services.saveFilesOnMobile(on, work)
        viewModelScope.launch {
            val saved = write.await()
            local.update {
                it.copy(
                    // After the last tap's write the switch shows what is stored, also when the write failed.
                    filesOnMobile = if (tap == taps) null else it.filesOnMobile,
                    message = if (saved) it.message else SettingsMessage.NOT_SAVED,
                )
            }
        }
    }

    /** **Close the server** in its question. The dialog closed at the press. */
    fun close() {
        // Only while this phone is joined: a stopped phone sends no `account/delete`.
        val confirmedIn = services.store.now()
        if (local.value.closing || local.value.cancelling || confirmedIn.stage != Stage.JOINED) return
        local.update { it.copy(closing = true) }
        // On the scope of Sync's services, not this screen's: a close the user confirmed goes also when the screen is
        // left at once. Only in the join the user confirmed it in: after a Leave and a new join meanwhile, nothing goes.
        val closed = services.scope.async(work) { services.devices.close(confirmedIn) }
        viewModelScope.launch {
            val answer = closed.await()
            local.update {
                it.copy(
                    closing = false,
                    message = when (answer) {
                        DeviceAnswer.Unreachable -> SettingsMessage.UNREACHABLE
                        DeviceAnswer.NotSaved -> SettingsMessage.NOT_SAVED
                        // Done shows the dialog of a close from the stored state. A problem shows on Apps.
                        is DeviceAnswer.Done, DeviceAnswer.Problem -> null
                    },
                )
            }
        }
    }

    /**
     * **Cancel** of a close that waits: no start sends it again. A request
     * that is on its way now is waited for: if the server answers it, the
     * close ended, and its dialog shows.
     */
    fun cancelClose() {
        val shownIn = services.store.now()
        if (local.value.closing || local.value.cancelling) return
        local.update { it.copy(cancelling = true) }
        // On the scope of Sync's services, as the close: it goes also when the screen is left at once.
        val cancelled = services.scope.async(work) { services.devices.cancelClose(shownIn) }
        viewModelScope.launch {
            val saved = cancelled.await()
            local.update { it.copy(cancelling = false, message = if (saved) it.message else SettingsMessage.NOT_SAVED) }
        }
    }

    /** The screen showed [message]. A newer message that came while it showed stays, to show next. */
    fun messageShown(message: SettingsMessage) {
        local.update { if (it.message == message) it.copy(message = null) else it }
    }
}
