package app.shkriuss.core.photos.files

import java.io.InputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/**
 * The look through every file before a backup, and what a backup and a
 * restore of the app ask about the stream of a file
 * (docs/apps/meals/spec.md, "Backup contents", points 1 and 3). A damaged
 * file never goes into a backup as a good one, and a file that the
 * storage cannot read never stops the backup of the others.
 *
 * It reads with the keys of the files, so it works only while
 * [fileKeysUsable] says that the app is on the screen and the gate of the
 * app lock is open (docs/security/crypto-design.md, "Keys in memory",
 * point 5). When that ends in the middle of a file, the read stops, its
 * stream is closed and its key is dropped. The look waits, and reads that
 * file again from its start once the app is unlocked and on the screen.
 */
class FilesLook(
    private val records: FileRecords,
    private val reader: StreamReader,
    private val fileKeysUsable: Flow<Boolean>,
    private val work: CoroutineContext,
) {
    /**
     * The files that the last look could not read, twice, each with the
     * stream that was on the phone then. A failed read is no damage, so
     * nothing but the backup of this look knows of it.
     */
    @Volatile
    private var unreadable: Map<String, Int> = emptyMap()

    /**
     * Reads every file that a backup holds and that is on the phone to its
     * end, and checks its content with its key. [show] gets the bytes read
     * so far, and how many there are to read. A file that is damaged or
     * cannot be read is read a second time, after all the others: only what
     * fails twice is left out, because a fault of the storage can pass. A
     * database that cannot be read throws its `SQLException`.
     */
    suspend fun run(show: (done: Long, total: Long) -> Unit) = withContext(work) {
        val files = records.filesOfABackup().filter { records.store.mayBeWhole(it.id, it.size) }
        val total = files.sumOf { it.size }
        var done = 0L
        if (files.isNotEmpty()) show(0, total)
        val failed = files.filter { file ->
            // A stream that is read as it is stored is a little longer than its file.
            val end = lookAt(file) { show(done + minOf(it, file.size), total) }
            done += file.size
            end == StreamEnd.DAMAGED || end == StreamEnd.UNREADABLE
        }
        unreadable = failed.mapNotNull { file ->
            val stream = reader.streamOf(file.id)
            if (lookAt(file) {} == StreamEnd.UNREADABLE) file.id to stream else null
        }.toMap()
    }

    /**
     * Reads [file] once the app may use the file keys. A lock takes the
     * keys away and then closes the gate, so a file whose key could not be
     * used is judged only if the gate is still open after it.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun lookAt(file: FileSize, read: (bytes: Long) -> Unit): StreamEnd = checkNotNull(
        fileKeysUsable.mapLatest { usable ->
            if (usable) reader.readThrough(file.id, file.size, read).takeUnless { it == StreamEnd.NOT_JUDGED && !fileKeysUsable.first() } else null
        }.first { it != null },
    )

    /** True if the stream of the file [id] may go into a backup: no read found it damaged, and the last look could read it. */
    fun mayGoIntoABackup(id: String): Boolean = !reader.isFoundDamaged(id) && unreadable[id] != reader.streamOf(id)

    /**
     * Opens the stream of the file [id] as it is stored, encrypted: what
     * goes into a backup. Throws an `IOException` if it cannot be opened.
     * Close it after use.
     */
    fun open(id: String): InputStream = reader.openStored(id)

    /**
     * Whether a copy of the stream of the file [id] of [size] bytes, the
     * one in a backup, which [open] opens, is whole. Null if that cannot be
     * told now: the app may not use the file keys, or a read failed. It
     * does not wait for an unlock.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun isWholeCopy(id: String, size: Long, open: () -> InputStream): Boolean? =
        when (fileKeysUsable.mapLatest { usable -> if (usable) reader.readCopy(id, size, open) else null }.first()) {
            StreamEnd.WHOLE -> true
            StreamEnd.DAMAGED -> false
            StreamEnd.UNREADABLE, StreamEnd.NOT_JUDGED, null -> null
        }

    /** True if a read found the stream of the file [id] damaged since the app started, and no new one moved in since. */
    fun isFoundDamaged(id: String): Boolean = reader.isFoundDamaged(id)

    /** A restore moved in a new stream of the file [id]: what was found of the one before no longer counts. */
    fun streamMovedIn(id: String) = reader.streamMovedIn(id)
}
