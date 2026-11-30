package app.shkriuss.core.sync

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import app.shkriuss.core.security.isSyncApp

/**
 * The app class of a data app that syncs. Android creates the courier
 * provider itself, so it reaches the app's one [SyncClient] through the
 * app class, as the screens of `core/security` reach `SecurityHost`.
 */
interface CourierHost {
    /** The app's one [CourierAnswers], on its one [SyncClient]. */
    val courier: CourierAnswers
}

/**
 * The courier provider of every data app that syncs, `<application
 * ID>.courier` (docs/architecture/sync-protocol.md, "The courier
 * interface"). `core/sync-client`'s manifest declares it once, so every
 * data app that uses this module has it; the Sync app removes it and
 * declares its own.
 *
 * It is exported with no permission: the suite defines none ("No
 * permission of our own"). Its check of the caller is the gate, and runs
 * before it reads anything else of the call: only the Sync app of the same
 * build kind, signed now with exactly this app's certificate, gets an
 * answer. Every other caller, and a call of another name, gets none.
 */
class CourierProvider : ContentProvider() {
    /** Nothing to set up: the app class holds the client. */
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context ?: return null
        val caller = try {
            callingPackage
        } catch (_: SecurityException) {
            null
        }
        if (!isSyncApp(context, caller)) return null
        // The app class, not onCreate: a provider is made before the app class has started.
        val courier = (context.applicationContext as? CourierHost)?.courier ?: return null
        return courier.answer(method, extras, fromThisProcess = Binder.getCallingPid() == Process.myPid())
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
