package app.shkriuss.feature.notes

import android.database.SQLException
import app.shkriuss.feature.notes.FileReader.ReadThrough
import app.shkriuss.feature.notes.FileReader.StreamEnd
import app.shkriuss.feature.notes.data.FileSize
import java.io.InputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/**
 * The look through every file before a backup, and what a backup and a
 * restore ask about the stream of a file (docs/apps/notes/spec.md,
 * "Writing", points 2 and 4, and "After a restore", point 1). A file that
 * it found damaged goes into no backup as a good one, and a file that the
 * storage cannot read does not stop the backup of the others. The backup
 * then reads each file once more, as it is stored: what only that read
 * gets wrong, nothing notices.
 *
 * It reads with the keys of the files, so it works only while
 * [fileKeysUsable] says that Notes is on the screen and the gate of the
 * app lock is open (docs/security/crypto-design.md, "Keys in memory",
 * point 5). When that ends in the middle of a file, the read stops, its
 * stream is closed and its key is dropped. The look waits, and reads that
 * file again from its start once Notes is unlocked and on the screen.
 */
class FilesLook(
    private val repository: NotesRepository,
    private val reader: FileReader,
    private val fileKeysUsable: Flow<Boolean>,
    private val work: CoroutineContext,
) {
    /**
     * The files that the last look could not read, twice, each with how
     * many new streams had moved in for it until then. A failed read is no
     * damage, so nothing but the backup of this look knows of it.
     */
    @Volatile
    private var unreadable: Map<String, Int> = emptyMap()

    /** The files that the last look read to their end and found whole. */
    @Volatile
    private var foundWhole: Set<String> = emptySet()

    /**
     * Reads every file that is not deleted and is on the phone to its end,
     * and checks its content with its key. [show] gets the bytes read so
     * far, and how many there are to read. A file that is damaged or cannot
     * be read is read a second time, after all the others: only what fails
     * twice is left out, because a fault of the storage can pass. A
     * database that cannot be read throws its `SQLException`.
     */
    suspend fun run(show: (done: Long, total: Long) -> Unit) = withContext(work) {
        val files = repository.shownFileSizes().filter { repository.store.mayBeWhole(it.id, it.size) }
        val total = files.sumOf { it.size }
        var done = 0L
        if (files.isNotEmpty()) show(0, total)
        val whole = HashSet<String>()
        val failed = files.filter { file ->
            // A stream that is read as it is stored is a little longer than its file.
            val end = lookAt(file) { show(done + minOf(it, file.size), total) }.end
            done += file.size
            if (end == StreamEnd.WHOLE) whole += file.id
            end.isFailure
        }
        unreadable = failed.mapNotNull { file ->
            val second = lookAt(file) {}
            if (second.end == StreamEnd.WHOLE) whole += file.id
            if (second.end == StreamEnd.UNREADABLE) file.id to second.replacedBefore else null
        }.toMap()
        foundWhole = whole
    }

    /**
     * Reads [file] once Notes may use the file keys. A lock takes the keys
     * away and then closes the gate, so a file whose key could not be used
     * is judged only if the gate is still open after it.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun lookAt(file: FileSize, read: (bytes: Long) -> Unit): ReadThrough = checkNotNull(
        fileKeysUsable.mapLatest { usable ->
            if (usable) readUntilJudged(file, read) else null
        }.first { it != null },
    )

    /** Waits for the unlock here too: one that comes right after the lock may never be told to [lookAt]. */
    private suspend fun readUntilJudged(file: FileSize, show: (bytes: Long) -> Unit): ReadThrough {
        while (true) {
            val read = reader.readThrough(file.id, file.size, show)
            if (read.end != StreamEnd.NOT_JUDGED || fileKeysUsable.first()) return read
            fileKeysUsable.first { it }
        }
    }

    /**
     * True if the stream of the file [fileId] of [size] bytes is on the
     * phone and may go into a backup: no read found it damaged, and the
     * last look could read it. If the storage cannot be looked at now, that
     * says nothing against a file that this look found whole. Every other
     * one then stays out, such as one of another length, which the look
     * does not read: a backup breaks off at a stream that is not as long as
     * it was told.
     */
    fun mayGoIntoABackup(fileId: String, size: Long): Boolean {
        if (reader.isFoundDamaged(fileId) || unreadable[fileId] == reader.replacedSoFar(fileId)) return false
        val store = repository.store
        return if (fileId in foundWhole) store.mayBeWhole(fileId, size) else store.isWhole(fileId, size)
    }

    /**
     * Whether a copy of the stream of the file [fileId] of [size] bytes, the
     * one in a backup, which [open] opens, is whole. Null if that cannot be
     * told now: Notes may not use the file keys, or a read failed, of the
     * copy or of the database, whose records are restored already. It does
     * not wait for an unlock.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun isWholeCopy(fileId: String, size: Long, open: () -> InputStream): Boolean? {
        val end = try {
            fileKeysUsable.mapLatest { usable -> if (usable) reader.readCopy(fileId, size, open) else null }.first()
        } catch (_: SQLException) {
            null
        }
        return when (end) {
            StreamEnd.WHOLE -> true
            StreamEnd.DAMAGED -> false
            StreamEnd.UNREADABLE, StreamEnd.NOT_JUDGED, null -> null
        }
    }

    /** True if a read found the stream of the file [fileId] damaged since Notes started, and no new one moved in since. */
    fun isFoundDamaged(fileId: String): Boolean = reader.isFoundDamaged(fileId)

    /** A restore moved in a new stream of the file [fileId]: what was found of the one before no longer counts. */
    fun streamMovedIn(fileId: String) = reader.streamMovedIn(fileId)

    private val StreamEnd.isFailure: Boolean get() = this == StreamEnd.DAMAGED || this == StreamEnd.UNREADABLE
}
