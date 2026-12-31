package app.shkriuss.core.backup

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * The app's access to the document of a backup or a restore, for as long
 * as the work needs it (docs/architecture/backup-format.md, "Work that
 * goes on").
 *
 * Android gives the access to the screen that opened the picker, and takes
 * it back when that screen ends, as after a tap on a reminder. A document
 * that is open stays open, but the check after a backup and the restore
 * after its question open it again. So the app passes the access on to
 * itself while it has it, and gives it back at the end. It is no lasting
 * one (`takePersistableUriPermission`): what a stop of the app leaves ends
 * when the phone restarts, and the app does not keep the address.
 *
 * Android's message for a refusal names the document, so it goes nowhere
 * (hard rule 10). Without the access the work still begins, and ends well
 * as long as the screen stays.
 */
internal class PickedAccess(private val context: Context) {
    /** Keeps the access to [document] until [giveBack]: to read it, and to write it too if [writing]. */
    fun keep(document: Uri, writing: Boolean) = quietly {
        context.grantUriPermission(context.packageName, document, if (writing) READ_AND_WRITE else Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Gives back what [keep] kept of [document]. What a screen still has of it stays. */
    fun giveBack(document: Uri) = quietly { context.revokeUriPermission(context.packageName, document, READ_AND_WRITE) }

    private inline fun quietly(call: () -> Unit) {
        try {
            call()
        } catch (_: RuntimeException) {
            // Android refuses, for example for a storage app that is gone.
        }
    }

    private companion object {
        const val READ_AND_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
