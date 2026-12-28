package app.shkriuss.core.security

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.HandedOverKeys
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.SignedJoin
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executor
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Filter
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBiometricPrompt

/** The app name of the tests. Keys are derived for it as for Water. */
internal val testAppName: AppName = AppName.of("water")

/** Work runs at once, on the test's thread, so a test sees each state right after each call. */
internal val inline = Dispatchers.Unconfined

/** An app with real cryptography on the stand-in for the Keystore, with its keyset files in [folder]. */
internal fun softwareApp(folder: File): SoftwareKeysApp = SoftwareKeysApp(folder, testAppName)

/** Changes the last byte of a keyset file, part of its tag: the Keystore refuses it. */
internal fun damage(file: File) {
    file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
}

/**
 * Keeps only the first four bytes of a keyset file: the key that wraps it
 * cannot be named. Cut so, the `file-key` file cannot say whether the app
 * lock is on (`AppLock.isStateCertain`).
 */
internal fun cut(file: File) {
    file.writeBytes(file.readBytes().copyOf(4))
}

/**
 * Breaks the storage under a keyset file: Android says that the file is
 * there, and every read of it ends with a read error. A new file in its
 * place is on whole storage.
 */
internal fun breakStorageUnder(file: File) {
    assertTrue(file.delete())
    // Linux answers a read at the start of this file with "Input/output error", as for a broken block.
    Files.createSymbolicLink(file.toPath(), Path.of("/proc/self/mem"))
}

/** Breaks the storage under a keyset file so that Android cannot even say whether the file is there. */
internal fun hideStorageUnder(file: File) {
    assertTrue(file.delete())
    // A link to itself: Linux refuses each look at it with an error of its own, never with "not found".
    Files.createSymbolicLink(file.toPath(), file.toPath())
}

/**
 * Makes the next write of the keyset file [name] in [folder] fail as on a
 * full phone: it can be started, and takes no byte. The file that is there
 * stays.
 */
internal fun fillPhoneFor(name: String, folder: File) {
    Files.createSymbolicLink(File(folder, "$name.tmp").toPath(), Path.of("/dev/full"))
}

/** Runs each piece of work at once, on the test's thread. */
internal val atOnce = Executor { it.run() }

/** Holds background work until the test runs it, so that a test can stop the screen or lock the app while work is under way. */
internal class QueuedDispatcher : CoroutineDispatcher() {
    private val tasks = ArrayDeque<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks += block
    }

    /** Runs the work that waits, and what it hands back to the main thread. */
    fun runAll() {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        shadowOf(Looper.getMainLooper()).idle()
    }
}

/**
 * Robolectric's system prompt that also keeps the key the app gave it, so
 * that a test can check that Android's prompt gets the key of the step. As
 * in Robolectric's own shadow, Android's `authenticate` runs first, with its
 * checks of the call, and only then is the key kept. A test names it in its
 * `@Config(shadows = …)`.
 */
@Implements(BiometricPrompt::class)
class KeyRecordingBiometricPrompt : ShadowBiometricPrompt() {
    /** The key the prompt was asked with, or null if it was asked without one. */
    var cryptoObject: BiometricPrompt.CryptoObject? = null
        private set

    @Filter(order = Filter.Order.AFTER)
    override fun authenticate(
        cancel: CancellationSignal,
        executor: Executor,
        callback: BiometricPrompt.AuthenticationCallback,
    ) {
        cryptoObject = null
        super.authenticate(cancel, executor, callback)
    }

    @Filter(order = Filter.Order.AFTER)
    override fun authenticate(
        crypto: BiometricPrompt.CryptoObject,
        cancel: CancellationSignal,
        executor: Executor,
        callback: BiometricPrompt.AuthenticationCallback,
    ) {
        cryptoObject = crypto
        super.authenticate(crypto, cancel, executor, callback)
    }
}

/** The app class of the screen tests: a [SecurityHost] with real cryptography on the stand-in. */
open class TestHostApp : Application(), SecurityHost {
    /** The stand-in app, so that a test can change the phone. */
    val keys: SoftwareKeysApp by lazy { softwareApp(File(filesDir, "shk-keys")) }

    override val crypto: ShkCrypto get() = keys.crypto

    /** The clock the user cannot change, in milliseconds. A test moves it. */
    var now = 0L

    /** How often the watcher said that notifications must hide their text from now on. */
    var textHidden = 0

    override val appLock: AppLockWatcher by lazy {
        AppLockWatcher(this, crypto, onTextHidden = { textHidden++ }, elapsed = { now }, background = atOnce, main = atOnce)
    }

    override fun onCreate() {
        super.onCreate()
        startWatcher()
    }

    /** Starts the watcher, as every app class does in `onCreate`. */
    protected open fun startWatcher() = appLock.start()
}

/** An app class that forgot to start its watcher. */
class ForgetfulHostApp : TestHostApp() {
    override fun startWatcher() = Unit
}

/** Gives the app `HIDE_OVERLAY_WINDOWS`, as Android does at install, or takes it away, as an app's manifest could. */
internal fun Application.allowHidingOtherAppsWindows(allowed: Boolean) {
    val app = shadowOf(this)
    if (allowed) {
        app.grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    } else {
        app.denyPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }
}

/**
 * True if Android hides other apps' windows while this window shows. The
 * flag that `Window.setHideOverlayWindows` sets is not public, so the test
 * reads it by reflection.
 */
internal fun Activity.hidesOtherAppsWindows(): Boolean {
    val params = WindowManager.LayoutParams::class.java
    val flags = params.getField("privateFlags").getInt(window.attributes)
    val hide = params.getField("SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS").getInt(null)
    return flags and hide != 0
}

/**
 * True if the window whose root view this is ignores covered taps, and
 * every view in it, Compose's own view too, speaks only to accessibility
 * tools (`shieldWindow`).
 */
internal fun View.isShielded(): Boolean = filterTouchesWhenObscured && everyView().all { it.isAccessibilityDataSensitive }

/** True if the window whose root view this is ignores no tap and speaks to every accessibility service. */
internal fun View.isNotShielded(): Boolean = !filterTouchesWhenObscured && everyView().none { it.isAccessibilityDataSensitive }

private fun View.everyView(): List<View> =
    listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).everyView() } else emptyList()

/**
 * Other apps of the suite as a test sets them: [peers] maps an application
 * ID to its app name for each app that passes the checks of ADR 0041,
 * point 9, and [keepers] are those that keep a recovery key.
 */
internal class FakeSuiteApps(
    var keepers: List<KeeperApp> = emptyList(),
    var peers: Map<String, AppName> = keepers.associate { it.packageName to AppName.fromApplicationId(it.packageName) },
    /** The package that passes as the Sync app, if any. */
    var syncApp: String? = null,
    /** What [signingApps] lists. */
    var signing: SigningApps = SigningApps(emptyList(), emptyList()),
) : SuiteApps {
    /** How often [keepers] was asked. */
    var asked = 0

    override fun peerName(packageName: String): AppName? = peers[packageName]

    override fun keepers(): List<KeeperApp> = keepers.also { asked++ }

    override fun isSyncApp(packageName: String): Boolean = packageName == syncApp

    override fun signingApps(): SigningApps = signing

    override fun labelOf(packageName: String): String = keepers.firstOrNull { it.packageName == packageName }?.label ?: packageName

    override fun handoverIntent(packageName: String, mode: HandoverMode, join: DeviceJoinRequest?): Intent? =
        if (packageName in peers) handoverRequest(packageName, HandoverActivity::class.java.name, mode, join) else null

    override fun launchIntent(packageName: String): Intent? = null
}

/** The keys the keeper's model made, if it made keys, taken once as the screen takes them. */
internal fun HandoverViewModel.takeKeys(): HandedOverKeys? = (takeGift() as? HandoverGift.Keys)?.keys

/** The signed join the keeper's model made, if it made one, taken once as the screen takes it. */
internal fun HandoverViewModel.takeSigned(): SignedJoin? = (takeGift() as? HandoverGift.Signed)?.signed
