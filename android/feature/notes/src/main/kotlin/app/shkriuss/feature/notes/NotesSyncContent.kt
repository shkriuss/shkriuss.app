package app.shkriuss.feature.notes

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.crypto.WrappedFileKey
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SyncTaken
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.SyncChange
import app.shkriuss.core.sync.SyncContent
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.core.sync.mayBeStored
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.NoteEntity
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * Notes' records and streams for sync (docs/apps/notes/spec.md, "Sync"):
 * every note and every file's record, deleted ones too, as a backup holds
 * them, in data version 1 ([NotesBackupCodec]), and the stream of every
 * file that is not deleted, byte for byte as it is stored. Notes wipes
 * (ADR 0042), so sync sends a deleted record only in its wiped form.
 *
 * Every write of a record that came goes through `RecordWriter.takeFromSync`
 * of its table. When a page takes a note that is deleted and wiped, or a
 * file of such a note, the files of that note that are older go with the
 * note's time, in the page's transaction
 * (`NotesRepository.deleteFilesWithTheirNote`, ADR 0046). After a page
 * that wiped a record here or deleted files so, [afterPage] lets the
 * streams that no record needs go and checkpoints the write-ahead file, as
 * after every wipe.
 *
 * A stream moves in, and goes, only under the lock that Notes' own writes
 * of streams take ([repository]). [fileKeysPending] says while the move
 * of the file keys is pending: every file's record then waits.
 * [sealAgain] runs that move, after a new recovery key. An empty note
 * that is deleted looks wiped while its Undo is open, so
 * [undoMayBringBack] keeps such a note from going, and its files from
 * going with it, until the Undo is over. Sync makes its calls one at a
 * time, so [take], [afterPage] and [afterImport] never run together.
 */
class NotesSyncContent(
    private val database: NotesDatabase,
    private val repository: NotesRepository,
    clock: Clock,
    ids: IdSource,
    private val fileKeysPending: () -> Boolean,
    private val sealAgain: suspend () -> Unit,
    private val undoMayBringBack: (id: String) -> Boolean = { false },
    /** The most bytes of files that sync fills this phone with: Notes' 1 GB. Tests give less. */
    private val mostStreamBytes: Long = NoteLimits.MOST_ALL_FILE_BYTES,
    /** Where sync writes the bytes of a fetch, one file per file's `id`, before they move in. None: no fetch is counted. */
    private val fetchFolder: File? = null,
) : SyncContent {
    // takeFromSync keeps the record fields it is given; the clock and the ID source are never used for it.
    private val notes = RecordWriter(database, database.notes(), clock, ids)
    private val files = RecordWriter(database, database.attachments(), clock, ids)
    private val store = repository.store

    /** The bytes of the files whose stream is here or being fetched, as worked out last, and for which state. */
    @Volatile
    private var counted: StreamsHeld? = null

    /** True once a page wiped a record here, or deleted files with their note, until [afterPage] tidied. */
    @Volatile
    private var tidy = false

    override val dataVersion: Int = NotesBackupContent.DATA_VERSION

    override val wipes: Boolean = true

    override suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange> {
        // Each table gives its lowest change numbers; the lowest of the two lists together are the lowest of both. Only the
        // IDs and the change numbers are read: a list of hundreds of long texts would use up the app's memory.
        val changed = database.notes().changedMarksSince(afterChangeNumber, limit).map { SyncChange(it.id, it.changeNumber) } +
            database.attachments().changedMarksSince(afterChangeNumber, limit).map { SyncChange(it.id, it.changeNumber) }
        return changed.sortedBy { it.changeNumber }.take(limit)
    }

    override suspend fun find(id: String): SyncRecord? =
        database.notes().find(id)?.let(::syncRecordOf) ?: database.attachments().find(id)?.let(::syncRecordOf)

    /**
     * A record that came, read as a restore reads it, but with no text
     * cleaned: the same types, the same lengths and the same limits, the
     * wiped form included, and an ID that is a version 4 UUID, because a
     * file's ID names its stream on the phone. Notes has one data version,
     * so a record of another one is not valid.
     */
    override fun read(dataVersion: Int, entry: BackupRecord): SyncRecord? {
        if (dataVersion != NotesBackupContent.DATA_VERSION || !RecordIds.allows(entry.fields.id)) return null
        return try {
            when (entry.type) {
                NoteEntity.TABLE -> syncRecordOf(NotesBackupCodec.decodeNote(entry))
                else -> syncRecordOf(NotesBackupCodec.decodeFile(entry))
            }
        } catch (_: UnreadableBackupException) {
            null
        }
    }

    override suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        if (record.entry.type == NoteEntity.TABLE) {
            val came = NotesBackupCodec.decodeNote(record.entry)
            val result = notes.takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }
            if (result.answer == SyncTake.TAKEN && came.record.isDeleted) {
                // Its content is gone from this phone too: the write-ahead file still holds it until the checkpoint.
                tidy = true
                repository.deleteFilesWithTheirNote(came.record.id)
            }
            return result
        }
        val came = NotesBackupCodec.decodeFile(record.entry)
        val result = files.takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }
        if (result.answer == SyncTake.TAKEN) {
            // A file that came for a note deleted and wiped here goes with the note's time, if it is older. Not while an Undo may
            // bring the note back: its wipe at the end of the Undo, or the next sweep, does it then.
            if (came.record.isDeleted) {
                tidy = true
            } else if (!undoMayBringBack(came.noteId) && repository.deleteFilesWithTheirNote(came.noteId).isNotEmpty()) {
                tidy = true
            }
        }
        return result
    }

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
     * 6): so
     * a server that hands out old notes and files cannot fill the phone,
     * in one run or in many, nor with fetches it never ends. A fetch
     * counts its file's whole size from its first byte. A file past that
     * shows "Not on this phone" until files are removed.
     */
    override suspend fun wantsStream(fileId: String): Boolean {
        val files = database.attachments()
        val file = files.find(fileId) ?: return false
        if (database.notes().find(file.noteId)?.record?.isDeleted != false) return false
        val fetching = fetchesNow()
        // Once held, as while its fetch goes on, or damaged but as long as it should be, it is counted already: not twice.
        val own = if (isHeld(fileId, file.size, fetching)) file.size else 0L
        return bytesHeld(fetching) - own + file.size <= mostStreamBytes
    }

    /** The `id` of each file whose bytes sync is fetching now, by the names in [fetchFolder]. */
    private fun fetchesNow(): Set<String> = fetchFolder?.list()?.toSortedSet().orEmpty()

    /**
     * The bytes of the files whose stream is on the phone, or is being
     * fetched ([fetching]): every file that is not wiped, also one that
     * shows nowhere, as a live file of a deleted note, whose stream Notes
     * keeps. Sync asks for every stream of a look, so
     * it is worked out once for each state of the database, of the folder
     * of streams and of the fetches, not once a file.
     */
    private suspend fun bytesHeld(fetching: Set<String>): Long {
        val state = Triple(database.attachments().lastChangeNumber(), store.changeCount, fetching)
        counted?.takeIf { it.state == state }?.let { return it.bytes }
        val bytes = database.attachments().keptFileSizes().sumOf { if (isHeld(it.id, it.size, fetching)) it.size else 0L }
        counted = StreamsHeld(state, bytes)
        return bytes
    }

    /** True if the file [id] of [size] bytes takes room on the phone: a stream of its length is here, or it is being fetched. */
    private fun isHeld(id: String, size: Long, fetching: Set<String>): Boolean = id in fetching || store.isWhole(id, size)

    /** [bytes] of kept files whose stream is here or being fetched, worked out in [state]: the change number, the store's changes and the fetches. */
    private class StreamsHeld(val state: Triple<Long, Long, Set<String>>, val bytes: Long)

    /**
     * After a page is written: if it wiped a record here, or deleted files
     * with their note, the streams that no record needs go, and the
     * write-ahead file is checkpointed. It never throws, as
     * [SyncContent.afterPage] asks: what it leaves undone, the next page or
     * the next sweep does.
     */
    override suspend fun afterPage() {
        if (!tidy) return
        try {
            tidy = false
            if (!repository.tidyAfterSync()) tidy = true
        } catch (cancelled: CancellationException) {
            tidy = true
            throw cancelled
        } catch (_: Exception) {
            tidy = true
        }
    }

    /** After the last page: what [afterPage] left undone. Notes sets no alarm. */
    override suspend fun afterImport() = afterPage()

    /** Seals the file keys again under the new recovery key: the move of the file keys. */
    override suspend fun sealFileKeysAgain() = sealAgain()

    /** A deleted empty note whose Undo may still bring it back is not wiped yet, though it looks so: it waits (rule 9). */
    private fun syncRecordOf(row: NoteEntity): SyncRecord = SyncRecord(
        NotesBackupCodec.encode(row),
        wiped = row.record.isDeleted && NoteRules.isWiped(row) && !undoMayBringBack(row.record.id),
        changeNumber = row.changeNumber,
    )

    private fun syncRecordOf(row: AttachmentEntity): SyncRecord {
        val wiped = row.record.isDeleted && NoteRules.isWiped(row)
        return SyncRecord(
            NotesBackupCodec.encode(row),
            isFile = true,
            streamLength = if (wiped) null else StreamLength.of(row.size),
            wrappedKeyId = WrappedFileKey.keyIdOf(row.wrappedKey),
            wiped = wiped,
            changeNumber = row.changeNumber,
        )
    }
}
