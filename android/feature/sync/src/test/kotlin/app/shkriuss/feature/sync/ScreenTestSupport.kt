package app.shkriuss.feature.sync

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.security.KeyApp
import app.shkriuss.core.security.SignDeviceAnswer
import app.shkriuss.core.security.SigningApps
import app.shkriuss.core.testing.TestClock
import java.io.File
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf

/** What the screens get beside the services, in memory: the data apps of step 6, the requests to sign, and the apps opened. */
internal class FakeScreenParts : SyncScreenParts {
    var apps = SigningApps(listOf(KeyApp("app.shkriuss.water", "Water", "0a0b0c0d", keeps = true)), emptyList())
    val asked = mutableListOf<DeviceJoinRequest>()
    val opened = mutableListOf<String>()

    override fun signingApps(): SigningApps = apps

    override fun signer(activity: ComponentActivity, asked: () -> String?, onAnswer: (app: String, answer: SignDeviceAnswer) -> Unit): DeviceSigner =
        DeviceSigner { this.asked += it }

    override suspend fun open(context: Context, packageName: String): Boolean {
        opened += packageName
        return true
    }

    override fun zone(): ZoneId = ZoneOffset.UTC
}

/** Sync's services on a server, couriers and a scheduler in memory, as the ViewModels get them. */
internal class ScreenTestSync(folder: File, val couriers: FakeCouriers = FakeCouriers()) {
    val clock = TestClock()
    val keys = TestKeys(folder)
    val server = FakeServer(clock)
    val preferences = MemoryPreferences()
    val store = SyncStateStore(preferences)
    val scheduler = FakeScheduler()
    var metered = false
    val parts = FakeScreenParts()
    val services = newStart().also { started(it) }

    /** Services as a new start of Sync builds them, on the same state, keys, server and apps. Their checks have not run yet. */
    fun newStart(): SyncServices = SyncServices(
        store,
        keys.sync.crypto.sync,
        SyncServer(server, keys.sync.crypto.sync, clock),
        couriers,
        scheduler,
        { metered },
        clock,
        "Pixel 9 Pro",
    )

    /**
     * Runs the checks at start of [services], as the app class does, and
     * waits until they ended and every waiter was told. A waiting ViewModel
     * hears of it only on the main thread: [idle] after this runs it.
     * [SyncServices.awaitStart] alone could return before the ViewModel was
     * told, and [idle] would then find nothing to run. Other work on the
     * services' scope, such as a cancel of the join, is not waited for: a
     * test may call this from inside it.
     */
    fun started(services: SyncServices) {
        runBlocking { services.start().join() }
    }

    /** Runs what waits on the main thread, as the screen would see it next. */
    fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** A joined phone, with its device key and name key. */
    fun joined(): SyncState = store.update { joinedState(keys, server, clock) }

    companion object {
        /** The ViewModels' work runs in the test's thread. */
        val WORK = Dispatchers.Unconfined
    }
}
