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
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.NoteEntity
import app.shkriuss.feature.notes.data.NotesDatabase
import kotlin.coroutines.cancellation.CancellationException

/**
 * Notes' records for sync (docs/apps/notes/spec.md, "Sync"): every note
 * and every file's record, deleted ones too, as a backup holds them, in
 * data version 1 ([NotesBackupCodec]). Notes wipes (ADR 0042), so sync
 * sends a deleted record only in its wiped form. [files] is what Notes
 * answers about the streams and the keys of its files ([NotesSyncFiles]).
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
 * An empty note that is deleted looks wiped while its Undo is open, so
 * [undoMayBringBack] keeps such a note from going, and its files from
 * going with it, until the Undo is over. Sync makes its calls one at a
 * time, so [take], [afterPage] and [afterImport] never run together.
 */
class NotesSyncContent(
    private val database: NotesDatabase,
    private val repository: NotesRepository,
    clock: Clock,
    ids: IdSource,
    override val files: NotesSyncFiles,
    private val undoMayBringBack: (id: String) -> Boolean = { false },
) : SyncContent {
    // takeFromSync keeps the record fields it is given; the clock and the ID source are never used for it.
    private val notes = RecordWriter(database, database.notes(), clock, ids)
    private val attachments = RecordWriter(database, database.attachments(), clock, ids)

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
        val result = attachments.takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }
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
