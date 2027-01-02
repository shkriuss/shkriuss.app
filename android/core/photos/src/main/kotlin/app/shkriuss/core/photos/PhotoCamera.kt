package app.shkriuss.core.photos

import android.net.Uri
import app.shkriuss.core.photos.files.flushFolder
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * The capture files of an app, which the system camera writes photos into
 * until the app has made the stored photos from them
 * (docs/apps/meals/spec.md, "Taking a photo").
 *
 * Each camera that a form starts gets a file of its own, with a new random
 * name. Two windows of an app can each have a camera open, and a photo can
 * still wait to be made after its form closed: with one file for all, one
 * camera would write over the photo of the other.
 *
 * Which files are in use lives in memory only. So a new run of the app,
 * after Android stopped it while a camera was open, refuses that camera,
 * and removes its file ([removeLeftCaptures]). An app that keeps the photo
 * instead takes the file back first ([takeLeftCaptures]).
 */
class PhotoCamera(
    /** The folder of the capture files, in the app's no-backup files folder. Nothing else is in it. It is made when the camera first starts. */
    val folder: File,
    /** The authority of the app's camera provider, as its manifest declares it. */
    val authority: String,
) {
    /** Held while a capture file is made or removed, and while [inUse] is read. */
    private val lock = Any()

    private val inUse = mutableListOf<CaptureFile>()

    /** The capture files that this run of the app made and did not remove yet. */
    val captures: List<CaptureFile>
        get() = synchronized(lock) { inUse.toList() }

    /**
     * Makes an empty capture file for one start of the camera
     * (docs/apps/meals/spec.md, "Taking a photo", point 1). The app waits
     * for that camera from now on. Throws [IOException] if the file cannot
     * be made, as on a full phone. Nothing of it stays then.
     */
    fun newCapture(): CaptureFile = synchronized(lock) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("No folder for the camera")
        val name = "${UUID.randomUUID()}.jpg"
        val file = File(folder, name)
        try {
            FileOutputStream(file).use { it.fd.sync() }
            flushFolder(folder)
        } catch (notMade: IOException) {
            file.delete()
            throw notMade
        }
        captureOf(file, isWaiting = true)
    }

    private fun captureOf(file: File, isWaiting: Boolean): CaptureFile {
        val uri = Uri.Builder().scheme("content").authority(authority).path(file.name).build()
        return CaptureFile(file, uri, ::remove, isWaiting).also { inUse += it }
    }

    /**
     * Takes back the capture files that an earlier run of the app left, so
     * that they are in use as if this one had made them. With [areWaiting]
     * their cameras may still write, also one that Android starts the app
     * for: call it before the app hands out its [CameraHost.camera]. Only
     * the first call finds them. Null if the folder cannot be read just now.
     * A photo may be there then: call this again, and [removeLeftCaptures]
     * only once it worked.
     */
    fun takeLeftCaptures(areWaiting: Boolean): List<CaptureFile>? = synchronized(lock) {
        if (!folder.exists()) return emptyList()
        val known = inUse.map { it.file }
        folder.listFiles()?.filter { it !in known }?.map { captureOf(it, areWaiting) }
    }

    private fun remove(capture: CaptureFile): Boolean = synchronized(lock) {
        inUse -= capture
        clear(capture.file)
    }

    /**
     * Removes every capture file that nothing needs any more: those of an
     * earlier run of the app, and those that [CaptureFile.remove] could not
     * remove. It leaves alone the files that are in use now. An app calls
     * it at each start and before each backup. False if one is there and
     * could not be removed, or if the folder cannot be read.
     */
    fun removeLeftCaptures(): Boolean = synchronized(lock) {
        if (!folder.exists()) return true
        val left = folder.listFiles() ?: return false
        val needed = inUse.map { it.file }
        left.fold(true) { removed, file -> (file in needed || clear(file)) && removed }
    }

    /** Cuts [file] to zero, so that it holds nothing of the photo if it cannot be deleted, and deletes it. False if it is still there. */
    private fun clear(file: File): Boolean {
        if (!file.exists()) return true
        try {
            FileOutputStream(file).use { it.fd.sync() }
        } catch (_: IOException) {
            // The delete may still work.
        }
        return file.delete()
    }
}

/**
 * The file that one camera writes its photo into. It is not encrypted, so
 * it is there only from the start of that camera until its photo is made,
 * the camera gave none, or the form closed ([PhotoCamera.newCapture] makes
 * it).
 */
class CaptureFile internal constructor(
    /** Where it is. */
    val file: File,
    /** Its `content:` address, which the camera writes into through [CameraProvider]. */
    val uri: Uri,
    private val removeFile: (CaptureFile) -> Boolean,
    isWaiting: Boolean,
) {
    /** True while the app waits for this camera. Only then does [CameraProvider] open the file. */
    @Volatile
    var isWaiting: Boolean = isWaiting
        private set

    /** True if the camera wrote nothing into it, or if it is gone. */
    val isEmpty: Boolean get() = file.length() == 0L

    /** The camera returned, could not start, or its form closed: it can write no more. */
    fun end() {
        isWaiting = false
    }

    /**
     * Ends the wait for the camera and removes the file: it is cut to zero
     * first, so that a file that cannot be deleted holds nothing of the
     * photo (docs/apps/meals/spec.md, "A write fails"). False if it is still
     * there: the next start and the next backup try again
     * ([PhotoCamera.removeLeftCaptures]). Once it is gone, this does nothing.
     */
    fun remove(): Boolean {
        end()
        return removeFile(this)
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
