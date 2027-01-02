package app.shkriuss.core.photos.files

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

/**
 * Whether Android leaves the place in the pictures and videos that the user
 * picks (docs/architecture/large-files.md, "The place in a picture").
 *
 * Without [PERMISSION], Android writes zeros over the place before the app
 * gets a byte, and tells nobody. The user may then delete an original and
 * lose the place for good. So an app that promises to keep originals asks
 * for it before the first pick, and says what is missing without it. The
 * permission lets the app see no picture that was not picked.
 *
 * The app asks again only if the user never said no. Android can take the
 * permission back from an app that was not used for months.
 */
class PlacesInPictures(private val context: Context, private val phone: FilesOnPhone) {
    /** True if Android leaves the place where it is. */
    fun areKept(): Boolean = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** True if the app should ask, with its own words first, before it opens the picker. */
    fun mustAsk(): Boolean = !areKept() && !phone.placesWereRefused()

    /** The user answered the app's own words or Android's question. If that was no yes, [mustAsk] stays false from now on. */
    fun answered() {
        if (!areKept()) phone.keepPlacesRefused()
    }

    /** The page of Android's settings for this app, where the user can change the answer. */
    fun settingsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    companion object {
        /** What Android's question is for. Only the manifest of an app that asks declares it. */
        const val PERMISSION: String = Manifest.permission.ACCESS_MEDIA_LOCATION
    }
}
