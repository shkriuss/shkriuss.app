package app.shkriuss.feature.meals

import app.shkriuss.core.crypto.StreamLength
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicLong

/**
 * The files of Meals on this phone only (docs/apps/meals/spec.md, "On this
 * phone only"): in the folder [folder], `photos/`, the stream of each
 * photo, named by the photo's `id`, and `<id>.part` while one is written;
 * and in the folder [cameraFolder], `camera/`, the capture file that the
 * system camera writes a photo into, until its photo is made. The
 * database is the truth: a stream is written before its record and
 * removed after its record is wiped, so a stop leaves at most a stream
 * that no record needs.
 */
class PhotoStore(
    /** The folder of the streams. It is made when the first stream is written. */
    val folder: File,
    /** The folder of the capture file. It is made when the camera first starts. */
    private val cameraFolder: File,
) {
    private val changes = AtomicLong()

    /** Held while the capture file is made or removed. */
    private val captureLock = Any()

    /** True from [newCapture] to [removeCapture]: this run of Meals waits for the camera, or makes a photo from its file. */
    private var captureInUse = false

    /** Counts the streams written, moved in and removed while Meals runs: what was worked out from the folder is out of date once it moves. */
    val changeCount: Long get() = changes.get()

    /**
     * The `id` of each photo whose stream a restore moves in now: its
     * record is there, and its stream comes next. While it does not, sync
     * must not take the photo for one that is not on this phone.
     */
    @Volatile
    var movingIn: Set<String> = emptySet()

    /** The stream of the photo [id]. It may not exist. */
    fun stream(id: String): File = File(folder, id)

    /** Where the stream of the photo [id] is written before its rename. */
    fun part(id: String): File = File(folder, id + PART)

    /** True if the stream of the photo [id] is on the phone, with the length of a stream of [size] bytes. */
    fun isWhole(id: String, size: Long): Boolean = stream(id).let { it.isFile && it.length() == StreamLength.of(size) }

    /** True if the stream of the photo [id] is on the phone, of any length. */
    fun has(id: String): Boolean = stream(id).isFile

    /**
     * Opens `<id>.part` for a new stream. Write the stream into
     * [PartWriter.output], then [PartWriter.finish] it: it is flushed to
     * storage, renamed to `<id>` and the folder is flushed.
     */
    fun startPart(id: String): PartWriter {
        folder.mkdirs()
        return PartWriter(id, FileOutputStream(part(id)))
    }

    /** One stream being written as `<id>.part`. Close it with [finish] or [abandon]. */
    inner class PartWriter internal constructor(private val id: String, private val file: FileOutputStream) {
        /** Where the stream goes. Closing it does not close the file: [finish] does, after it flushed it. */
        val output: OutputStream = object : OutputStream() {
            override fun write(byte: Int) = file.write(byte)

            override fun write(bytes: ByteArray, offset: Int, length: Int) = file.write(bytes, offset, length)

            override fun close() = Unit
        }

        /** Flushes the part to storage, closes it, renames it to `<id>` and flushes the folder. */
        fun finish() {
            file.use { it.fd.sync() }
            Files.move(part(id).toPath(), stream(id).toPath(), StandardCopyOption.ATOMIC_MOVE)
            changes.incrementAndGet()
            flushFolder(folder)
        }

        /** Closes the part and deletes it: the photo is not added. */
        fun abandon() {
            try {
                file.close()
            } catch (_: IOException) {
                // The part goes all the same.
            }
            part(id).delete()
        }
    }

    /**
     * Moves a stream of a restore or of sync in as the stream of the photo
     * [id]: [move] renames it to the file it is given, which it replaces.
     * Then the folder is flushed, so the rename survives a power loss.
     */
    fun moveIn(id: String, move: (File) -> Unit) {
        folder.mkdirs()
        try {
            move(stream(id))
        } finally {
            changes.incrementAndGet()
        }
        flushFolder(folder)
    }

    /** Removes the stream of the photo [id], if it is there. False if it is there and could not be removed: the next start tries again. */
    fun remove(id: String): Boolean {
        val stream = stream(id)
        if (!stream.exists()) return true
        return stream.delete().also { changes.incrementAndGet() }
    }

    /**
     * Removes every stream in [listed] that is not in [keep], and every
     * `.part` file whose `id` is not in [keep]. [keep] holds the `id` of
     * every photo that is not wiped, and of every new photo and photo
     * being made. Returns false if something could not be removed: the
     * next start tries again.
     */
    fun removeAllBut(listed: List<File>, keep: Set<String>): Boolean = listed.fold(true) { removed, file ->
        val id = file.name.removeSuffix(PART)
        if (id in keep) removed else file.delete().also { changes.incrementAndGet() } && removed
    }

    /**
     * What the folder holds now: nothing if there is no folder yet, and
     * null if it is there and cannot be listed. A sweep lists it before it
     * reads which photos to keep, so a stream written after the list is
     * not in it.
     */
    fun list(): List<File>? = if (!folder.exists()) emptyList() else folder.listFiles()?.toList()

    /** The capture file, `camera/capture.jpg`. It is not encrypted, and it is there only while the camera has it. */
    val capture: File
        get() = File(cameraFolder, CAPTURE)

    /**
     * Makes an empty capture file for the camera to write into, cutting
     * an old one to zero first: there is one at a time
     * (docs/apps/meals/spec.md, "Taking a photo", point 1). Throws
     * [IOException] if it cannot be made, as on a full phone.
     */
    fun newCapture(): File = synchronized(captureLock) {
        if (!cameraFolder.isDirectory && !cameraFolder.mkdirs()) throw IOException("No folder for the camera")
        // Opened to write, which cuts an old capture file to zero or makes a new, empty one.
        FileOutputStream(capture).use { it.fd.sync() }
        flushFolder(cameraFolder)
        captureInUse = true
        capture
    }

    /**
     * Removes the capture file: it is cut to zero first, so that a file
     * that cannot be deleted holds nothing of the photo
     * (docs/apps/meals/spec.md, "A write fails"). False if it is there and
     * could not be removed: the next start and the next backup try again
     * ([removeLeftCapture]).
     */
    fun removeCapture(): Boolean = synchronized(captureLock) {
        captureInUse = false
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
     * run of Meals, or one that [removeCapture] could not remove. It leaves
     * alone the file that the camera has now. False if it is there and could
     * not be removed.
     */
    fun removeLeftCapture(): Boolean = synchronized(captureLock) { captureInUse || removeCapture() }

    /** Makes a rename in [directory] survive a power loss. */
    private fun flushFolder(directory: File) {
        FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
    }

    private companion object {
        const val PART = ".part"
        const val CAPTURE = "capture.jpg"
    }
}
