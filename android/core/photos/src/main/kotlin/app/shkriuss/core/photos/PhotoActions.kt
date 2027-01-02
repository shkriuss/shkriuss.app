package app.shkriuss.core.photos

import android.app.Activity
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.shkriuss.core.photos.files.ChosenDocument
import app.shkriuss.core.photos.files.CopyTarget

/**
 * The form that adds photos, as the three system screens that
 * [rememberPhotoActions] starts need it. The app's ViewModel of the form
 * implements it, with [PhotoQueue] for the photos of the form and
 * [PhotosOnScreen] for the copies (docs/apps/meals/spec.md, "Taking a
 * photo", "Choosing photos" and "Saving a copy").
 */
interface PhotoForm {
    /**
     * **Take a photo**: makes the empty capture file, and returns true if
     * the camera may start. False if no photo may be added now, so that a
     * second press finds the camera open.
     */
    fun takePhoto(): Boolean

    /** The address of the capture file of the form's camera, which [takePhoto] made, or null if it has none, as when it closed in that moment. */
    val captureUri: Uri?

    /** The camera could not start: no camera app takes the photo. The capture file goes. */
    fun noCameraApp()

    /**
     * The camera returned. The capture file decides, not the answer
     * [tookPhoto]: Android says "cancelled" for a camera app that crashed
     * too, so what the file holds is added whatever the answer.
     */
    fun cameraReturned(tookPhoto: Boolean)

    /** **Choose photos**: the number of photos the picker may give, or null if no picker may open now. */
    fun choosePhotos(): Int?

    /** The picker returned [picked], in the picked order, or nothing. */
    fun photosPicked(picked: List<PhotoSource>)

    /** True while **Save a copy** writes: one copy at a time. */
    val isCopying: Boolean

    /** The file name **Save a copy** offers for the photo the view shows, or null when no photo shows. */
    fun copyName(): String?

    /** **Save a copy** of the photo [photoId] into [target]. The form may have read none of its photos yet, after a stop of the app. */
    fun saveCopyOf(photoId: String, target: CopyTarget)
}

/** What a form and its photo view can start: the camera, the photo picker, and "create document" for a copy. */
class PhotoActions internal constructor(
    /** **Take a photo**. */
    val takePhoto: () -> Unit,
    /** **Choose photos**. */
    val choosePhotos: () -> Unit,
    /** **Save a copy** of the photo with this `id`. */
    val saveCopy: (photoId: String) -> Unit,
)

/**
 * The three system screens of [form], each started once at a time
 * (docs/apps/meals/spec.md, "Taking a photo", "Choosing photos" and
 * "Saving a copy"):
 *
 * - **Take a photo**: the form makes the empty capture file, then
 *   Android's camera starts with the grant of that file's one address
 *   ([PhotoForm.captureUri]). When it returns, or cannot start, the
 *   grant is revoked. With no camera app, the form says so.
 * - **Choose photos**: Android's photo picker, for at most the free
 *   places, and never more than [mostPhotos], the most the form holds.
 *   What it gives goes to the form, in the picked order.
 * - **Save a copy**: "create document", with the photo's name. The answer
 *   names the photo by its `id`, so it is saved also when Android stopped
 *   the app meanwhile.
 *
 * Call it once, where it stays while other parts of the app show, so that
 * the answers do not depend on which screen shows, and come back after the
 * app lock, which keeps this saved state.
 */
@Composable
fun rememberPhotoActions(form: PhotoForm, mostPhotos: Int): PhotoActions {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val startCamera = rememberCamera(form::cameraReturned, form::noCameraApp)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        form.photosPicked(PhotoIntents.pickedOf(result.resultCode, result.data, context, mostPhotos).map { PickedPhoto(resolver, it) })
    }
    var copyOf by rememberSaveable { mutableStateOf<String?>(null) }
    val copy = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val photoId = copyOf
        copyOf = null
        val document = PhotoIntents.chosenOf(result.resultCode, result.data, context)
        if (photoId != null && document != null) form.saveCopyOf(photoId, ChosenDocument(resolver, document))
    }
    return PhotoActions(
        takePhoto = {
            // False while a photo is being made, the camera or the picker is open, or the form is full: one at a time.
            if (form.takePhoto()) form.captureUri?.let(startCamera)
        },
        choosePhotos = {
            form.choosePhotos()?.let { places ->
                try {
                    picker.launch(PhotoIntents.chooseIntent(places, mostPhotos))
                } catch (_: ActivityNotFoundException) {
                    // As if the picker was left: nothing is added, and the buttons are on again.
                    form.photosPicked(emptyList())
                }
            }
        },
        saveCopy = { photoId ->
            val name = form.copyName()
            // One "create document" at a time, and none while a copy is written.
            if (name != null && copyOf == null && !form.isCopying) {
                copyOf = photoId
                try {
                    copy.launch(PhotoIntents.copyIntent(name))
                } catch (_: ActivityNotFoundException) {
                    copyOf = null
                }
            }
        },
    )
}

/**
 * Starts Android's camera, which writes its photo into the capture file with
 * the given address ([PhotoCamera]). It gets the grant of that one address.
 * When it returns, the grant ends, and [returned] gets whether the camera
 * says that it took a photo. Without a camera app, [noCameraApp] is called.
 *
 * Call it once, where it stays while other parts of the app show, as
 * [rememberPhotoActions]: the answer also comes after the app lock, and
 * after a stop of the app.
 */
@Composable
fun rememberCamera(returned: (tookPhoto: Boolean) -> Unit, noCameraApp: () -> Unit): (capture: Uri) -> Unit {
    val context = LocalContext.current
    // What the camera may write into. It is saved: a camera can return after a stop of the app, and its grant ends then too.
    var granted by rememberSaveable { mutableStateOf<Uri?>(null) }
    val endGrant = {
        granted?.let { PhotoIntents.revokeCapture(context, it) }
        granted = null
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        endGrant()
        returned(result.resultCode == Activity.RESULT_OK)
    }
    return { capture ->
        granted = capture
        try {
            camera.launch(PhotoIntents.takeIntent(capture))
        } catch (_: ActivityNotFoundException) {
            endGrant()
            noCameraApp()
        }
    }
}
