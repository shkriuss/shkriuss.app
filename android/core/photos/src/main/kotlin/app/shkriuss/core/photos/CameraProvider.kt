package app.shkriuss.core.photos

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/**
 * The camera provider, through which Android's camera writes a photo into
 * its capture file (docs/apps/meals/spec.md, "Taking a photo", point 2).
 * An app with a camera declares it in its own manifest, with its own
 * authority, not exported and with `grantUriPermissions`: only the camera
 * app that the form started reaches it, through the grant of that one
 * address for that one start. This module declares nothing.
 *
 * It opens nothing but a capture file, and only while this run of the app
 * waits for the camera of that file ([CaptureFile.isWaiting]): for writing,
 * or for reading and writing ("rw"), which some camera apps use to add
 * details after the photo. It never makes the file: the form made it empty
 * before the camera started. It answers no query, no read alone, and no
 * insert, update or delete.
 */
class CameraProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException(NOT_OPENED)
        val camera = (context.applicationContext as? CameraHost)?.camera ?: throw FileNotFoundException(NOT_OPENED)
        val asked = try {
            ParcelFileDescriptor.parseMode(mode)
        } catch (_: IllegalArgumentException) {
            throw FileNotFoundException(NOT_OPENED)
        }
        val access = asked and ParcelFileDescriptor.MODE_READ_WRITE
        if (access != ParcelFileDescriptor.MODE_WRITE_ONLY && access != ParcelFileDescriptor.MODE_READ_WRITE) {
            throw FileNotFoundException(NOT_OPENED)
        }
        // The address is only compared with those of the files in use. It never becomes a path.
        val capture = camera.captures.find { it.uri == uri && it.isWaiting }?.file ?: throw FileNotFoundException(NOT_OPENED)
        if (!capture.isFile) throw FileNotFoundException(NOT_OPENED)
        // The file is opened as asked, but never made: without MODE_CREATE.
        val allowed = access or (asked and (ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_APPEND))
        return ParcelFileDescriptor.open(capture, allowed)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private companion object {
        /** The words of every refusal. They say nothing of why, and name no file. */
        const val NOT_OPENED = "Not opened"
    }
}
