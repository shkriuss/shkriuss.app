package app.shkriuss.core.photos

import android.net.Uri
import app.shkriuss.core.photos.files.flushFolder
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The one capture file of an app, which the system camera writes a photo
 * into until the app has made the stored photo from it, and whether this
 * run of the app waits for the camera (docs/apps/meals/spec.md, "Taking a
 * photo").
 *
 * The app waits from the moment its form made the empty capture file and
 * the camera may start, until the camera returned, could not start, or
 * the form closed. Only then does [CameraProvider] open the capture file.
 * That lives in memory only, so a new run of the app, after Android
 * stopped it while the camera was open, refuses the camera.
 */
class PhotoCamera(
    /** The folder of the capture file, in the app's no-backup files folder. It is made when the camera first starts. */
    private val folder: File,
    /** The authority of the app's camera provider, as its manifest declares it. */
    val authority: String,
) {
    /** Held while the capture file is made or removed. */
    private val lock = Any()

    /** True from [newCapture] to [removeCapture]: this run of the app waits for the camera, or makes a photo from its file. */
    private var inUse = false

    /** True while this run waits for the camera. */
    @Volatile
    var isWaiting: Boolean = false
        private set

    /** The capture file, `capture.jpg`. It is not encrypted, and it is there only while the camera has it. */
    val capture: File
        get() = File(folder, CAPTURE)

    /** The `content:` address of the capture file, which the camera writes into. */
    val captureUri: Uri
        get() = Uri.Builder().scheme("content").authority(authority).path(CAPTURE).build()

    /** The camera may start now. */
    fun start() {
        isWaiting = true
    }

    /** The camera returned, could not start, or its form closed. */
    fun end() {
        isWaiting = false
    }

    /**
     * Makes an empty capture file for the camera to write into, cutting
     * an old one to zero first: there is one at a time
     * (docs/apps/meals/spec.md, "Taking a photo", point 1). Throws
     * [IOException] if it cannot be made, as on a full phone.
     */
    fun newCapture(): File = synchronized(lock) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("No folder for the camera")
        // Opened to write, which cuts an old capture file to zero or makes a new, empty one.
        FileOutputStream(capture).use { it.fd.sync() }
        flushFolder(folder)
        inUse = true
        capture
    }

    /**
     * Removes the capture file: it is cut to zero first, so that a file
     * that cannot be deleted holds nothing of the photo
     * (docs/apps/meals/spec.md, "A write fails"). False if it is there and
     * could not be removed: the next start and the next backup try again
     * ([removeLeftCapture]).
     */
    fun removeCapture(): Boolean = synchronized(lock) {
        inUse = false
        val file = capture
        if (!file.exists()) return true
        try {
            FileOutputStream(file).use { it.fd.sync() }
        } catch (_: IOException) {
            // The delete may still work.
        }
        file.delete()
    }

    /**
     * Removes a capture file that nothing needs any more: one of an earlier
     * run of the app, or one that [removeCapture] could not remove. It
     * leaves alone the file that the camera has now. An app calls it at
     * each start and before each backup. False if it is there and could not
     * be removed.
     */
    fun removeLeftCapture(): Boolean = synchronized(lock) { inUse || removeCapture() }

    private companion object {
        const val CAPTURE = "capture.jpg"
    }
}

/**
 * The app class of an app with a camera. Android creates [CameraProvider]
 * itself, so it reaches the app's [PhotoCamera] through the app class.
 */
interface CameraHost {
    /** The app's one [PhotoCamera]. */
    val camera: PhotoCamera
}
