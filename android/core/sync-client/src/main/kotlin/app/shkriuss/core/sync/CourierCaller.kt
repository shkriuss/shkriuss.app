package app.shkriuss.core.sync

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle

/** Calls one method of one app's courier provider. Null for no answer. Tests pass their own. */
fun interface CourierCaller {
    fun call(packageName: String, method: String, extras: Bundle): Bundle?
}

/**
 * [CourierCaller] through Android's content resolver. It calls the
 * authority `<package>.courier` only when that package itself declares
 * it: an authority is free for any app to declare while the app that
 * should hold it has none, so the app that passed the check must be the
 * one that answers (docs/architecture/sync-protocol.md, "Names of the
 * calls", point 5). Android installs no second app with an authority that
 * one already has, so the package that declares it holds it. A call that
 * fails in any way is no answer. The Sync app calls the data apps through
 * it, and a data app calls the Sync app.
 */
class ResolverCaller(private val context: Context) : CourierCaller {
    override fun call(packageName: String, method: String, extras: Bundle): Bundle? = try {
        val authority = Courier.authority(packageName)
        if (!declares(packageName, authority)) null else context.contentResolver.call(authority, method, null, extras)
    } catch (_: RuntimeException) {
        null
    }

    private fun declares(packageName: String, authority: String): Boolean = try {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_PROVIDERS.toLong())
        context.packageManager.getPackageInfo(packageName, flags).providers.orEmpty().any { provider ->
            provider.authority?.split(';')?.contains(authority) == true
        }
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}
