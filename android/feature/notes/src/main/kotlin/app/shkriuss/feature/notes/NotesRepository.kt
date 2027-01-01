package app.shkriuss.feature.notes

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.oweRewrite
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.FileName
import app.shkriuss.feature.notes.data.FileOfWipedNote
import app.shkriuss.feature.notes.data.FileSize
import app.shkriuss.feature.notes.data.FileTotals
import app.shkriuss.feature.notes.data.NoteEntity
import app.shkriuss.feature.notes.data.NoteMark
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What **Undo** acts on: the records of one snackbar, each with the change
 * number that the action's write gave it (docs/apps/notes/spec.md, "A
 * press twice or late", Undo). A record changed since then has another
 * change number and stays as it is. When the Undo ends, pressed or not,
 * the records of the action that are still deleted are wiped
 * ([NotesRepository.wipe]).
 */
class Undo internal constructor(
    /** What the action did. */
    internal val action: Action,
    /** The note it deleted, or the note of the file it removed. */
    internal val note: UndoStep,
    /** The files it deleted or removed. */
    internal val files: List<UndoStep>,
) {
    /** The two actions with **Undo**. */
    enum class Action {
        /** **Delete note**: the note and its shown files. */
        NOTE_DELETED,

        /** **Remove**: one file. */
        FILE_REMOVED,
    }

    /** The `id` of every record of the action. The move of the file keys leaves them alone while the Undo is open. */
    val ids: Set<String>
        get() = buildSet {
            if (action == Action.NOTE_DELETED) add(note.id)
            files.forEach { add(it.id) }
        }
}

/** One record that [Undo] acts on, with the change number the action's write gave it. */
internal data class UndoStep(val id: String, val changeNumber: Long)

/** What a save of a note did. */
enum class Saved {
    /** It wrote the change, or made the note. */
    WRITTEN,

    /** Nothing changed, or a new note has nothing in it yet: nothing was written. */
    NOTHING,

    /** The note is deleted, or a new note was given up: nothing was written. */
    GONE,
}

/** What happened to the record of an added file ([NotesRepository.addFile]). */
enum class FileAdded {
    /** The record is written, and the note with it. */
    ADDED,

    /** The note was deleted while the file was copied: nothing was written. */
    NOTE_DELETED,
}

/**
 * The notes and the records of their files. Every write goes through a
 * `RecordWriter`, so it is stamped, gets a change number and never removes
 * a row (docs/architecture/data.md). Every read that shows records leaves
 * deleted ones out. Each action is one transaction.
 *
 * Notes writes to the database and to the folder of streams ([store]).
 * The database is the truth: a stream is written before its record and
 * removed after its record is wiped (docs/apps/notes/spec.md, "Stopped
 * between two writes").
 *
 * Once a write has begun, it runs to its end, also when its caller is
 * cancelled. A write the database refuses throws its
 * `android.database.SQLException`, and nothing of the action is written
 * (spec, "A write fails").
 *
 * After each write of its own but a save, once it is written, it calls
 * [changed], so that the Sync app is poked. A save is not: the open note
 * pokes when it closes (spec, "Sync", pokes). What sync takes comes in
 * past this class, and pokes nothing.
 */
class NotesRepository(
    private val database: NotesDatabase,
    private val clock: Clock,
    ids: IdSource,
    /** The streams of the files. */
    val store: NoteFileStore,
    /** Where a checkpoint that could not finish is tried again, so that no caller waits for it. None: it waits for the next wipe or start. */
    background: CoroutineScope? = null,
    checkpoint: suspend () -> Boolean = { database.checkpoint() },
    wait: suspend (Long) -> Unit = { delay(it) },
    /** Called after each write of Notes' own but a save, outside its transaction. */
    private val changed: () -> Unit = {},
    /** Called with a file's `id` once sync moved in its stream: what showed the file looks at it again. */
    private val streamMovedIn: (fileId: String) -> Unit = {},
) {
    private val notes = database.notes()
    private val attachments = database.attachments()
    private val noteWriter = RecordWriter(database, notes, clock, ids)
    private val fileWriter = RecordWriter(database, attachments, clock, ids)

    /** Cuts the write-ahead file after each wipe and at every start: it holds what was wiped until then. */
    private val writeAhead = WriteAheadFile(background, checkpoint, wait)

    /**
     * Held while streams are removed, and by a backup while it writes, so
     * that no stream is removed while a backup is written
     * (spec, "Removing a file, and the wipe", point 3).
     */
    val streams: Mutex = Mutex()

    /**
     * The `id` and the change number of every note that is not deleted,
     * in no order, again after each change of a note. No title and no
     * text: the list reads those in small groups ([shownNotes]). A read
     * that fails gives its failure, and the flow goes on ([reads]).
     */
    fun noteMarks(): Flow<Result<List<NoteMark>>> = reads(NoteEntity.TABLE) { notes.shownMarks() }

    /**
     * The notes among [ids] that are not deleted, in no order, each with
     * its whole text. Ask for a small group at a time: every text at once
     * is more than the app's memory holds.
     */
    suspend fun shownNotes(ids: List<String>): List<Note> = notes.shownByIds(ids).map(::noteOf)

    /**
     * For each note that has a file that is not deleted, by its `id`, how
     * many it has, again after each change of a file. A note with none is
     * not in it. A read that fails gives its failure, and the flow goes on
     * ([reads]).
     */
    fun fileCounts(): Flow<Result<Map<String, Int>>> =
        reads(AttachmentEntity.TABLE) { attachments.shownCounts().associate { it.noteId to it.count } }

    /**
     * For each of the notes [noteIds], by its `id`, what [find] gives for
     * the first of its files that are not deleted for which it gives
     * something, in the order the note shows them. A note with no such
     * file is not in it. The names are read a page at a time and none is
     * kept: Notes can hold a hundred thousand names, and a restore can
     * give one note any number of them.
     */
    suspend fun <T : Any> firstInFileNames(noteIds: List<String>, find: (name: String) -> T?): Map<String, T> {
        val first = HashMap<String, Pair<FileName, T>>()
        var after = ""
        do {
            val page = attachments.shownNamesOf(noteIds, after, NoteLimits.FILES_AT_A_TIME)
            page.forEach { file ->
                val best = first[file.noteId]?.first
                // Only a file that comes before the one found so far is asked: the first in the note's order wins.
                if (best == null || NoteOrder.FILE_NAMES.compare(file, best) < 0) find(file.name)?.let { first[file.noteId] = file to it }
            }
            page.lastOrNull()?.let { after = it.id }
        } while (page.size == NoteLimits.FILES_AT_A_TIME)
        return first.mapValues { (_, found) -> found.second }
    }

    /**
     * The note [id], and again after each change of a note. Null while it
     * is not stored or is deleted. A read that fails gives its failure,
     * and the flow goes on ([reads]).
     */
    fun note(id: String): Flow<Result<Note?>> = reads(NoteEntity.TABLE) { shownNotes(listOf(id)).singleOrNull() }

    /**
     * The files of the note [id] that are not deleted, oldest first, again
     * after each change of a file. A read that fails gives its failure,
     * and the flow goes on ([reads]).
     */
    fun filesOf(id: String): Flow<Result<List<NoteFile>>> =
        reads(AttachmentEntity.TABLE) { attachments.shownOf(id).map(::fileOf).sortedWith(NoteOrder.FILES) }

    /**
     * How many files are not deleted, and their bytes: "12 files, 120 MB
     * of 1 GB". A read that fails gives its failure, and the flow goes on
     * ([reads]).
     */
    fun totals(): Flow<Result<FileTotals>> = reads(NoteEntity.TABLE, AttachmentEntity.TABLE) { attachments.shownTotals() }

    /** The failure of Room to start to watch the tables, once it happened: Notes then cannot follow a write until it starts again ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives, read again after each write of one of [tables]. A
     * read that fails gives its failure and is tried again until it works
     * ([readEach]). While a table cannot be read at all, the reads start
     * again too ([startedAgain]).
     *
     * Room watches both tables for each, also for one that needs only one:
     * so it starts to with the first screen, and one that opens later
     * cannot fail at that start.
     */
    private fun <T> reads(vararg tables: String, read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(NoteEntity.TABLE, AttachmentEntity.TABLE)
            .filter { written -> tables.any { it in written } }
            .readEach { read() }
            .startedAgain(cannotWatch) { notes.tryTables() }

    /** The note [id], or null if it is not stored or is deleted. */
    suspend fun findNote(id: String): Note? = notes.find(id)?.takeUnless { it.record.isDeleted }?.let(::noteOf)

    /** How many notes are not deleted: **New note** adds none at [NoteLimits.MOST_NOTES]. */
    suspend fun shownCount(): Int = notes.shownCount()

    /** How many files of the note [id] are not deleted: **Add a file** adds none at [NoteLimits.MOST_FILES_PER_NOTE]. */
    suspend fun shownFileCount(id: String): Int = attachments.shownCountOf(id)

    /** The bytes of all files that are not deleted: **Add a file** adds none past [NoteLimits.MOST_ALL_FILE_BYTES]. */
    suspend fun shownBytes(): Long = attachments.shownBytes()

    /** Every file that is not deleted, with its size: what the look before a backup reads ([FilesLook]). */
    internal suspend fun shownFileSizes(): List<FileSize> = attachments.shownSizes()

    /** The wrapped key of the shown file [id], or null if it is deleted or not stored. Only `core/crypto` opens it. */
    internal suspend fun wrappedKeyOf(id: String): ByteArray? = attachments.find(id)?.takeUnless { it.record.isDeleted }?.wrappedKey

    /**
     * The `id` of a new note, reserved until the note is made: by its first
     * save with a title or a text ([save]), or by its first file
     * ([addFile]). Nothing is written now: a new note writes nothing until
     * it has a title, a text or a file (spec, "Saving", point 2).
     */
    fun reserveNoteId(): String = noteWriter.reserveId()

    private val newNotes = Mutex()

    /**
     * **New note**: reserves the `id` of a new note ([reserveNoteId]),
     * unless the shown notes and the new notes reserved and not made yet
     * are [NoteLimits.MOST_NOTES] together: then null. The count and the
     * reservation are one step, so two presses never pass the limit
     * together.
     */
    suspend fun reserveNewNote(): String? = newNotes.withLock {
        // The reserved ones first: a note made and released between the two reads is then counted twice, never not at all.
        val reserved = noteWriter.reservedIds().size
        if (notes.shownCount() + reserved >= NoteLimits.MOST_NOTES) null else noteWriter.reserveId()
    }

    /** Gives up the new note [id] that is not made: an add that ends later does not make it. Nothing happens to a note that is made. */
    fun giveUpNewNote(id: String) = noteWriter.release(id)

    /** True while [id] is the reserved `id` of a new note that is not made yet. */
    fun isNewNote(id: String): Boolean = id in noteWriter.reservedIds()

    /**
     * Saves the note [id] with [title], as stored, and [body], in one
     * transaction. A save with no change writes nothing. A new note,
     * reserved with [reserveNoteId], is made at its first save with a
     * title or a text. [seen] gets the change number of the stored
     * note after it, written or not, so that an open note knows which
     * versions it has seen (spec, "Sync", an open note). A save pokes
     * nothing.
     */
    suspend fun save(id: String, title: String, body: String, seen: (changeNumber: Long) -> Unit = {}): Saved =
        withContext(NonCancellable) {
            // Told only once the transaction has committed: a number that a rolled-back write took is given out again.
            var storedNumber: Long? = null
            val saved = database.withWriteTransaction<Saved> {
                val current = notes.find(id)
                when {
                    current == null && !isNewNote(id) -> Saved.GONE
                    current == null && title.isEmpty() && body.isEmpty() -> Saved.NOTHING
                    current == null -> {
                        val made = noteWriter.create(id) { fields, number ->
                            stored(NoteEntity(fields, number, title, body, pinned = false, fileChanges = 0))
                        }
                        storedNumber = made.changeNumber
                        Saved.WRITTEN
                    }
                    current.record.isDeleted -> Saved.GONE
                    current.title == title && current.body == body -> {
                        storedNumber = current.changeNumber
                        Saved.NOTHING
                    }
                    else -> {
                        storedNumber = checkNotNull(noteWriter.update(id) { stored(it.copy(title = title, body = body)) }).changeNumber
                        Saved.WRITTEN
                    }
                }
            }
            if (saved == Saved.WRITTEN) noteWriter.release(id)
            storedNumber?.let(seen)
            saved
        }

    /**
     * **Pin** or **Unpin** on the note [id]: a press carries the state it
     * showed, [shownPinned], so **Pin** on a pinned note does nothing.
     * True if it wrote the change.
     */
    suspend fun setPinned(id: String, shownPinned: Boolean): Boolean = withContext(NonCancellable) {
        val wrote = database.withWriteTransaction<Boolean> {
            val stored = notes.find(id)
            if (stored == null || stored.record.isDeleted || stored.pinned != shownPinned) {
                false
            } else {
                noteWriter.update(id) { it.copy(pinned = !shownPinned) } != null
            }
        }
        if (wrote) changed()
        wrote
    }

    /**
     * **Delete note**: marks the note [id] and its shown files deleted, in
     * one transaction, all at one time: the note's, later than each
     * file's last time. So a file that another phone brings back after
     * this deletion is never older than the file's deletion while its note
     * is newer (spec, "A file of a deleted note"). Their content stays
     * until the Undo ends. Null if it was deleted or not stored.
     */
    suspend fun deleteNote(id: String): Undo? = withContext(NonCancellable) {
        database.withWriteTransaction<Undo?> {
            val shown = attachments.shownOf(id)
            // A file can hold the last time a record can: then the note takes that time too.
            val after = shown.maxOfOrNull { minOf(it.record.updatedAt + 1, RecordTimes.LAST_MILLIS) } ?: RecordWriter.NO_TIME
            val note = noteWriter.markDeleted(id, notBefore = after) ?: return@withWriteTransaction null
            // Emptied by hand: its wipe will find nothing to clear, but an old copy of its words can stay in the file.
            if (NoteRules.isWiped(note)) database.oweRewrite()
            val files = shown.mapNotNull { fileWriter.markDeleted(it.record.id, at = note.record.updatedAt) }
            Undo(Undo.Action.NOTE_DELETED, UndoStep(id, note.changeNumber), files.map { UndoStep(it.record.id, it.changeNumber) })
        }?.also { changed() }
    }

    /**
     * **Remove**: marks the file [id] deleted and raises its note's
     * `fileChanges`, in one transaction. Its stream stays until the Undo
     * ends. Null if it was deleted or not stored.
     */
    suspend fun removeFile(id: String): Undo? = withContext(NonCancellable) {
        database.withWriteTransaction<Undo?> {
            val file = fileWriter.markDeleted(id) ?: return@withWriteTransaction null
            val note = raiseFileChanges(file.noteId)
            Undo(Undo.Action.FILE_REMOVED, UndoStep(file.noteId, note?.changeNumber ?: 0L), listOf(UndoStep(id, file.changeNumber)))
        }?.also { changed() }
    }

    /**
     * **Undo**. It acts only on the records of [undo] whose change number
     * is still the one the action gave them, in one transaction. A file
     * comes back only while its note is shown, or comes back with it.
     * A file that comes back while its note stays raises the note's
     * `fileChanges`. The note is written first, later than each file's
     * last time, and the files take its time: the note is never the older
     * (spec, "A file of a deleted note", point 2). Undo may bring a count
     * past its limit. True if it brought anything back.
     */
    suspend fun undo(undo: Undo): Boolean = withContext(NonCancellable) {
        val brought = database.withWriteTransaction<Boolean> {
            val stored = notes.find(undo.note.id)
            val noteComesBack = undo.action == Undo.Action.NOTE_DELETED && stored?.changeNumber == undo.note.changeNumber &&
                stored.record.isDeleted
            val noteShown = noteComesBack || stored?.record?.isDeleted == false
            val files = if (!noteShown) {
                emptyList()
            } else {
                undo.files.mapNotNull { step -> attachments.find(step.id)?.takeIf { it.changeNumber == step.changeNumber && it.record.isDeleted } }
            }
            if (!noteComesBack && files.isEmpty()) return@withWriteTransaction false
            // A file can hold the last time a record can: then the note takes that time too.
            val after = files.maxOfOrNull { minOf(it.record.updatedAt + 1, RecordTimes.LAST_MILLIS) } ?: RecordWriter.NO_TIME
            val note = if (noteComesBack) noteWriter.restore(undo.note.id, notBefore = after) else raiseFileChanges(undo.note.id, notBefore = after)
            files.forEach { fileWriter.restore(it.record.id, at = checkNotNull(note).record.updatedAt) }
            true
        }
        if (brought) changed()
        brought
    }

    /**
     * Wipes the records of [undo] that are still deleted, as its action
     * left them, in one transaction, once its Undo has ended (spec,
     * "Removing a file, and the wipe", point 2). A record that changed
     * since, such as a file brought back and removed again, is left to its
     * own Undo, or to the sweep at the next start. With a wiped note go,
     * with its time, the files of it that sync brought while the Undo was
     * open (spec, "A file of a deleted note"). Then it removes the stream
     * of each of them that is still deleted while it holds [streams]: sync
     * may have brought one back since the commit. A wipe, a stream or a
     * checkpoint that fails is tried again at the next start.
     *
     * [whenWiped] runs last in the transaction: from then on no Undo can
     * bring the records back. So a page of sync, which takes its records
     * in a transaction of its own, runs either before the wipe, whose
     * transaction then deletes the files it brought, or after
     * [whenWiped], and then deletes them itself.
     */
    suspend fun wipe(undo: Undo, whenWiped: () -> Unit = {}) = withContext(NonCancellable) {
        var wroteAny = false
        val wiped = database.withWriteTransaction<List<String>> {
            // Only what this action deleted and nothing changed since: a file removed again after its Undo belongs to
            // the new action, and its own Undo must still find it. The rest goes at the next start.
            // The note as this action left it: wiped now. An empty note is in its wiped form already, so its wipe writes
            // nothing, but its Undo is over all the same: its deletion may go, and its files with it.
            val noteEnded = undo.action == Undo.Action.NOTE_DELETED && notes.find(undo.note.id)?.changeNumber == undo.note.changeNumber
            if (noteEnded) noteWriter.wipe(undo.note.id, NoteRules::wiped)
            val files = undo.files.mapNotNull { step ->
                if (attachments.find(step.id)?.changeNumber != step.changeNumber) null else fileWriter.wipe(step.id, NoteRules::wiped)?.record?.id
            }
            val withTheNote = if (noteEnded) deleteWithTheirNote(attachments.olderThanTheirWipedNote(undo.note.id)) else emptyList()
            if (noteEnded || files.isNotEmpty()) wroteAny = true
            whenWiped()
            files + withTheNote
        }
        // The deletions wait on this phone until they are wiped: now they can go.
        if (wroteAny) changed()
        thenCheckpoint { removeStreamsOfDeleted(wiped) }
    }

    /**
     * Deletes and wipes the note [id] when it is empty as it closes: no
     * title, no text, and no file was ever added to it, here or on
     * another phone (spec, "Saving", point 3). A note whose `fileChanges`
     * is not 0 stays: its files may still be on their way through sync,
     * and deleting it would delete them on every phone. A removed file
     * that is not wiped yet counts as a file too: its Undo may still bring
     * it back, and it would find its note deleted. The caller knows that
     * no file is being added to it. True if it was.
     */
    suspend fun deleteIfEmpty(id: String): Boolean = withContext(NonCancellable) {
        val deleted = database.withWriteTransaction<Boolean> {
            val stored = notes.find(id)
            if (stored == null || stored.record.isDeleted || stored.title.isNotEmpty() || stored.body.isNotEmpty() ||
                stored.fileChanges != 0 || attachments.unwipedCountOf(id) > 0
            ) {
                false
            } else {
                noteWriter.markDeleted(id)
                noteWriter.wipe(id, NoteRules::wiped)
                // As in deleteNote: words that were taken out by hand can still be in the file.
                database.oweRewrite()
                true
            }
        }
        if (deleted) {
            changed()
            writeAhead.checkpointOrRetry()
        }
        deleted
    }

    /** The `id` of a new file, reserved until its add ends: its stream is written under it before its record. */
    fun reserveFileId(): String = fileWriter.reserveId()

    /** Ends the reservation of the file [id] once its add ended, its record written or not. */
    fun releaseFileId(id: String) = fileWriter.release(id)

    /**
     * Writes the record of an added file, whose stream is written already,
     * and raises its note's `fileChanges`, in one transaction. A new note
     * that is reserved and not made yet is made with it. It first checks
     * that the note is still shown: if it was deleted, or a new note was
     * given up, while the file was copied, nothing is written
     * (spec, "Adding a file", point 5).
     */
    suspend fun addFile(
        noteId: String,
        fileId: String,
        name: String,
        mimeType: String,
        size: Long,
        wrappedKey: ByteArray,
    ): FileAdded = withContext(NonCancellable) {
        val added = try {
            writeFile(noteId, fileId, name, mimeType, size, wrappedKey)
        } catch (givenUp: IllegalArgumentException) {
            // The new note was given up between the check and its create: the create refuses an ID no longer reserved.
            if (notes.find(noteId) == null && !isNewNote(noteId)) FileAdded.NOTE_DELETED else throw givenUp
        }
        if (added == FileAdded.ADDED) {
            noteWriter.release(noteId)
            changed()
        }
        added
    }

    /**
     * Stores the note's record, then the file's, in one transaction. The
     * file takes the note's time: the note is never the older of the two,
     * so a deletion of the note from another phone can never fall between
     * them, and it goes first to other phones (spec, "A file of a deleted
     * note", point 2).
     */
    private suspend fun writeFile(noteId: String, fileId: String, name: String, mimeType: String, size: Long, wrappedKey: ByteArray): FileAdded =
        database.withWriteTransaction {
            val stored = notes.find(noteId)
            val note = when {
                stored == null && !isNewNote(noteId) -> return@withWriteTransaction FileAdded.NOTE_DELETED
                stored == null -> noteWriter.create(noteId) { fields, number ->
                    NoteEntity(fields, number, title = "", body = "", pinned = false, fileChanges = 1)
                }
                stored.record.isDeleted -> return@withWriteTransaction FileAdded.NOTE_DELETED
                else -> checkNotNull(raiseFileChanges(noteId))
            }
            fileWriter.create(fileId, at = note.record.updatedAt) { fields, number ->
                stored(AttachmentEntity(fields, number, noteId, name, mimeType, size, wrappedKey))
            }
            FileAdded.ADDED
        }

    /**
     * What Notes does at every start, before a backup lists its records,
     * and after a restore, in this order (spec, "Removing a file, and the
     * wipe", point 3): it repairs each note and file that an older version
     * stored with a time or a text outside the limits
     * ([repairOutsideLimits]); it
     * wipes every deleted record that is not wiped
     * yet; deletes and wipes, with its note's time, each file of a deleted
     * and wiped note that is older than the note ("A file of a deleted
     * note", ADR 0046); removes every stream that no unwiped file names;
     * and checkpoints the write-ahead file. A stop between any two of
     * these is mended at the next start. It never writes a record with the
     * time of now because another one is deleted.
     *
     * The writes take their turn with the making and the press of Undo
     * ([turns]) and leave alone the records of the Undo that is open: a
     * note deleted while the sweep at start runs keeps its Undo, and its
     * files stay until it is wiped. The sweep leaves alone the part and
     * the stream of an add that is running: its `id` is reserved. At start
     * no add runs, so every `.part` file goes. If it wrote, the Sync app
     * is poked. Returns false if a wipe, a stream or the checkpoint could
     * not be done now. If the database refuses the writes, it still
     * checkpoints, then throws: the streams wait for the next start.
     */
    suspend fun sweep(turns: UndoTurns): Boolean = withContext(NonCancellable) {
        val wrote = try {
            val withTextOutsideLimits = notes.idsWithTextOutsideLimits()
            turns.inTurn { openUndo ->
                database.withWriteTransaction<Boolean> {
                    val repaired = repairOutsideLimits(withTextOutsideLimits, openUndo)
                    val notesWiped = notes.deletedNotWipedIds().filter { it !in openUndo }.count { noteWriter.wipe(it, NoteRules::wiped) != null }
                    val filesWiped = attachments.deletedNotWipedIds().filter { it !in openUndo }.count { fileWriter.wipe(it, NoteRules::wiped) != null }
                    // An empty note that is deleted looks wiped while its Undo is open: its files wait for the end of the Undo.
                    val withTheirNote = deleteWithTheirNote(attachments.olderThanTheirWipedNote().filter { it.noteId !in openUndo })
                    repaired + notesWiped + filesWiped + withTheirNote.size > 0
                }
            }
        } catch (refused: SQLException) {
            // An earlier wipe may still be in the write-ahead file (spec, "Removing a file, and the wipe", point 4).
            writeAhead.checkpointOrRetry()
            throw refused
        }
        if (wrote) changed()
        var removed = false
        thenCheckpoint { removed = removeUnneededStreams() } && removed
    }

    /**
     * Repairs, inside the caller's transaction, each note and file that an
     * older version of Notes stored outside the limits
     * (docs/apps/notes/spec.md, "Removing a file, and the wipe", point 3):
     * with a time of a clock before 1970 or past the year 9999 (ADR 0049),
     * or with a title, a text or a file name that SQLite changed as it was
     * stored ([NoteRules.repaired], ADR 0061). A time before 1970
     * becomes 0, and a time past the year 9999 becomes now
     * (`RecordWriter.repair`): one time for every record of the sweep, so
     * that a note and its files that held such times keep their order.
     * Every backup and every other phone refuse such a record, and a note
     * with such an `updatedAt` cannot give its time to its files. Each
     * repaired record gets a new change number, so sync sends it. The
     * records of the Undo that is open, [openUndo], are left alone, so
     * that the Undo still brings them back: the next sweep repairs them.
     * [withText] are the notes that were found with a text outside its
     * limits before the transaction. Returns how many records it repaired.
     */
    private suspend fun repairOutsideLimits(withText: List<String>, openUndo: Set<String>): Int {
        val at = clock.nowMillis()
        return (notes.idsOutsideLimits() + withText).distinct().filter { it !in openUndo }.count { noteWriter.repair(it, at, NoteRules::repaired) != null } +
            attachments.idsOutsideLimits().filter { it !in openUndo }.count { fileWriter.repair(it, at, NoteRules::repaired) != null }
    }

    /**
     * Deletes and wipes each of [files] with its note's time
     * (`RecordWriter.deleteAndWipeAt`), inside the caller's transaction.
     * Returns the `id`s of those it wrote: a file that changed since the
     * read is left as it is. So is a file whose note has a time that no
     * record can hold: it waits for the sweep that repairs the note
     * ([repairOutsideLimits]).
     */
    private suspend fun deleteWithTheirNote(files: List<FileOfWipedNote>): List<String> =
        files.filter { RecordTimes.allows(it.noteUpdatedAt) }
            .mapNotNull { file -> fileWriter.deleteAndWipeAt(file.id, file.noteUpdatedAt, NoteRules::wiped)?.record?.id }

    /**
     * In the transaction of a page of sync that took the note [noteId] or
     * one of its files: if the note is deleted and wiped, its files that
     * are older go with its time (spec, "A file of a deleted note").
     * Returns the `id`s of those it wrote. Their streams go in
     * [tidyAfterSync]. The caller leaves out a note whose Undo may still
     * be open: an empty note that is deleted looks wiped.
     */
    internal suspend fun deleteFilesWithTheirNote(noteId: String): List<String> =
        deleteWithTheirNote(attachments.olderThanTheirWipedNote(noteId))

    /**
     * After a page of sync that wiped a record here, or deleted files with
     * their note: the streams that no unwiped file names go, and the
     * write-ahead file is checkpointed, as after every wipe (spec,
     * "Removing a file, and the wipe", points 3 and 4). It pokes nothing.
     * Returns false if a stream or the checkpoint could not be done now:
     * the next sweep tries again.
     */
    internal suspend fun tidyAfterSync(): Boolean = withContext(NonCancellable) {
        var removed = false
        thenCheckpoint { removed = removeUnneededStreams() } && removed
    }

    /**
     * Moves a stream that sync fetched and checked in as the stream of the
     * file [fileId], by a rename, if the file is still not deleted while
     * this holds [streams]; else deletes [fetched] (spec, "Sync",
     * streams). [fetched] is flushed to storage before the rename, and the
     * folder after it. A stream there of another length is replaced. True
     * if it moved in. Once the rename is done, [streamMovedIn] is called,
     * also when the flush of the folder after it throws.
     */
    internal suspend fun moveFetchedStreamIn(fileId: String, fetched: File, mayReplace: () -> Boolean = { false }): Boolean = withContext(NonCancellable) {
        var renamed = false
        try {
            streams.withLock {
                val live = attachments.find(fileId)?.takeIf { !it.record.isDeleted }
                if (live == null || (store.mayBeWhole(fileId, live.size) && !mayReplace())) {
                    fetched.delete()
                    return@withLock false
                }
                try {
                    FileOutputStream(fetched, true).use { it.fd.sync() }
                    store.moveIn(fileId) { target ->
                        Files.move(fetched.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                        renamed = true
                    }
                } catch (failed: IOException) {
                    fetched.delete()
                    throw failed
                }
                true
            }
        } finally {
            // The stream that a read may have found damaged is replaced, whatever came after the rename.
            if (renamed) streamMovedIn(fileId)
        }
    }

    /**
     * Removes this phone's stream of the file [fileId], whose deleted
     * record sync took, if the file is still deleted, or gone, while this
     * holds [streams]. A stream that could not be removed goes at the next
     * sweep.
     */
    internal suspend fun removeStreamOfDeleted(fileId: String) = withContext(NonCancellable) {
        removeStreamsOfDeleted(listOf(fileId))
    }

    /** Removes the stream of each file of [fileIds] that is deleted, or gone, while this holds [streams]. */
    private suspend fun removeStreamsOfDeleted(fileIds: List<String>) {
        streams.withLock {
            fileIds.forEach { id -> if (attachments.find(id)?.record?.isDeleted != false) store.remove(id) }
        }
    }

    /**
     * Runs [removal], which removes streams after a wipe, then checkpoints
     * the write-ahead file ([WriteAheadFile.checkpointOrRetry]), also when
     * the removal fails, for example because the database refuses its read:
     * the wiped text may still be in that file (spec, "Removing a file, and
     * the wipe", point 4). Then the failure goes on to the caller. True if
     * the checkpoint finished now.
     */
    private suspend fun thenCheckpoint(removal: suspend () -> Unit): Boolean {
        try {
            removal()
        } catch (failed: Exception) {
            writeAhead.checkpointOrRetry()
            throw failed
        }
        return writeAhead.checkpointOrRetry()
    }

    /**
     * Flushes every write so far to storage, with a checkpoint. A write
     * is not flushed when it ends, so a power loss can take it back.
     * [FileKeyMove] asks for this before it deletes the old keys. False if it
     * could not be done now.
     */
    internal suspend fun flushWrites(): Boolean = writeAhead.tryCheckpoint()

    /**
     * As [flushWrites], for the files of a pick ([FileAdds]): what cannot be
     * done now is tried again in the background, so that the next file does
     * not wait for it.
     */
    internal suspend fun flushOrRetry(): Boolean = writeAhead.checkpointOrRetry()

    /**
     * Removes every stream that no unwiped file names, and every part of
     * an add that is not running. The folder is listed first, then the
     * reserved `id`s are read, then the records: a stream that appears
     * after the list is not touched, and an add that ends between the two
     * reads has its record by the second. False if a stream could not be
     * removed, or the folder is there and cannot be listed: then it is not
     * known what it holds.
     */
    private suspend fun removeUnneededStreams(): Boolean = streams.withLock {
        val listed = store.list() ?: return@withLock false
        val running = fileWriter.reservedIds()
        val keep = running + attachments.unwipedIds()
        store.removeAllBut(listed, keep)
    }

    /**
     * The files whose wrapped key [needsNewSeal] says must be sealed again,
     * deleted ones that are not wiped too, without those in [leaveAlone]:
     * the records of an Undo that is still open (spec, "Before the
     * recovery key: the file key move", point 3). [mayGoOn] is asked once
     * a page of keys is read, just before [needsNewSeal] loads the file
     * keys for it: the read can take a while. Null if it says no.
     */
    internal suspend fun filesToSealAgain(
        leaveAlone: Set<String>,
        mayGoOn: suspend () -> Boolean = { true },
        needsNewSeal: (ByteArray) -> Boolean,
    ): List<String>? {
        val ids = ArrayList<String>()
        // A page of keys is looked at before the next is read, so only a few are in memory. Nothing is written meanwhile.
        var after = ""
        do {
            val page = attachments.keysAfter(after, NoteLimits.FILES_AT_A_TIME)
            if (!mayGoOn()) return null
            page.forEach { file -> if (file.id !in leaveAlone && needsNewSeal(file.wrappedKey)) ids += file.id }
            page.lastOrNull()?.let { after = it.id }
        } while (page.size == NoteLimits.FILES_AT_A_TIME)
        return ids
    }

    /**
     * Writes the file [id] with its key sealed again by [sealAgain], in its
     * own transaction, with `updatedAt` as it was (`RecordWriter.sealFileKeyAgain`).
     * [needsNewSeal] is asked again inside the transaction, so a key that
     * changed meanwhile is left as it is. [mayGoOn] is asked first in the
     * transaction, once the wait for the database is over and just before
     * the file keys load. False if it says no: then nothing is written.
     */
    internal suspend fun sealAgain(
        id: String,
        mayGoOn: suspend () -> Boolean,
        needsNewSeal: (ByteArray) -> Boolean,
        sealAgain: (String, ByteArray) -> ByteArray,
    ): Boolean = withContext(NonCancellable) {
        database.withWriteTransaction<Boolean> {
            if (!mayGoOn()) return@withWriteTransaction false
            fileWriter.sealFileKeyAgain(id) { row ->
                if (row.wrappedKey.isEmpty() || !needsNewSeal(row.wrappedKey)) null else row.copy(wrappedKey = sealAgain(id, row.wrappedKey))
            }
            true
        }
    }

    /** Raises the `fileChanges` of the note [id], if it is shown, with an `updatedAt` not before [notBefore]. Inside the caller's transaction. */
    private suspend fun raiseFileChanges(id: String, notBefore: Long = RecordWriter.NO_TIME): NoteEntity? =
        noteWriter.update(id, notBefore) { it.copy(fileChanges = NoteRules.nextFileChanges(it.fileChanges)) }

    /** [row], checked against the limits: the repository never writes a value outside them. */
    private fun stored(row: NoteEntity): NoteEntity = row.also { check(NoteRules.isStored(it)) { "A note outside its limits" } }

    /** [row], checked against the limits: the repository never writes a value outside them. */
    private fun stored(row: AttachmentEntity): AttachmentEntity = row.also { check(NoteRules.isStored(it)) { "A file outside its limits" } }
}
