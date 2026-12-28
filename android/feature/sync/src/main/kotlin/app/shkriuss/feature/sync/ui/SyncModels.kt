package app.shkriuss.feature.sync.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.feature.sync.AppsViewModel
import app.shkriuss.feature.sync.CouldNotSaveException
import app.shkriuss.feature.sync.DevicesViewModel
import app.shkriuss.feature.sync.JoinViewModel
import app.shkriuss.feature.sync.Stage
import app.shkriuss.feature.sync.Stop
import app.shkriuss.feature.sync.SyncScreenParts
import app.shkriuss.feature.sync.SyncServices
import app.shkriuss.feature.sync.SyncSettingsViewModel
import app.shkriuss.feature.sync.SyncState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The four ViewModels of Sync's screens, made once for the activity
 * [owner] and kept while the phone is turned. Sync has no navigation
 * library (ADR 0003, point 2): the join steps and the three destinations
 * are these ViewModels and the screen's saved state.
 */
class SyncModels(owner: ViewModelStoreOwner, val services: SyncServices, val parts: SyncScreenParts) {
    private val provider = ViewModelProvider(
        owner,
        viewModelFactory {
            initializer { JoinViewModel(services, parts) }
            initializer { AppsViewModel(services) }
            initializer { DevicesViewModel(services) }
            initializer { SyncSettingsViewModel(services) }
            initializer { RelaunchMark() }
        },
    )

    /** The join steps. */
    val join: JoinViewModel = provider[JoinViewModel::class.java]

    /** Apps. */
    val apps: AppsViewModel = provider[AppsViewModel::class.java]

    /** Devices. */
    val devices: DevicesViewModel = provider[DevicesViewModel::class.java]

    /** Settings. */
    val settings: SyncSettingsViewModel = provider[SyncSettingsViewModel::class.java]

    /** Whether the activity stopped for a new configuration while Sync was in front: kept in memory only. */
    internal val relaunch: RelaunchMark = provider[RelaunchMark::class.java]

    private val fronts = MutableStateFlow(0)

    /** Changes each time the screen comes to the front: Apps asks the data apps again, and Devices reads an old list again. */
    val front: StateFlow<Int> = fronts.asStateFlow()

    /** The activity came to the front. Apps, when it shows, asks the data apps then: once, at [front]. */
    fun cameToTheFront() {
        fronts.value++
    }

    private val tops = MutableStateFlow(0)

    /**
     * Changes each time Sync becomes the app the user uses: from another
     * app, also one beside it in a split screen. Neither a window of the
     * system, such as the notification shade, nor a dialog of Sync
     * changes it. A setup code on the clipboard is taken back then.
     */
    val top: StateFlow<Int> = tops.asStateFlow()

    /**
     * The user left Sync for another app, also one beside it in a split
     * screen, since Sync was last the app in front. A new configuration,
     * such as a turn of the screen, is no leaving.
     */
    var leftSinceTop = false
        private set

    /** The activity became the top resumed one. */
    fun cameToTheTop() {
        leftSinceTop = false
        tops.value++
    }

    /** The activity is no longer the top resumed one: for a [newConfiguration] only, or because another app is. */
    fun leftTheTop(newConfiguration: Boolean) {
        if (!newConfiguration) leftSinceTop = true
    }

    /** **OK** in the dialog of a close that ended. If Sync could not save, the dialog stays. */
    fun closeRead() {
        try {
            services.devices.closeRead()
        } catch (_: CouldNotSaveException) {
            // The dialog shows again: the next OK tries again.
        }
    }

    companion object {
        /**
         * True when [state] holds a close that ended and whose dialog was not
         * read: the server answered `00` or `06` to it. A close that got no
         * answer keeps `closing` on a joined phone: Settings says that it waits.
         */
        fun closeEnded(state: SyncState): Boolean = state.closing &&
            ((state.stage == Stage.STOPPED && state.stop == Stop.CLOSED) || state.stage == Stage.NOT_JOINED || state.stage == Stage.JOINING)
    }
}
