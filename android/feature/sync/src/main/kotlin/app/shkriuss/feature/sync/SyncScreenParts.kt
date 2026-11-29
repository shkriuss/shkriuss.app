package app.shkriuss.feature.sync

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.ComponentActivity
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.security.SignDeviceAnswer
import app.shkriuss.core.security.SignDeviceCall
import app.shkriuss.core.security.SigningApps
import app.shkriuss.core.security.courierApps
import app.shkriuss.core.security.signingApps
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks the data app that the screen named to sign that this phone may join (join step 6). */
fun interface DeviceSigner {
    fun ask(request: DeviceJoinRequest)
}

/**
 * What Sync's screens need from Android beside [SyncServices]: the data
 * apps that may sign a join, the call that asks one of them, opening a
 * data app, and the phone's time zone. The app class gives
 * [AndroidScreenParts]; tests pass their own.
 */
interface SyncScreenParts {
    /** The data apps for join step 6. Slow: it asks each app, so call it off the main thread. */
    fun signingApps(): SigningApps

    /**
     * The call that asks a data app to sign, made in the screen's
     * `onCreate` after `super.onCreate`, as [SignDeviceCall] is. [asked]
     * names the app to ask; [onAnswer] gets the app that was asked and its
     * answer, also after Android ended Sync while that app was in front.
     */
    fun signer(activity: ComponentActivity, asked: () -> String?, onAnswer: (app: String, answer: SignDeviceAnswer) -> Unit): DeviceSigner

    /**
     * Opens the data app [packageName], for **Open Water**, only if it
     * passes the check of its certificate now. The check reads every
     * package of the suite, off the main thread; the app opens on the
     * thread of the call. False when it does not pass, or cannot be opened.
     */
    suspend fun open(context: Context, packageName: String): Boolean

    /** The phone's time zone now. Times are stored in UTC and shown in it. */
    fun zone(): ZoneId
}

/** [SyncScreenParts] as Android gives them, through `core/security`. */
class AndroidScreenParts(private val context: Context) : SyncScreenParts {
    override fun signingApps(): SigningApps = signingApps(context)

    override fun signer(activity: ComponentActivity, asked: () -> String?, onAnswer: (app: String, answer: SignDeviceAnswer) -> Unit): DeviceSigner {
        val call = SignDeviceCall(activity, asked, onAnswer)
        return DeviceSigner(call::ask)
    }

    override suspend fun open(context: Context, packageName: String): Boolean {
        // Checked again at the tap: the app may have been replaced since Apps listed it.
        val passes = withContext(Dispatchers.IO) { courierApps(context).passed.any { it.packageName == packageName } }
        if (!passes) return false
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override fun zone(): ZoneId = ZoneId.systemDefault()
}
