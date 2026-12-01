package app.shkriuss.core.security

import android.content.Context
import android.content.Intent
import app.shkriuss.core.crypto.AppName

/**
 * A data app of the suite on this phone, as the Sync app finds it for the
 * courier interface (docs/architecture/sync-protocol.md, "No permission of
 * our own", points 4 and 5). Its [name] comes from Android's package name,
 * never from an answer. Nothing here is secret.
 */
data class CourierApp(
    /** Its application ID, for example `app.shkriuss.water`. */
    val packageName: String,
    /** Its name, as Android shows it. */
    val label: String,
    /** Its app name, which holds data keys. */
    val name: AppName,
)

/** The data apps that the Sync app finds on this phone. */
data class CourierApps(
    /** The apps that passed the check of ADR 0041, point 9: the Sync app calls their courier. */
    val passed: List<CourierApp>,
    /**
     * The apps that fail only the comparison of certificates: one of the
     * two apps is on another signing key, or not up to date. The Sync app
     * lists them with "Update both apps" and never calls them.
     */
    val signedOtherwise: List<CourierApp>,
)

/**
 * The data apps on this phone for the Sync app's courier calls: every app
 * with a handover screen, checked as the handover checks its peers. Call it
 * on a background thread: it asks the package manager for each app.
 */
fun courierApps(context: Context): CourierApps = AndroidSuiteApps(context).courierApps()

/**
 * The app name of [callingPackage] if it may call the Sync app's own
 * courier provider: a data app of the suite, of the same build kind, signed
 * now with exactly this app's certificate. Null for every other caller,
 * which then gets no answer.
 */
fun courierPeer(context: Context, callingPackage: String?): AppName? =
    callingPackage?.let { AndroidSuiteApps(context).peerName(it) }

/** Where the Sync app of a data app's build kind stands on this phone. */
enum class SyncAppCheck {
    /** It is not installed: "Install the Sync app". */
    NOT_INSTALLED,

    /** It is installed, but not signed now with exactly this app's certificate: "Update both apps". It is never called. */
    SIGNED_OTHERWISE,

    /** It passes the check of the suite: this app may call it, and take its calls. */
    PASSED,
}

/**
 * The package name of the Sync app for the data app [context]:
 * `app.shkriuss.sync`, or `app.shkriuss.sync.preview` exactly when the data
 * app is a preview (docs/architecture/sync-protocol.md, "No permission of
 * our own", point 3).
 */
fun syncAppPackage(context: Context): String = SuitePeers.syncPackageFor(context.packageName)

/**
 * True if [callingPackage] may call a data app's courier provider: exactly
 * the Sync app of the same build kind, signed now with exactly this app's
 * certificate, one signer on each side. False for every other caller,
 * which then gets no answer. Android gives a provider the calling package
 * only when that package belongs to the calling user ID.
 */
fun isSyncApp(context: Context, callingPackage: String?): Boolean =
    callingPackage != null && AndroidSuiteApps(context).isSyncApp(callingPackage)

/**
 * Where the Sync app stands for the data app [context]. Call it on a
 * background thread: it asks the package manager.
 */
fun syncAppCheck(context: Context): SyncAppCheck = AndroidSuiteApps(context).syncAppCheck()

/**
 * The intent that opens the keeper [packageName]'s launcher screen, or null
 * if it does not pass the check of the suite now (ADR 0041, points 9 and
 * 11). The recovery-key screen listed it at its last look, so it checks
 * again at the tap: an app that took a keeper's place since could ask for
 * the recovery words.
 */
internal fun keeperLaunchIntent(suite: SuiteApps, packageName: String): Intent? =
    if (suite.peerName(packageName) != null) suite.launchIntent(packageName) else null

/**
 * The intent that opens the Sync app's launcher screen, or null if it does
 * not pass [syncAppCheck] now. A data app checks again at the tap, so it
 * opens no other app that took Sync's place: such an app could ask for the
 * recovery words.
 */
fun syncAppLaunchIntent(context: Context): Intent? {
    val apps = AndroidSuiteApps(context)
    return if (apps.syncAppCheck() == SyncAppCheck.PASSED) apps.launchIntent(syncAppPackage(context)) else null
}
