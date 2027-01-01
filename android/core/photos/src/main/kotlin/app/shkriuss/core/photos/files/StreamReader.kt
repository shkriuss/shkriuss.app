package app.shkriuss.core.photos.files

import android.database.SQLException
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.FileKey
import app.shkriuss.core.crypto.ShkCrypto
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.StandardOpenOption
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** Whether a file can be opened, and if not, why (docs/apps/meals/spec.md, "Photos that cannot be opened"). The app gives the words. */
enum class FileState {
    /** It can be opened. */
    READY,

    /** Its stream is not on this phone. */
    NOT_ON_PHONE,

    /** No file opens now, until the recovery key is entered: the app lock was reset, or a keyset file is damaged. */
    KEYS_NOT_USABLE,

    /** It can no longer be opened: its key was given up, or needs another recovery key. */
    NO_LONGER_OPENS,

    /** It is damaged: its wrapped key or its stream is damaged, cut, or of the wrong length. */
    DAMAGED,
}

/** How a read of a stream from its start to its end went ([StreamReader.readThrough]). */
internal enum class StreamEnd {
    /** It ended without an error, with as many bytes as the file's record says. */
    WHOLE,

    /** A part of it is damaged, cut or swapped. */
    DAMAGED,

    /** The storage could not read it. This is no damage: another read may go well. */
    UNREADABLE,

    /** Every byte of it could be read. Whether they are right is not known, because its key cannot be used now. */
    NOT_JUDGED,
}

/** How a read of a stored stream went ([end]), and which [stream] of its file it read ([StreamReader.streamOf]). */
internal class ReadThrough(val end: StreamEnd, val stream: Int)

/**
 * Reads the encrypted files of an app: the state of each, its content
 * decrypted in memory, and **Save a copy**, the one way a file leaves the
 * app (docs/apps/meals/spec.md, "Saving a copy"). A file is a stored one
 * or a new one with no record yet: both have an `id`, a size and a
 * stream, and [records] gives the wrapped key of either. A stream is
 * checked segment by segment as it is read, and is whole only when it has
 * ended without an error. Nothing that is decrypted here is written
 * anywhere but into the document the user chose.
 *
 * A key is opened only while [fileKeysUsable] is true: while the app is on
 * the screen and its gate is open. A read that comes to its turn later,
 * as an image after the ones before it, waits until then
 * (docs/security/crypto-design.md, "Keys in memory", point 5).
 */
class StreamReader(
    private val records: FileRecords,
    private val crypto: ShkCrypto,
    private val fileKeysUsable: Flow<Boolean>,
    private val work: CoroutineContext,
    /** Opens the stream file of a file for reading. Tests pass one that fails. */
    private val openStream: (File) -> InputStream = ::FileInputStream,
) {
    private val copying = Mutex()

    private val damaged = DamagedStreams()

    private val movedIn = MutableStateFlow(0L)

    /**
     * Counts the streams that sync or a restore moved in while the app runs.
     * An open screen reads the states of its files again after each, and a
     * row with no image decodes its photo again, so a file that said "Not on
     * this phone" shows once its stream is here (docs/apps/meals/spec.md,
     * "Sync", point 5).
     */
    val streamsMovedIn: StateFlow<Long> = movedIn.asStateFlow()

    /** Sync or a restore moved in a new stream of the file [id]: what a read found in the one before no longer counts. */
    fun streamMovedIn(id: String) {
        damaged.streamMovedIn(id)
        movedIn.update { it + 1 }
    }

    /** Which stream of the file [id] is on the phone now: a number that goes up when sync or a restore moves in a new one. */
    internal fun streamOf(id: String): Int = damaged.streamOf(id)

    /** True if a read found the stream of the file [id] damaged while the app runs, and it is still that stream. */
    internal fun isFoundDamaged(id: String): Boolean = id in damaged

    /**
     * The state of the file [id] of [size] bytes, from its stream on the
     * phone and from what `FileCrypto` answers for its key. A look at the
     * storage that fails says nothing against the file: the read of it
     * fails too, and says so. A read of the database that fails throws its
     * `SQLException`. Once a read, an image, a copy or the look before a
     * backup, met damage, the file is damaged from then on.
     */
    suspend fun stateOf(id: String, size: Long): FileState = withContext(work) {
        val store = records.store
        // Before the look at its length: a stream that moves in between the two is whole, not damaged.
        val isHere = store.has(id)
        val mayBeWhole = store.mayBeWhole(id, size)
        when {
            !mayBeWhole && !isHere -> FileState.NOT_ON_PHONE
            !mayBeWhole || id in damaged -> FileState.DAMAGED
            else -> try {
                if (keyOf(id) == null) FileState.NOT_ON_PHONE else FileState.READY
            } catch (refused: BlobException) {
                stateOf(refused.answer)
            }
        }
    }

    /**
     * Opens the stream of the file [id], decrypted. A read throws
     * [BlobException] at the first segment that is damaged. Throws
     * [BlobException] or [IOException] if it cannot be opened. Close it
     * after use.
     */
    suspend fun open(id: String): OpenFile = given { openFile(id) }

    private suspend fun openFile(id: String): OpenFile {
        val key = keyOf(id) ?: throw FileNotFoundException("The file is deleted")
        // Before the file is opened: a stream that moves in from now on is not the one that is read.
        val stream = damaged.streamOf(id)
        val input = openStream(records.store.stream(id))
        val decrypting = try {
            key.decryptingStream(id, input)
        } catch (failed: Exception) {
            input.close()
            // Its key is open, so what is refused is the stream itself: its first bytes are damaged.
            if (failed is BlobException) damaged.found(id, stream)
            throw failed
        }
        return OpenFile(decrypting) { damaged.found(id, stream) }
    }

    /** What [open] opens, in [work]. If the caller goes meanwhile, it never gets it, and nobody else can close it. */
    private suspend fun <T : Closeable> given(open: suspend () -> T): T {
        var opened: T? = null
        try {
            return withContext(work) { open().also { opened = it } }
        } catch (cancelled: CancellationException) {
            opened?.close()
            throw cancelled
        }
    }

    /**
     * Opens the file [id] of [size] bytes to be read from any place, as a
     * player and the reader of a PDF do ("Reading from the middle" in
     * docs/architecture/large-files.md). Throws [BlobException] or
     * [IOException] if it cannot be opened, as when its stream is cut or
     * longer: the file is damaged from then on.
     *
     * Close it after use, and as soon as the app locks ("Keys and the app
     * lock", point 2, on that page): an open one holds its key, and would
     * go on giving out the file. [openChannel] opens its stream file. Tests
     * pass one that fails.
     */
    suspend fun openAtAnyPlace(
        id: String,
        size: Long,
        openChannel: (File) -> SeekableByteChannel = { FileChannel.open(it.toPath(), StandardOpenOption.READ) },
    ): OpenPlaces = given { openPlaces(id, size, openChannel) }

    private suspend fun openPlaces(id: String, size: Long, openChannel: (File) -> SeekableByteChannel): OpenPlaces {
        val key = keyOf(id) ?: throw FileNotFoundException("The file is deleted")
        // Before the file is opened, as in [openFile].
        val stream = damaged.streamOf(id)
        val input = openChannel(records.store.stream(id))
        val decrypting = try {
            key.decryptingChannel(id, size, input)
        } catch (failed: Exception) {
            input.close()
            if (failed is BlobException) damaged.found(id, stream)
            throw failed
        }
        return OpenPlaces(decrypting) { damaged.found(id, stream) }
    }

    /** Opens the stream of the file [id] as it is stored, encrypted. Throws an [IOException] if it cannot be opened. */
    internal fun openStored(id: String): InputStream = openStream(records.store.stream(id))

    /**
     * Reads the stored stream of the file [id] of [size] bytes to its end
     * and checks each segment with the file's key, for the look before a
     * backup ([FilesLook]). [read] gets the bytes read so far. Nothing
     * decrypted is kept or written. A damaged stream is damaged from now
     * on, as after every other read. One that is whole now no longer is,
     * whatever a read before said: a fault of the storage can pass. When
     * the file's key cannot be used, for example because it was given up,
     * its stream is read as it is stored, so that one that cannot be read
     * is found all the same. It does not wait for the keys as [open] does:
     * [FilesLook] calls it only while they may be used, and stops it when
     * that ends.
     */
    internal suspend fun readThrough(id: String, size: Long, read: (bytes: Long) -> Unit): ReadThrough = withContext(work) {
        val stream = damaged.streamOf(id)
        val end = readToEnd(id, size, { openStored(id) }, read)
        if (end == StreamEnd.DAMAGED) damaged.found(id, stream)
        if (end == StreamEnd.WHOLE) damaged.foundWhole(id, stream)
        ReadThrough(end, stream)
    }

    /**
     * Reads a copy of the stream of the file [id] of [size] bytes, such as
     * the one in a backup, which [open] opens, as [readThrough] reads the
     * stored one. It changes nothing that is known of the stored one.
     */
    internal suspend fun readCopy(id: String, size: Long, open: () -> InputStream): StreamEnd = withContext(work) { readToEnd(id, size, open) {} }

    private suspend fun readToEnd(id: String, size: Long, open: () -> InputStream, read: (bytes: Long) -> Unit): StreamEnd {
        val key = try {
            records.wrappedKeyOf(id)?.let { crypto.files.unwrap(id, it) }
        } catch (_: IOException) {
            // Damaged, given up or not usable now: this says nothing of the stream.
            null
        }
        val input = try {
            open()
        } catch (_: IOException) {
            return StreamEnd.UNREADABLE
        }
        return try {
            val count = count(key?.decryptingStream(id, input) ?: input, read)
            when {
                key == null -> StreamEnd.NOT_JUDGED
                count == size -> StreamEnd.WHOLE
                else -> StreamEnd.DAMAGED
            }
        } catch (_: BlobException) {
            // The key opened, and the stream is as long as this version writes it: whatever is wrong in it is damage.
            StreamEnd.DAMAGED
        } catch (_: IOException) {
            StreamEnd.UNREADABLE
        } finally {
            try {
                input.close()
            } catch (_: IOException) {
                // The reads gave the answer: a close that fails after them changes nothing.
            }
        }
    }

    /**
     * Reads [input] to its end and counts its bytes. It stops between two
     * reads when its coroutine is cancelled, and lets others go on there: a
     * lock is only told to this read if the coroutine that hears of it runs.
     */
    private suspend fun count(input: InputStream, read: (bytes: Long) -> Unit): Long {
        val buffer = ByteArray(BUFFER)
        var count = 0L
        while (true) {
            yield()
            val now = input.read(buffer)
            if (now < 0) return count
            count += now
            read(count)
        }
    }

    /**
     * The file key of the file [id], or null if the file is deleted. It
     * waits until the app may use its file keys, and asks again right before
     * it opens the key.
     */
    private suspend fun keyOf(id: String): FileKey? {
        while (true) {
            fileKeysUsable.first { it }
            val wrapped = records.wrappedKeyOf(id) ?: return null
            // The app can leave the screen during the read. When it is back, the key may be sealed anew: it is read again.
            if (fileKeysUsable.first()) return crypto.files.unwrap(id, wrapped)
        }
    }

    /**
     * **Save a copy** of the file [id] of [size] bytes into [target]: its
     * content, decrypted. One copy at a time. A copy that meets damage
     * or a failed write stops. The document stays: it is never deleted here,
     * and the result says whether it was kept as it was.
     *
     * [written] gets the bytes written so far, after each piece. An app with
     * large files shows them, and lets the user stop the copy there: a
     * `CancellationException` that [written] throws ends the copy and is
     * thrown on. What was written stays in the document.
     */
    suspend fun saveCopy(id: String, size: Long, target: CopyTarget, written: (bytes: Long) -> Unit = {}): CopyResult {
        if (!copying.tryLock()) return CopyResult.BUSY
        try {
            return withContext(work) {
                val opened = Opened()
                val outcome = copy(id, size, target, opened, written)
                val asItWas = { target.keptAsItWas(opened.document) }
                when (outcome) {
                    Outcome.SAVED -> CopyResult.SAVED
                    Outcome.DAMAGED -> if (asItWas()) CopyResult.DAMAGED else CopyResult.DAMAGED_PART_LEFT
                    Outcome.FAILED -> if (asItWas()) CopyResult.FAILED else CopyResult.FAILED_PART_LEFT
                }
            }
        } finally {
            copying.unlock()
        }
    }

    private enum class Outcome { SAVED, DAMAGED, FAILED }

    /** Whether a copy opened its document to write: from then on, what the document held is cut off. */
    private class Opened {
        var document = false
    }

    private suspend fun copy(id: String, size: Long, target: CopyTarget, opened: Opened, show: (Long) -> Unit): Outcome {
        val source = try {
            open(id)
        } catch (refused: BlobException) {
            return if (id in damaged || stateOf(refused.answer) == FileState.DAMAGED) Outcome.DAMAGED else Outcome.FAILED
        } catch (_: IOException) {
            return Outcome.FAILED
        } catch (_: SQLException) {
            return Outcome.FAILED
        }
        try {
            return writeCopy(source, size, target, opened, show)
        } finally {
            try {
                source.close()
            } catch (_: IOException) {
                // The reads and writes gave the copy its outcome: a close that fails after them changes nothing.
            }
        }
    }

    /** Writes [file], of [size] bytes, into [target], and marks [opened] once the document is open. */
    private fun writeCopy(file: OpenFile, size: Long, target: CopyTarget, opened: Opened, show: (Long) -> Unit): Outcome {
        val output = try {
            target.open()
        } catch (_: Exception) {
            // A provider that refuses to write fails the copy as a full disk does.
            return Outcome.FAILED
        }
        opened.document = true
        return try {
            var written = 0L
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = try {
                    file.read(buffer)
                } catch (_: BlobException) {
                    return Outcome.DAMAGED
                } catch (_: IOException) {
                    return Outcome.FAILED
                }
                if (read < 0) break
                output.write(buffer, 0, read)
                written += read
                show(written)
            }
            output.close()
            // A stream that decrypts to another length than its record says is not the file that was stored.
            if (written == size) {
                Outcome.SAVED
            } else {
                file.foundDamage()
                Outcome.DAMAGED
            }
        } catch (_: IOException) {
            Outcome.FAILED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A provider that fails in its own way while it is written, such as with a SecurityException.
            Outcome.FAILED
        } finally {
            try {
                output.close()
            } catch (_: Exception) {
                // Closed already, or the failure is reported: the copy has its outcome already.
            }
        }
    }

    /** The state a refusal of `core/crypto` gives. A damaged keyset file makes every file wait for the recovery key. */
    private fun stateOf(answer: BlobAnswer): FileState = when (answer) {
        BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW -> FileState.KEYS_NOT_USABLE
        BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY -> if (aKeysetIsDamaged()) FileState.KEYS_NOT_USABLE else FileState.NO_LONGER_OPENS
        BlobAnswer.DAMAGED_OR_CHANGED -> if (aKeysetIsDamaged()) FileState.KEYS_NOT_USABLE else FileState.DAMAGED
        BlobAnswer.NOT_ONE_OF_OURS, BlobAnswer.MADE_BY_A_NEWER_VERSION, BlobAnswer.WRONG_KIND -> FileState.DAMAGED
    }

    /** True if a keyset file that seals file keys, or one the words repair, is damaged: no file opens until it is put right. */
    private fun aKeysetIsDamaged(): Boolean = try {
        val status = crypto.status()
        status.needsRepair || status.filesCanBeGivenUp
    } catch (_: BlobException) {
        false
    }

    /**
     * The files whose stream a read found damaged while the app runs. A
     * file's stream changes only when sync or a restore moves in a new
     * one: until then it stays damaged, unless the look before a backup
     * reads all of it without an error ([readThrough]). A read that began
     * before that move read the stream of before, and says nothing of the
     * new one.
     */
    private class DamagedStreams {
        private val fileIds = HashSet<String>()

        /** How many streams of a file moved in while the app runs. A file that is not here had none. */
        private val movedIn = HashMap<String, Int>()

        /** Which stream of the file [id] is on the phone now: a read asks before it opens the file. */
        @Synchronized
        fun streamOf(id: String): Int = movedIn[id] ?: 0

        /** A read found [stream] of the file [id] damaged. */
        @Synchronized
        fun found(id: String, stream: Int) {
            if (streamOf(id) == stream) fileIds += id
        }

        /** A read of all of [stream] of the file [id] was whole: what a read before found was a fault that passed. */
        @Synchronized
        fun foundWhole(id: String, stream: Int) {
            if (streamOf(id) == stream) fileIds -= id
        }

        /** Another stream of the file [id] moved in. */
        @Synchronized
        fun streamMovedIn(id: String) {
            fileIds -= id
            movedIn[id] = streamOf(id) + 1
        }

        @Synchronized
        operator fun contains(id: String): Boolean = id in fileIds
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}

/**
 * The decrypted stream of a file ([StreamReader.open]). A read throws
 * [BlobException] at the first segment that is damaged, and the file is
 * damaged from then on.
 */
class OpenFile internal constructor(input: InputStream, private val onDamage: () -> Unit) : FilterInputStream(input) {
    /** Whoever read this stream found that it does not hold the file: it has another length than its record says. */
    fun foundDamage() = onDamage()

    override fun read(): Int = noticing { super.read() }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = noticing { super.read(buffer, offset, length) }

    override fun skip(count: Long): Long = noticing { super.skip(count) }

    private inline fun <T> noticing(read: () -> T): T {
        try {
            return read()
        } catch (damaged: BlobException) {
            onDamage()
            throw damaged
        }
    }
}
