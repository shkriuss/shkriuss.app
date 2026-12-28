package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.FileCrypto
import java.io.IOException
import java.io.OutputStream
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
     */
    suspend fun write(content: (OutputStream) -> Unit): FileWritten =
        fileKeys.withLock { if (fileKeysUsable.first()) store(content) else FileWritten.Locked }

    /** Reserves an `id`, makes and wraps a key, and stores [content] under it. The caller holds [fileKeys]. */
    private suspend fun store(content: (OutputStream) -> Unit): FileWritten {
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
