package app.shkriuss.core.security

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.KeyStatus
import app.shkriuss.core.crypto.ShkCrypto

/**
 * The handover between apps (ADR 0041): the names that the apps of the
 * suite share, so that an app of one version can ask an app of another.
 * A change to any of them is a change of the handover's format.
 */
internal object Handover {
    /** The action of every data app's handover screen. It has no category, so it opens only when named. */
    const val ACTION = "app.shkriuss.action.HANDOVER"

    /** The version of the request, an int. */
    const val EXTRA_VERSION = "app.shkriuss.handover.REQUEST_VERSION"

    /** What the asking app wants, the name of a [HandoverMode]. */
    const val EXTRA_MODE = "app.shkriuss.handover.MODE"

    /** Why a keeper gave no keys, the name of a [HandoverRefusal]. Missing: the user did not allow it. */
    const val EXTRA_REFUSAL = "app.shkriuss.handover.REFUSAL"

    /**
     * The version of a request in the modes of version 1, which this code
     * still writes for them, so that a keeper of an older version answers
     * them.
     */
    const val VERSION = 1

    /** The newest version of the request that this code reads: version 2 adds [HandoverMode.SIGN_DEVICE]. */
    const val NEWEST_VERSION = 2

    /** The version of the answer of a keeper's status provider. It did not change with version 2 of the request. */
    const val STATUS_VERSION = 1

    /** The one call of a keeper's status provider. */
    const val METHOD_STATUS = "status"

    /** The authority of the status provider of the app [packageName]: `<application ID>.keeper`. */
    fun statusAuthority(packageName: String): String = "$packageName.keeper"
}

/** What an asking app wants from a keeper. [version] is the first version of the request that has the mode. */
enum class HandoverMode(internal val version: Int) {
    /** Its own keys, after the user allows it and the system prompt. */
    KEYS(1),

    /** Its own keys, marked "words checked", after the keeper checked four of the recovery words (ADR 0041, point 19). */
    CHECK_WORDS(1),

    /**
     * Only for the Sync app: a signed statement that this phone may join a
     * sync server, and the name key (crypto-design.md, "The handover
     * format, version 2"). A keeper signs after the system prompt; a data
     * app that does not keep the key signs with all 24 words of its own key.
     */
    SIGN_DEVICE(2),
}

/** Why a keeper gave no keys, besides the user saying no. */
internal enum class HandoverRefusal {
    /** It does not keep the recovery key now. */
    NOT_KEEPER,

    /** The request is of a newer version than the keeper knows. */
    UPDATE,

    /** The Sync app named a recovery key that this app has no keys of ([HandoverMode.SIGN_DEVICE] only). */
    OTHER_KEY,

    /**
     * The caller fails the keeper's check (ADR 0041, point 9), or the
     * request cannot be read. The keeper shows nothing.
     */
    REFUSED,
}

/**
 * Another app of the suite on this phone that keeps the recovery key. It
 * passed the checks of ADR 0041, point 9. [keyId] is the short name of the
 * recovery key it keeps. Nothing here is secret.
 */
data class KeeperApp(
    /** Its application ID, for example `app.shkriuss.water`. */
    val packageName: String,
    /** Its name, as Android shows it. */
    val label: String,
    /** The short name of the recovery key it keeps, eight hex digits. */
    val keyId: String,
)

/**
 * Another data app of the suite on this phone that has its keys from a
 * recovery key, as its status provider says. [keeps] is true when it also
 * keeps that key. Nothing here is secret.
 */
data class KeyApp(
    /** Its application ID, for example `app.shkriuss.water`. */
    val packageName: String,
    /** Its name, as Android shows it. */
    val label: String,
    /** The short name of the recovery key its keys come from, eight hex digits. */
    val keyId: String,
    /** True when it keeps the recovery key now, so it signs after the system prompt and not with the words. */
    val keeps: Boolean,
)

/** Another data app of the suite on this phone that passed the check but gave no answer to the status call. */
data class SilentApp(
    /** Its application ID, for example `app.shkriuss.water`. */
    val packageName: String,
    /** Its name, as Android shows it. */
    val label: String,
)

/**
 * The data apps that the Sync app may ask to sign a join (Sync's
 * specification, join step 6), as their status providers answered.
 */
data class SigningApps(
    /** The apps that have keys, each with its key ID and whether it keeps the key. */
    val withKeys: List<KeyApp>,
    /**
     * The apps with a handover screen that gave no answer: a version older
     * than "Sign a device", which does not know the Sync app as a caller,
     * or an app that Android holds stopped until it is opened once.
     */
    val silent: List<SilentApp>,
)

/**
 * True if one of [keepers] can bring back keys that this app lacks: it
 * keeps the recovery key of this app, or nobody can tell that it does not.
 * An app that keeps another recovery key can bring back nothing.
 */
internal fun ShkCrypto.keysComeBackFrom(keepers: List<KeeperApp>): Boolean = keepers.any { setup.mayTakeKeysOf(it.keyId) }

/**
 * True if the screens offer to start over without the words: [status]
 * allows it, and nothing on this phone brings the keys back, neither this
 * app nor one of [keepers] ("Starting over without the words" in
 * crypto-design.md, point 1).
 */
internal fun ShkCrypto.offersStartOver(status: KeyStatus, keepers: List<KeeperApp>): Boolean = status.canStartOver && !keysComeBackFrom(keepers)

/**
 * The other apps of the suite on this phone, as this app may see them
 * (ADR 0041, points 9 to 14). Screens take it through their constructor;
 * [AndroidSuiteApps] asks Android, tests pass their own.
 */
internal interface SuiteApps {
    /**
     * The app name of [packageName] if that app may take part in a
     * handover with this one: another data app of the suite, of the same
     * build kind, signed with exactly this app's current certificate.
     * Null if not, or if it is not installed.
     */
    fun peerName(packageName: String): AppName?

    /** Every other app of the suite on this phone that passes [peerName] and keeps the recovery key now. Slow: it asks each one. */
    fun keepers(): List<KeeperApp>

    /**
     * True if [packageName] is the Sync app of the same build kind, signed
     * with exactly this app's current certificate. Only the Sync app passes,
     * and only for [HandoverMode.SIGN_DEVICE].
     */
    fun isSyncApp(packageName: String): Boolean

    /**
     * Every other app of the suite on this phone that passes [peerName] and
     * has its keys from a recovery key, and every one that gave no answer.
     * Slow: it asks each one.
     */
    fun signingApps(): SigningApps

    /** The name Android shows for [packageName], or the package name itself. */
    fun labelOf(packageName: String): String

    /**
     * The request that opens the handover screen of [packageName] in
     * [mode], or null if it has none. [join] is what the Sync app asks to
     * be signed, for [HandoverMode.SIGN_DEVICE] only.
     */
    fun handoverIntent(packageName: String, mode: HandoverMode, join: DeviceJoinRequest? = null): Intent?

    /** The intent that opens [packageName] from the launcher, or null. */
    fun launchIntent(packageName: String): Intent?

    /** No other app on the phone. For tests and samples that need none. */
    object None : SuiteApps {
        override fun peerName(packageName: String): AppName? = null

        override fun keepers(): List<KeeperApp> = emptyList()

        override fun isSyncApp(packageName: String): Boolean = false

        override fun signingApps(): SigningApps = SigningApps(emptyList(), emptyList())

        override fun labelOf(packageName: String): String = packageName

        override fun handoverIntent(packageName: String, mode: HandoverMode, join: DeviceJoinRequest?): Intent? = null

        override fun launchIntent(packageName: String): Intent? = null
    }
}

/**
 * The intent that opens the handover screen [screen] of [packageName] in
 * [mode]: the version that first has the mode, so that a keeper of an
 * older version still answers the modes it knows, and for
 * [HandoverMode.SIGN_DEVICE] what is to be signed.
 */
internal fun handoverRequest(packageName: String, screen: String, mode: HandoverMode, join: DeviceJoinRequest?): Intent {
    require((mode == HandoverMode.SIGN_DEVICE) == (join != null)) { "Only Sign a device carries what is to be signed" }
    val extras = Bundle().apply {
        putInt(Handover.EXTRA_VERSION, mode.version)
        putString(Handover.EXTRA_MODE, mode.name)
        join?.writeTo(this)
    }
    return Intent().setClassName(packageName, screen).putExtras(extras)
}

/** One installed app as Android describes it: its package name and the certificates it is signed with now. */
internal class SignedApp(val packageName: String, val signers: List<ByteArray>, val multipleSigners: Boolean)

/** The rule of ADR 0041, point 9, on its own, so that it can be tested without Android. */
internal object SuitePeers {
    private const val ID_PREFIX = "app.shkriuss."
    private const val PREVIEW_SUFFIX = ".preview"

    /**
     * The app name of [other] if it may take part in a handover with
     * [own]: not [own] itself; `app.shkriuss.<name>`, with `.preview`
     * exactly when [own] is a preview; a name that holds data keys; and
     * exactly one signer on each side, with the same certificate bytes.
     * The current certificate is compared, never the lineage. Null if not.
     */
    fun peerName(own: SignedApp, other: SignedApp): AppName? {
        if (other.packageName == own.packageName) return null
        val preview = own.packageName.endsWith(PREVIEW_SUFFIX)
        val name = nameOf(other.packageName, preview) ?: return null
        if (!name.holdsDataKeys || name == nameOf(own.packageName, preview)) return null
        if (own.multipleSigners || other.multipleSigners) return null
        val ownCertificate = own.signers.singleOrNull() ?: return null
        val otherCertificate = other.signers.singleOrNull() ?: return null
        return if (ownCertificate.contentEquals(otherCertificate)) name else null
    }

    /**
     * True if [other] is the Sync app for [own]: not [own] itself, exactly
     * `app.shkriuss.sync`, with `.preview` exactly when [own] is a preview,
     * and exactly one signer on each side, with the same certificate bytes.
     * The current certificate is compared, never the lineage, as in
     * [peerName].
     */
    fun isSyncApp(own: SignedApp, other: SignedApp): Boolean {
        if (other.packageName == own.packageName) return false
        val preview = own.packageName.endsWith(PREVIEW_SUFFIX)
        if (nameOf(other.packageName, preview)?.value != SYNC) return false
        if (own.multipleSigners || other.multipleSigners) return false
        val ownCertificate = own.signers.singleOrNull() ?: return false
        val otherCertificate = other.signers.singleOrNull() ?: return false
        return ownCertificate.contentEquals(otherCertificate)
    }

    /**
     * The app name of [other] if it would pass [peerName] but for the
     * certificates: one side has more than one signer, or the two
     * certificates differ. The Sync app lists such an app with "Update
     * both apps" and never calls it (Sync's specification, "Apps", point
     * 4). Null for an app that passes, and for any other app.
     */
    fun signedOtherwise(own: SignedApp, other: SignedApp): AppName? {
        if (other.packageName == own.packageName || peerName(own, other) != null) return null
        val preview = own.packageName.endsWith(PREVIEW_SUFFIX)
        val name = nameOf(other.packageName, preview) ?: return null
        return if (name.holdsDataKeys && name != nameOf(own.packageName, preview)) name else null
    }

    private const val SYNC = "sync"

    /** The package name of the Sync app for [ownPackage]: `app.shkriuss.sync`, with `.preview` exactly when [ownPackage] is a preview. */
    fun syncPackageFor(ownPackage: String): String = ID_PREFIX + SYNC + if (ownPackage.endsWith(PREVIEW_SUFFIX)) PREVIEW_SUFFIX else ""

    /** The app name of [packageName] if it is exactly `app.shkriuss.<name>`, plus `.preview` when [preview]. */
    private fun nameOf(packageName: String, preview: Boolean): AppName? {
        val rest = packageName.removePrefix(ID_PREFIX).takeIf { packageName.startsWith(ID_PREFIX) } ?: return null
        val value = if (preview) rest.removeSuffix(PREVIEW_SUFFIX).takeIf { rest.endsWith(PREVIEW_SUFFIX) } else rest
        return try {
            value?.let(AppName::of)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/**
 * What a data app's status provider answers: whether it keeps the recovery
 * key, and the short name of the key its keys come from. An app with no
 * keys gives no key ID. An app of an older version gives the key ID only
 * when it keeps the key, so it then counts as an app with no keys.
 */
internal object KeeperStatus {
    private const val VERSION_KEY = "app.shkriuss.keeper.VERSION"
    private const val KEEPS_KEY = "app.shkriuss.keeper.KEEPS"
    private const val KEY_ID_KEY = "app.shkriuss.keeper.KEY_ID"

    /** The answer of an app whose keys come from the recovery key [keyId], or that has none, when it is null. [keeps] is true for a keeper. */
    fun bundleOf(keeps: Boolean, keyId: KeyId?): Bundle = Bundle().apply {
        putInt(VERSION_KEY, Handover.STATUS_VERSION)
        putBoolean(KEEPS_KEY, keeps && keyId != null)
        if (keyId != null) putInt(KEY_ID_KEY, keyId.value)
    }

    /** The short name of the key a keeper keeps, from its answer, or null if it keeps none or the answer is not one of ours. */
    fun keyIdOf(answer: Bundle): String? = of(answer)?.takeIf { it.first }?.second

    /**
     * Whether the app keeps the key, and the short name of the key its keys
     * come from, from its answer. Null if it has no keys or the answer is
     * not one of ours. A key ID of another type makes a bundle return each
     * default it is given, so two reads with two defaults tell it apart
     * from the int it must be.
     */
    fun of(answer: Bundle): Pair<Boolean, String>? = try {
        if (answer.getInt(VERSION_KEY, 0) != Handover.STATUS_VERSION || !answer.containsKey(KEY_ID_KEY)) {
            null
        } else {
            val withZero = answer.getInt(KEY_ID_KEY, 0)
            val keeps = answer.getBoolean(KEEPS_KEY, false)
            val keepsOfAnotherType = answer.containsKey(KEEPS_KEY) && keeps != answer.getBoolean(KEEPS_KEY, true)
            if (withZero != answer.getInt(KEY_ID_KEY, 1) || keepsOfAnotherType) {
                null
            } else {
                keeps to KeyId(withZero).toString()
            }
        }
    } catch (_: RuntimeException) {
        null
    }
}

/** [SuiteApps] as Android sees them: the package manager, and each keeper's status provider. */
internal class AndroidSuiteApps(private val context: Context) : SuiteApps {
    private val packages: PackageManager = context.packageManager

    override fun peerName(packageName: String): AppName? {
        val own = signedApp(context.packageName) ?: return null
        val other = signedApp(packageName) ?: return null
        return SuitePeers.peerName(own, other)
    }

    override fun keepers(): List<KeeperApp> = candidates().mapNotNull { packageName ->
        statusOf(packageName)?.takeIf { it.first }?.let { KeeperApp(packageName, labelOf(packageName), it.second) }
    }

    override fun isSyncApp(packageName: String): Boolean {
        val own = signedApp(context.packageName) ?: return false
        val other = signedApp(packageName) ?: return false
        return SuitePeers.isSyncApp(own, other)
    }

    override fun signingApps(): SigningApps {
        val withKeys = mutableListOf<KeyApp>()
        val silent = mutableListOf<SilentApp>()
        candidates().forEach { packageName ->
            val answer = askStatus(packageName)
            when {
                answer == null -> silent += SilentApp(packageName, labelOf(packageName))
                else -> KeeperStatus.of(answer)?.let { (keeps, keyId) -> withKeys += KeyApp(packageName, labelOf(packageName), keyId, keeps) }
            }
        }
        return SigningApps(withKeys, silent)
    }

    override fun labelOf(packageName: String): String = try {
        packages.getApplicationLabel(packages.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    override fun handoverIntent(packageName: String, mode: HandoverMode, join: DeviceJoinRequest?): Intent? {
        val screen = handoverScreens(Intent(Handover.ACTION).setPackage(packageName)).firstOrNull() ?: return null
        return handoverRequest(packageName, screen.activityInfo.name, mode, join)
    }

    override fun launchIntent(packageName: String): Intent? = packages.getLaunchIntentForPackage(packageName)

    /** Whether the Sync app of this app's build kind is installed, and whether it passes [SuitePeers.isSyncApp]. */
    fun syncAppCheck(): SyncAppCheck {
        val own = signedApp(context.packageName) ?: return SyncAppCheck.NOT_INSTALLED
        val sync = signedApp(SuitePeers.syncPackageFor(context.packageName)) ?: return SyncAppCheck.NOT_INSTALLED
        return if (SuitePeers.isSyncApp(own, sync)) SyncAppCheck.PASSED else SyncAppCheck.SIGNED_OTHERWISE
    }

    /**
     * The data apps with a handover screen, as the Sync app finds them for
     * the courier interface: those that pass [peerName], and those that
     * fail only the comparison of certificates.
     */
    fun courierApps(): CourierApps {
        val own = signedApp(context.packageName) ?: return CourierApps(emptyList(), emptyList())
        val passed = mutableListOf<CourierApp>()
        val otherwise = mutableListOf<CourierApp>()
        handoverScreens(Intent(Handover.ACTION)).map { it.activityInfo.packageName }.distinct().forEach { packageName ->
            val other = signedApp(packageName) ?: return@forEach
            SuitePeers.peerName(own, other)?.let { passed += CourierApp(packageName, labelOf(packageName), it) }
            SuitePeers.signedOtherwise(own, other)?.let { otherwise += CourierApp(packageName, labelOf(packageName), it) }
        }
        return CourierApps(passed, otherwise)
    }

    /** The other apps of the suite with a handover screen that pass [peerName]. */
    private fun candidates(): List<String> = handoverScreens(Intent(Handover.ACTION))
        .map { it.activityInfo.packageName }
        .distinct()
        .filter { peerName(it) != null }

    private fun handoverScreens(intent: Intent) = packages.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))

    /** What the status provider of [packageName] says. Null for any failure: then it counts as an app with no keys. */
    private fun statusOf(packageName: String): Pair<Boolean, String>? = askStatus(packageName)?.let(KeeperStatus::of)

    /** The answer of the status provider of [packageName], or null when it gave none or the call failed. */
    private fun askStatus(packageName: String): Bundle? = try {
        context.contentResolver.call(Handover.statusAuthority(packageName), Handover.METHOD_STATUS, null, null)
    } catch (_: RuntimeException) {
        null
    }

    private fun signedApp(packageName: String): SignedApp? = try {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val signing = packages.getPackageInfo(packageName, flags).signingInfo
        signing?.let { SignedApp(packageName, it.apkContentsSigners.orEmpty().map { signer -> signer.toByteArray() }, it.hasMultipleSigners()) }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
