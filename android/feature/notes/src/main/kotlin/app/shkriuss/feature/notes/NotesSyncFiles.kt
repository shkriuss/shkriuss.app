package app.shkriuss.feature.notes

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.KeptFile
import app.shkriuss.core.sync.StreamRoom
import app.shkriuss.core.sync.SyncFiles
import app.shkriuss.core.sync.mayBeStored
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * What Notes answers sync about its files (docs/apps/notes/spec.md,
 * "Sync"): the stream of every file that is not deleted goes and comes
 * byte for byte as it is stored.
 *
 * A stream moves in, and goes, only under the lock that Notes' own writes
 * of streams take ([repository]). [fileKeysPending] says while the move
 * of the file keys is pending: every file's record then waits.
 * [sealAgain] runs that move, after a new recovery key.
 */
class NotesSyncFiles(
    private val database: NotesDatabase,
    private val repository: NotesRepository,
    private val fileKeysPending: () -> Boolean,
    private val sealAgain: suspend () -> Unit,
    /** Where sync writes the bytes of a fetch, one file per file's `id`, before they move in. */
    fetchFolder: File,
    /** The most bytes of files that sync fills this phone with: Notes' 1 GB. Tests give less. */
    mostStreamBytes: Long = NoteLimits.MOST_ALL_FILE_BYTES,
) : SyncFiles {
    private val store = repository.store

    /**
     * What the files here, and those on their way, leave of Notes' 1 GB.
     * No form of Notes holds new files: an add writes the record of a file
     * right after its stream.
     */
    private val room = StreamRoom(
        mostStreamBytes,
        fetchFolder,
        recordsState = { database.attachments().lastChangeNumber() },
        streamsState = store::changeCount,
        keptFiles = { database.attachments().keptFileSizes().map { KeptFile(it.id, it.size) } },
        isHere = store::isWhole,
        bytesWithoutARecord = { 0L },
    )

    /**
     * True while a file key is sealed by the random key of this phone: the
     * move of the file keys is pending. If the keys cannot be read now, it
     * is true too, so that no file's record goes before its key opens
     * elsewhere.
     */
    override fun fileKeysOnlyOnThisPhone(): Boolean = try {
        fileKeysPending()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        true
    }

    override fun hasStream(fileId: String, length: Long): Boolean =
        RecordIds.allows(fileId) && store.stream(fileId).let { it.isFile && it.length() == length }

    // The restore is asked first: when it no longer names the stream, the move has ended, and the look sees what it left.
    override fun mayHaveStream(fileId: String, length: Long): Boolean =
        RecordIds.allows(fileId) && (fileId in store.movingIn || mayBeStored(store.stream(fileId), length))

    override fun isMovingIn(fileId: String): Boolean = fileId in store.movingIn

    override fun openStream(fileId: String): InputStream = store.open(fileId)

    override suspend fun moveStreamIn(fileId: String, fetched: File): Boolean = repository.moveFetchedStreamIn(fileId, fetched)

    override suspend fun replaceStream(fileId: String, fetched: File, isTheDamagedOne: () -> Boolean): Boolean =
        repository.moveFetchedStreamIn(fileId, fetched, isTheDamagedOne)

    override suspend fun removeStream(fileId: String) = repository.removeStreamOfDeleted(fileId)

    /**
     * Only the stream of a file whose note is here and not deleted is
     * fetched: a file shows nowhere else (spec, "Sync", what syncs, point
     * 5). The note is sent before its file, so a file usually finds it
     * here. And only while the files whose stream is here, or is being
     * fetched, shown or not, with this one, stay within Notes' 1 GB (point
     * 6): so a server that hands out old notes and files cannot fill the
     * phone, in one run or in many, nor with fetches it never ends. A
     * fetch counts its file's whole size from its first byte. A file past
     * that shows "Not on this phone" until files are removed.
     */
    override suspend fun wantsStream(fileId: String): Boolean {
        val files = database.attachments()
        val file = files.find(fileId) ?: return false
        if (database.notes().find(file.noteId)?.record?.isDeleted != false) return false
        return room.has(fileId, file.size)
    }

    /** Seals the file keys again under the new recovery key: the move of the file keys. */
    override suspend fun sealFileKeysAgain() = sealAgain()
}
