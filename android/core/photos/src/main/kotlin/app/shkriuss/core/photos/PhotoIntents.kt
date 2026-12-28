package app.shkriuss.core.photos

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import app.shkriuss.core.backup.BackupDocuments

/**
 * The three system screens that an app starts for its photos: Android's
 * camera for **Take a photo**, Android's photo picker for **Choose
 * photos**, and "create document" for **Save a copy**
 * (docs/apps/meals/spec.md, "Taking a photo", "Choosing photos" and
 * "Saving a copy"). Photos enter and leave an app only through them, and
 * it keeps no lasting permission. [rememberPhotoActions] starts them.
 *
 * The answer of a picker comes from another app, so an app takes only a
 * document of another app's content provider, with the check that every
 * backup uses (`BackupDocuments.isFromAnotherApp`): never a `file:` path,
 * which it would open as itself, and never a provider of its own. So an
 * app that poses as a picker cannot make it read or overwrite its own
 * files.
 */
object PhotoIntents {
    /** The type of a stored photo, and of its copy. */
    private const val JPEG = "image/jpeg"

    /**
     * Android's camera, `MediaStore.ACTION_IMAGE_CAPTURE`, that writes the
     * photo into [capture]. It grants reading and writing of that one
     * address for this one start: some camera apps open it with "rw" to add
     * details after the photo. The app asks for no camera permission, and
     * must not declare it: the camera app takes the photo with its own.
     */
    fun takeIntent(capture: Uri): Intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        .putExtra(MediaStore.EXTRA_OUTPUT, capture)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri("", capture) }

    /** The grant of [capture] ends once the camera has returned, or could not start. */
    fun revokeCapture(context: Context, capture: Uri) {
        context.revokeUriPermission(capture, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    /**
     * Android's photo picker, `MediaStore.ACTION_PICK_IMAGES`, for images.
     * With two or more [freePlaces] it asks for at most that many, and
     * never for more than [mostPhotos], the most that the app's form holds.
     * With one it leaves the extra out, and the picker takes one photo:
     * Android refuses a maximum of 1. This is the system's own action, never
     * the picker of Google Play services.
     */
    fun chooseIntent(freePlaces: Int, mostPhotos: Int): Intent = Intent(MediaStore.ACTION_PICK_IMAGES).setType(IMAGES).apply {
        if (freePlaces > 1) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, freePlaces.coerceAtMost(mostPhotos))
    }

    /**
     * What the photo picker gave, in the picked order: none if the user went
     * back. Only documents of another app than [context]'s are taken, each
     * provider looked up once, by its name without a user before it. Any
     * other answer counts as leaving the picker. Only the first [mostPhotos]
     * are looked at, since the form holds no more: an app that poses as the
     * picker cannot stall this one with an answer of thousands.
     */
    fun pickedOf(resultCode: Int, data: Intent?, context: Context, mostPhotos: Int): List<Uri> {
        if (resultCode != Activity.RESULT_OK || data == null) return emptyList()
        val clip = data.clipData
        val given = if (clip != null) {
            (0 until minOf(clip.itemCount, mostPhotos)).mapNotNull { clip.getItemAt(it).uri }
        } else {
            listOfNotNull(data.data)
        }
        val ofAnotherApp = HashMap<String, Boolean>()
        return given.filter { uri ->
            ofAnotherApp.getOrPut("${uri.scheme}://${uri.authority?.substringAfterLast('@')}") { BackupDocuments.isFromAnotherApp(uri, context) }
        }
    }

    /** The "create document" screen for a JPEG named [name], such as `meal-2026-12-16-1305-2.jpg`. */
    fun copyIntent(name: String): Intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType(JPEG)
        .putExtra(Intent.EXTRA_TITLE, name)

    /**
     * The document the "create document" screen made, if it is a document
     * of another app than [context]'s, or null, as when the user went back.
     */
    fun chosenOf(resultCode: Int, data: Intent?, context: Context): Uri? =
        data?.data?.takeIf { resultCode == Activity.RESULT_OK && BackupDocuments.isFromAnotherApp(it, context) }

    private const val IMAGES = "image/*"
}
