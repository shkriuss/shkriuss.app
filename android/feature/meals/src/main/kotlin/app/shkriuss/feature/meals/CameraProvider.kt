package app.shkriuss.feature.meals

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/**
 * Meals' camera provider, authority `app.shkriuss.meals.camera`, through
 * which Android's camera writes a photo into the capture file
 * (docs/apps/meals/spec.md, "Taking a photo", point 2). It is not
 * exported: only the camera app that the form started reaches it, through
 * the grant of that one address for that one start.
 *
 * It opens nothing but the capture file, and only while this run of Meals
 * waits for the camera ([CameraWait]): for writing, or for reading and
 * writing ("rw"), which some camera apps use to add details after the
 * photo. It never makes the file: the form made it empty before the
 * camera started. It answers no query, no read alone, and no insert,
 * update or delete.
 */
class CameraProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException(NOT_OPENED)
        val services = (context.applicationContext as? MealsHost)?.meals ?: throw FileNotFoundException(NOT_OPENED)
        if (uri != PhotoIntents.captureUri(context)) throw FileNotFoundException(NOT_OPENED)
        val asked = try {
            ParcelFileDescriptor.parseMode(mode)
        } catch (_: IllegalArgumentException) {
            throw FileNotFoundException(NOT_OPENED)
        }
        val access = asked and ParcelFileDescriptor.MODE_READ_WRITE
        if (access != ParcelFileDescriptor.MODE_WRITE_ONLY && access != ParcelFileDescriptor.MODE_READ_WRITE) {
            throw FileNotFoundException(NOT_OPENED)
        }
        if (!services.camera.isWaiting) throw FileNotFoundException(NOT_OPENED)
        val capture = services.repository.store.capture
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
