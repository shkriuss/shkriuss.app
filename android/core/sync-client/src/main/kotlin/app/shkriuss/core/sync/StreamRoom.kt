package app.shkriuss.core.sync

import java.io.File

/**
 * Whether the stream of one more file still has room on this phone, for
 * [SyncFiles.wantsStream] of an app that stores files. Without it, a server
 * that hands out old files, or fetches that it never ends, could fill the
 * phone, in one run or in many.
 *
 * It counts the size of every file whose stream is here or is being
 * fetched, and the bytes that the app holds without a record, against
 * [mostBytes], the app's own limit. A fetch counts its file's whole size
 * from its first byte. Sync asks for every stream of a look, so the sum is
 * worked out once for each state of the records, of the stored streams and
 * of the fetches, not once a file.
 *
 * Nothing has a default: an app that left one out would count too little
 * and say nothing.
 */
class StreamRoom(
    /** The most bytes of files that sync fills this phone with. */
    private val mostBytes: Long,
    /** Where sync writes the bytes of a fetch, one file per file's `id`, before they move in: [SyncParts.fetchFolder]. */
    private val fetchFolder: File,
    /** A number that moves with every write of a file's record, as the last change number of their table does. */
    private val recordsState: suspend () -> Long,
    /** A number that moves with every stream that is written, moved in or removed. */
    private val streamsState: () -> Long,
    /** Every file whose record is not wiped, also one that shows nowhere, as a live file of a deleted record: its stream is kept. */
    private val keptFiles: suspend () -> List<KeptFile>,
    /** True if the stream of the file with this `id` and size is on the phone with its whole length. */
    private val isHere: (id: String, size: Long) -> Boolean,
    /** The bytes of files that are on the phone and have no record yet, as the new photos of an open form. An app that holds none gives 0. */
    private val bytesWithoutARecord: () -> Long,
) {
    /** The bytes that [keptFiles] hold, as worked out last, and for which state. */
    @Volatile
    private var counted: Counted? = null

    /**
     * True if the file [fileId] of [size] bytes stays within [mostBytes],
     * with all that is here and on its way. One that is held already, as
     * while its fetch goes on, or damaged but as long as it should be, is
     * counted once, not twice. Called inside sync's transaction.
     */
    suspend fun has(fileId: String, size: Long): Boolean {
        val fetching = fetchesNow()
        val own = if (isHeld(fileId, size, fetching)) size else 0L
        return bytesHeld(fetching) + bytesWithoutARecord() - own + size <= mostBytes
    }

    /** The `id` of each file whose bytes sync is fetching now, by the names in [fetchFolder]. */
    private fun fetchesNow(): Set<String> = fetchFolder.list()?.toSortedSet().orEmpty()

    private suspend fun bytesHeld(fetching: Set<String>): Long {
        val state = State(recordsState(), streamsState(), fetching)
        counted?.takeIf { it.state == state }?.let { return it.bytes }
        val bytes = keptFiles().sumOf { if (isHeld(it.id, it.size, fetching)) it.size else 0L }
        counted = Counted(state, bytes)
        return bytes
    }

    /** True if the file [id] of [size] bytes takes room on the phone: its stream is here, or it is being fetched. */
    private fun isHeld(id: String, size: Long, fetching: Set<String>): Boolean = id in fetching || isHere(id, size)

    private data class State(val records: Long, val streams: Long, val fetching: Set<String>)

    private class Counted(val state: State, val bytes: Long)
}

/** One file of an app for [StreamRoom]: the `id` of its record, which also names its stream, and its [size] in bytes, as its record gives it. */
class KeptFile(val id: String, val size: Long)
