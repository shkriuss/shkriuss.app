package app.shkriuss.core.photos.files

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.shkriuss.core.backup.BackupDocuments

/** What the "open document" screen gave, for [FileAdds.add]. */
class FilesPicked(
    /** The files, in the picked order. */
    val files: List<PickedFile>,
    /** How many more were picked than the app takes at a time. They are not added, and the line of adding says so. */
    val tooMany: Int = 0,
)

/**
 * Android's "open document" screen for the files that the user adds to an
 * app of large files ("Adding a file", point 1, in
 * docs/architecture/large-files.md). The app keeps no lasting permission.
 *
 * The answer of a picker comes from another app, so only a document of
 * another app's provider is taken, with the check that every backup uses
 * (`BackupDocuments.isFromAnotherApp`). So an app that poses as the picker
 * cannot make this one read its own files and keep them as the user's.
 */
object FilePicker {
    /** The "open document" screen for files of [types], where the user picks one file or several. */
    fun intent(types: List<String>): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType(types.singleOrNull() ?: ANY_TYPE)
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        .apply { if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray()) }

    /**
     * What the picker gave: no file if the user went back. Only the first
     * [most] addresses are looked at, and each provider once, by its name
     * without a user before it: an app that poses as the picker cannot stall
     * this one with an answer of many thousands. An address that is not of
     * another app counts as not picked.
     */
    fun filesOf(resultCode: Int, data: Intent?, context: Context, most: Int): FilesPicked {
        val given = if (resultCode == Activity.RESULT_OK && data != null) addressesOf(data) else emptyList()
        val documents = documentsOf(given.take(most), context)
        return FilesPicked(documents.map { PickedDocument(context.contentResolver, it) }, tooMany = (given.size - most).coerceAtLeast(0))
    }

    /** Those of [addresses] that are documents of another app. */
    internal fun documentsOf(addresses: List<Uri>, context: Context): List<Uri> {
        val ofAnotherApp = HashMap<String, Boolean>()
        return addresses.filter { uri ->
            ofAnotherApp.getOrPut("${uri.scheme}://${uri.authority?.substringAfterLast('@')}") { BackupDocuments.isFromAnotherApp(uri, context) }
        }
    }

    /** Of several files the addresses are in the clip, of one alone it can be only in the data. */
    internal fun addressesOf(data: Intent): List<Uri> {
        val clip = data.clipData ?: return listOfNotNull(data.data)
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    }

    private const val ANY_TYPE = "*/*"
}
