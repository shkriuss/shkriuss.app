package app.shkriuss.sync

import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.security.courierApps
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.testing.TestDevice
import app.shkriuss.feature.sync.CourierContext
import java.security.SecureRandom

/**
 * The data apps that the job "Emulator" installs beside Sync, each from
 * its own APK, for the tests that run inside Sync
 * (docs/development/emulator-tests.md, "Between two apps"). The job opens
 * neither of them.
 */
object DataApps {
    /** Water, signed with the same key as Sync. */
    const val WATER = "app.shkriuss.water"

    /** Reminders, signed with a key that the job made for its run alone. */
    const val REMINDERS = "app.shkriuss.reminders"

    /** How long Android may take to note that an app was stopped. */
    const val STOP_MILLIS = 10_000L

    /** How long a data app may take to answer after a call that got no answer. */
    const val ANSWER_MILLIS = 5_000L

    /** The data app [packageName] as Sync finds it: among the apps that passed the check, or those signed otherwise. */
    fun found(packageName: String): CourierApp {
        val apps = courierApps(TestDevice.context)
        return (apps.passed + apps.signedOtherwise).firstOrNull { it.packageName == packageName }
            ?: error("Sync does not find $packageName. The job installs it beside Sync.")
    }

    /** What every courier call carries, for a server and a device that exist only in this test. */
    fun callContext(): CourierContext = CourierContext(randomId(), randomId(), randomId(), KeyId(1))

    /**
     * Android's own line for [packageName] and this phone's one user, from
     * `dumpsys package`, as `stopped=true notLaunched=true …`. Empty if
     * Android wrote none.
     */
    fun androidsLineFor(packageName: String): String =
        TestDevice.shell("dumpsys package $packageName").lineSequence().map { it.trim() }.firstOrNull { it.startsWith("User 0:") }.orEmpty()

    /** True if [line], from [androidsLineFor], says that the app was never opened. */
    fun neverOpened(line: String): Boolean = "notLaunched=true" in line.split(' ')

    /** A sync ID is 16 random bytes. */
    private fun randomId(): SyncId = SyncId(ByteArray(16).also(SecureRandom()::nextBytes))
}
