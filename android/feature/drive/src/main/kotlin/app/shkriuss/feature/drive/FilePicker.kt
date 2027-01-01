package app.shkriuss.feature.drive

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.shkriuss.core.backup.BackupDocuments
import app.shkriuss.core.photos.files.PickedDocument
import app.shkriuss.core.photos.files.PickedFile

/** What **Add files** gave, for [DriveAdds.add]. */
class FilesPicked(
    /** The files, in the picked order, at most [DriveLimits.MOST_OF_A_PICK]. */
    val files: List<PickedFile>,
    /** How many more were picked: "Drive takes 1,000 files at a time. 200 files were not added." */
    val tooMany: Int = 0,
)

/**
 * **Add files**: Android's "open document" screen for files of any type
 * (docs/apps/drive/spec.md, "Adding files", point 1). Drive keeps no
 * lasting permission.
 *
 * The answer of a picker comes from another app, so Drive takes only a
 * document of another app's provider, with the check that every backup uses
 * (`BackupDocuments.isFromAnotherApp`). So an app that poses as the picker
 * cannot make Drive read its own files and keep them as the user's.
 */
object FilePicker {
    /** The "open document" screen, where the user picks one file or several. */
    fun intent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("*/*")
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)

    /**
     * What the picker gave: no file if the user went back. Only the first
     * [DriveLimits.MOST_OF_A_PICK] addresses are looked at, and each provider
     * once, by its name without a user before it: an app that poses as the
     * picker cannot stall Drive with an answer of many thousands. An address
     * that is not of another app counts as not picked.
     */
    fun filesOf(resultCode: Int, data: Intent?, context: Context): FilesPicked {
        val given = if (resultCode == Activity.RESULT_OK && data != null) addressesOf(data) else emptyList()
        val documents = documentsOf(given.take(DriveLimits.MOST_OF_A_PICK), context)
        return FilesPicked(documents.map { PickedDocument(context.contentResolver, it) }, tooMany = (given.size - DriveLimits.MOST_OF_A_PICK).coerceAtLeast(0))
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
}
