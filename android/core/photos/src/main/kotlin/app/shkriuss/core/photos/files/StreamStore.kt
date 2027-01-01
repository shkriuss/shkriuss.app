package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.DatabaseWithFiles
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.atomic.AtomicLong

/**
 * The encrypted files of an app on this phone (docs/apps/meals/spec.md,
 * "On this phone only"): in [folder], the stream of each file, named by
 * the file's `id`, and `<id>.part` while one is written. The app's
 * database is the truth: a stream is written before its record and
 * removed after its record is wiped, so a stop leaves at most a stream
 * that no record needs.
 *
 * The folder is the one that the app's [DatabaseWithFiles] names, and
 * never another: a damaged database that is put aside then takes the files
 * with it. Files that stay behind are deleted at the next start
 * (docs/architecture/data.md, "A damaged file").
 */
class StreamStore(databaseFile: DatabaseWithFiles) {
    /** The folder of the streams, in the app's no-backup files folder. It is made when the first stream is written. */
    val folder: File = databaseFile.filesFolder

    /** The thumbnails of the files, if the app makes any. Each goes with the stream of its file. */
    val thumbnails: ThumbnailStore = ThumbnailStore(folder)

    private val changes = AtomicLong()

    /** Counts the streams written, moved in and removed while the app runs: what was worked out from the folder is out of date once it moves. */
    val changeCount: Long get() = changes.get()

    /**
     * The `id` of each file whose stream a restore moves in now, because
     * the one here is missing or damaged: its record is there, and its
     * stream comes next. While it does not, sync must not take the file for
     * one that is not on this phone.
     */
    @Volatile
    var movingIn: Set<String> = emptySet()

    /** The stream of the file [id]. It may not exist. */
    fun stream(id: String): File = File(folder, id)

    /** Where the stream of the file [id] is written before its rename. */
    fun part(id: String): File = File(folder, id + PART)

    /** True if the stream of the file [id] is on the phone, with the length of a stream of [size] bytes. */
    fun isWhole(id: String, size: Long): Boolean = stream(id).let { it.isFile && it.length() == StreamLength.of(size) }

    /**
     * False only if it is certain that the stream of the file [id] is not
     * here with the length of a stream of [size] bytes: a look at the
     * storage can fail once, and says nothing against the file then.
     */
    fun mayBeWhole(id: String, size: Long): Boolean = try {
        Files.readAttributes(stream(id).toPath(), BasicFileAttributes::class.java)
            .let { it.isRegularFile && it.size() == StreamLength.of(size) }
    } catch (_: NoSuchFileException) {
        false
    } catch (_: IOException) {
        true
    }

    /** True if the stream of the file [id] is on the phone, of any length. */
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

        /** Closes the part and deletes it: the file is not added. */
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
     * Moves a stream of a restore or of sync in as the stream of the file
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

    /**
     * Moves [fetched], a stream that sync fetched and checked, in as the
     * stream of the file [id]. It is flushed to storage before the rename,
     * and the folder after it. [renamed] is called once the rename is done:
     * from then on the stream of before is gone, also if the flush after it
     * fails. If anything fails, [fetched] is deleted and this throws
     * [IOException].
     */
    fun moveFetchedIn(id: String, fetched: File, renamed: () -> Unit) {
        try {
            FileOutputStream(fetched, true).use { it.fd.sync() }
            moveIn(id) { target ->
                Files.move(fetched.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                renamed()
            }
        } catch (failed: IOException) {
            fetched.delete()
            throw failed
        }
    }

    /**
     * Removes the stream of the file [id] and then its thumbnail, if they are
     * there. False if one is there and could not be removed: the next start
     * tries again.
     */
    fun remove(id: String): Boolean {
        val stream = stream(id)
        val isGone = !stream.exists() || stream.delete().also { changes.incrementAndGet() }
        return thumbnails.remove(id) && isGone
    }

    /**
     * Removes every stream in [listed] that is not in [keep], and every
     * `.part` file whose `id` is not in [keep]. [keep] holds the `id` of
     * every file that is not wiped, and of every new file and file being
     * made. Returns false if something could not be removed: the next start
     * tries again.
     */
    fun removeAllBut(listed: List<File>, keep: Set<String>): Boolean = listed.fold(true) { removed, file ->
        val id = file.name.removeSuffix(PART)
        if (id in keep) removed else file.delete().also { changes.incrementAndGet() } && removed
    }

    /**
     * What the folder holds now: nothing if there is no folder yet, and
     * null if it is there and cannot be listed. A sweep lists it before it
     * reads which files to keep, so a stream written after the list is not
     * in it.
     */
    fun list(): List<File>? = if (!folder.exists()) emptyList() else folder.listFiles()?.toList()

    private companion object {
        const val PART = ".part"
    }
}

/** Makes a rename in [folder] survive a power loss. */
internal fun flushFolder(folder: File) {
    FileChannel.open(folder.toPath(), StandardOpenOption.READ).use { it.force(true) }
}
