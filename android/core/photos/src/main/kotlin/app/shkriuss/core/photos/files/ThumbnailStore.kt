package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.FileCrypto
import java.io.ByteArrayInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The thumbnails of the files of an app ("Thumbnails" in
 * docs/architecture/large-files.md): one small encrypted file for each, in
 * a folder beside the one of the streams, named by the file's `id`. Each
 * has a random key of its own, which lies wrapped at its start, and is bound
 * to [thumbnailIdOf] the file.
 *
 * The app makes every thumbnail itself, and can always make it again. So
 * one that is lost or damaged is no error, and nothing here is flushed to
 * the storage.
 *
 * It belongs to the [StreamStore] of the app, which removes a thumbnail with
 * the stream of its file: no app can forget one. An app that makes none has
 * no such folder.
 */
class ThumbnailStore internal constructor(filesFolder: File) {
    /** The folder of the thumbnails. It is made with the first one. */
    val folder: File = File(filesFolder.parentFile, FOLDER)

    /** Held while a thumbnail is written, from the seal of its key on, and while the move of the file keys ends. */
    private val writing = Mutex()

    /** The thumbnail of the file [id] as it is stored, encrypted, or null if there is none. [open] opens it. */
    internal fun stored(id: String): ByteArray? {
        val file = File(folder, id)
        return try {
            if (file.length() > MOST_BYTES) ByteArray(0) else file.readBytes()
        } catch (_: IOException) {
            null
        }
    }

    /**
     * Decrypts [stored], the thumbnail of the file [id]. One that does not
     * open gives null and is deleted: it is made again. Throws a
     * [BlobException] if the app cannot use its file keys now: that says
     * nothing against the thumbnail.
     *
     * It loads the file keys into memory. So ask whether the app may use them
     * right before it, and not only before the read from the storage.
     */
    internal fun open(id: String, stored: ByteArray, files: FileCrypto): ByteArray? {
        val content = try {
            contentOf(id, stored, files)
        } catch (refused: BlobException) {
            if (refused.answer == BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW) throw refused
            null
        }
        if (content == null) remove(id)
        return content
    }

    /** The content of [stored], the thumbnail of the file [id], or null if its first bytes are not those of a thumbnail. */
    private fun contentOf(id: String, stored: ByteArray, files: FileCrypto): ByteArray? {
        if (stored.size < LENGTH_BYTES) return null
        val length = ByteBuffer.wrap(stored).getShort().toInt() and 0xFFFF
        val start = LENGTH_BYTES + length
        if (length !in 1..MOST_BYTES_OF_A_KEY || start > stored.size) return null
        val thumbnailId = thumbnailIdOf(id)
        val key = files.unwrap(thumbnailId, stored.copyOfRange(LENGTH_BYTES, start))
        return key.decryptingStream(thumbnailId, ByteArrayInputStream(stored, start, stored.size - start)).use { it.readBytes() }
    }

    /**
     * Stores [content] as the thumbnail of the file [id], with a new key, in
     * place of the one before. Throws an [IOException] if the phone cannot
     * store it, and a [BlobException], which is one, if the app cannot use its
     * file keys now.
     *
     * The file can be erased meanwhile. Whoever erases it removes its stream
     * first and its thumbnail next. So this asks [isHere] last, whether the
     * stream is there, and then either of the two deletes the thumbnail.
     */
    internal suspend fun write(id: String, content: ByteArray, files: FileCrypto, isHere: () -> Boolean): Unit = writing.withLock {
        val thumbnailId = thumbnailIdOf(id)
        val key = files.newFileKey()
        val wrapped = files.wrap(thumbnailId, key)
        folder.mkdirs()
        val part = File(folder, id + PART)
        val file = File(folder, id)
        try {
            DataOutputStream(part.outputStream()).use { output ->
                output.writeShort(wrapped.size)
                output.write(wrapped)
                key.encryptingStream(thumbnailId, output).use { it.write(content) }
            }
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (failed: IOException) {
            part.delete()
            throw failed
        }
        if (!isHere()) file.delete()
    }

    /** Removes the thumbnail of the file [id], if it is there. False if it is there and could not be removed: the next start tries again. */
    internal fun remove(id: String): Boolean = delete(File(folder, id))

    /** What the folder holds now: nothing if there is no folder, and null if it is there and cannot be listed. */
    internal fun list(): List<File>? = if (!folder.exists()) emptyList() else folder.listFiles()?.toList()

    /**
     * Removes each of [listed] whose file is not in [keep], and every part: a
     * thumbnail that is being written is not stored then, and is made again.
     * False if something could not be removed.
     */
    internal fun removeAllBut(listed: List<File>, keep: Set<String>): Boolean =
        listed.fold(true) { removed, file -> (file.name in keep || delete(file)) && removed }

    /**
     * Removes every thumbnail, and runs [then] before another is written: the
     * move of the file keys ends there, and the key that sealed them goes.
     * False, without [then], if a thumbnail could not be removed.
     */
    internal suspend fun removeAllAnd(then: suspend () -> Boolean): Boolean = writing.withLock {
        val listed = list()
        listed != null && removeAllBut(listed, keep = emptySet()) && then()
    }

    private fun delete(file: File): Boolean = file.delete() || !file.exists()

    private companion object {
        const val FOLDER = "thumbnails"
        const val PART = ".part"

        /** The bytes at the start that say how long the wrapped key is. */
        const val LENGTH_BYTES = 2
        const val MOST_BYTES_OF_A_KEY = 1_024

        /** No thumbnail comes near it. What is longer was not written by the app, and is not read into memory. */
        const val MOST_BYTES = 2_000_000L
    }
}

/**
 * The ID that the key and the bytes of a thumbnail are bound to: the one of
 * its file, [fileId], with the version digit 8 in place of 4. No record has
 * such an ID, so a thumbnail never opens as a file, nor in the place of
 * another thumbnail.
 */
internal fun thumbnailIdOf(fileId: String): String = fileId.replaceRange(VERSION_DIGIT, VERSION_DIGIT + 1, "8")

/** Where the version digit stands in the 36 characters of an ID. */
private const val VERSION_DIGIT = 14
