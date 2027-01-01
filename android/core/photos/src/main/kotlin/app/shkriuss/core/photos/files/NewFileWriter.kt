package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.FileCrypto
import app.shkriuss.core.crypto.FileKey
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How the writing of a new file ended ([NewFileWriter.write]). */
sealed interface FileWritten {
    /** Its stream is stored, and [FileRecords] keeps it until the app writes its record or drops it. */
    class Kept(val file: NewFile) : FileWritten

    /** The app locked just before the key: nothing was written. The file can be written once the keys may be used again. */
    data object Locked : FileWritten

    /** No new file key can be sealed now. Nothing of the file is kept. */
    data object KeysNotUsable : FileWritten

    /** The phone could not store the key or the stream: it may be full. Nothing of the file is kept. */
    data object NotStored : FileWritten
}

/**
 * The whole content of a new file whose stream has no name and whose record
 * is not written yet, for an app that looks into a file before it takes it,
 * as Photos does for the time of a photo ("Adding photos and videos" in
 * docs/apps/photos/spec.md). It is read back from the encrypted part, in
 * memory, with the key that wrote it: so it can be read also if the app
 * locked meanwhile.
 */
class NewContent internal constructor(
    private val id: String,
    private val key: FileKey,
    private val part: File,
    /** Its length in bytes. */
    val size: Long,
) {
    /**
     * Opens it to be read from any place. Throws an [IOException] if the
     * storage does not give back what was just written. Close it before the
     * look ends.
     */
    fun open(): OpenPlaces {
        val input = FileChannel.open(part.toPath(), StandardOpenOption.READ)
        val decrypting = try {
            key.decryptingChannel(id, size, input)
        } catch (failed: Exception) {
            input.close()
            throw failed
        }
        // Nothing is noted of damage: a file with no record has no state.
        return OpenPlaces(decrypting, onDamage = {})
    }
}

/**
 * Writes the encrypted stream of a new file, before its record exists.
 *
 * Holding [fileKeys], so that the move of the file keys never finishes
 * while a key is wrapped before its record exists, it reserves the file's
 * `id`, makes and wraps its key, encrypts the content into `<id>.part`,
 * flushes it and renames it. The `id` stays reserved, and [records] keeps
 * the wrapped key, until the app writes the record or drops the file.
 *
 * No new file key is made while [fileKeysUsable] says no: the app is off
 * the screen, or locked (docs/security/crypto-design.md, "Keys in
 * memory", point 5). Once the key is made, the stream is finished also if
 * the app locks or the caller is cancelled.
 */
class NewFileWriter(
    private val records: FileRecords,
    private val files: FileCrypto,
    private val fileKeysUsable: Flow<Boolean>,
    private val fileKeys: Mutex,
) {
    /**
     * Writes the file that [content] writes into the stream it is given. An
     * [IOException] of [content] is [FileWritten.NotStored]; anything else
     * it throws is thrown on, and nothing of the file is kept either. It
     * reads and writes: call it off the main thread.
     *
     * [look] may read the whole content before the stream gets its name, and
     * what it throws counts as if [content] threw it: so an app that finds
     * that it does not need the file ends it there. It holds up the move of
     * the file keys, so it must end by itself, also while the app is locked.
     */
    suspend fun write(look: suspend (NewContent) -> Unit = {}, content: (OutputStream) -> Unit): FileWritten =
        fileKeys.withLock { if (fileKeysUsable.first()) store(look, content) else FileWritten.Locked }

    /** Reserves an `id`, makes and wraps a key, and stores [content] under it. The caller holds [fileKeys]. */
    private suspend fun store(look: suspend (NewContent) -> Unit, content: (OutputStream) -> Unit): FileWritten {
        val id = records.reserveFileId()
        var kept = false
        try {
            val key = files.newFileKey()
            val wrapped = try {
                files.wrap(id, key)
            } catch (keys: BlobException) {
                // A lock takes the keys away and then closes the gate: a lock that came after the last look at it.
                val locked = keys.answer == BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW && !fileKeysUsable.first()
                return if (locked) FileWritten.Locked else FileWritten.KeysNotUsable
            } catch (_: IOException) {
                // The first file key of an app with no recovery key is stored here: the phone may be full.
                return FileWritten.NotStored
            }
            // Once the key is made, the stream is finished, also if the app locks or the caller goes meanwhile.
            return withContext(NonCancellable) {
                val part = try {
                    records.store.startPart(id)
                } catch (_: IOException) {
                    return@withContext FileWritten.NotStored
                }
                val size = try {
                    val counted = CountedOutput(key.encryptingStream(id, part.output))
                    counted.use(content)
                    look(NewContent(id, key, records.store.part(id), counted.count))
                    part.finish()
                    counted.count
                } catch (failed: Throwable) {
                    // Whatever stopped it, nothing of the file stays: the content may come from another app, which fails in its own way.
                    part.abandon()
                    records.store.remove(id)
                    if (failed is IOException) return@withContext FileWritten.NotStored
                    throw failed
                }
                val file = NewFile(id, size, wrapped)
                kept = true
                records.keepNewFile(file)
                FileWritten.Kept(file)
            }
        } finally {
            if (!kept) records.releaseFileId(id)
        }
    }

    /** Passes everything on to [output], and counts the bytes. */
    private class CountedOutput(private val output: OutputStream) : OutputStream() {
        /** How many bytes went through. */
        var count = 0L
            private set

        override fun write(byte: Int) {
            output.write(byte)
            count++
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            output.write(bytes, offset, length)
            count += length
        }

        override fun flush() = output.flush()

        override fun close() = output.close()
    }
}
