package app.shkriuss.feature.notes

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.AppBackup
import app.shkriuss.core.backup.BackupChecker
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupFiles
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.BackupWipe
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.backup.FilesNotMovedInException
import app.shkriuss.core.backup.NotWipedException
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.notes.data.AttachmentEntity
import app.shkriuss.feature.notes.data.NoteEntity
import app.shkriuss.feature.notes.data.NotesDatabase
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.UUID
import kotlinx.coroutines.sync.withLock

/**
 * What Notes says about its backups, beside its records and its files
 * (docs/apps/notes/spec.md, "Backup contents"). Its wipe before a backup
 * is the sweep of [repository], which waits its turn of the snackbar
 * ([turns]); the move of its file keys is [keyMove]; and [look] looks at
 * every file.
 */
class NotesBackup(repository: NotesRepository, turns: UndoTurns, keyMove: FileKeyMove, look: FilesLook) : AppBackup {
    /** The dialogs count the notes. The files are counted beside them. */
    override val countedType: String = NoteEntity.TABLE

    /**
     * Notes stores files. Only [FileKeyMove] ends a pending move of the
     * file keys, once every file key is sealed again (spec, "Before the
     * recovery key: the file key move"). Then every file on the phone is
     * read to its end and checked ([FilesLook]), which waits while Notes is
     * locked or not on the screen.
     */
    override val files: BackupFiles = BackupFiles.Stored(moveFileKeys = { keyMove.run() }, lookAtFiles = look::run)

    /**
     * Before a backup, Notes wipes every deleted record that is not wiped
     * yet, removes the streams that no record needs and checkpoints the
     * write-ahead file, as at every start. If any of it could not be done
     * now, no backup is made (spec, "Writing", point 1, and "A write
     * fails").
     */
    override val wipe: BackupWipe = BackupWipe.BeforeEach { repository.sweep(turns) }
}

/**
 * Notes' records and files in a backup and out of one
 * (docs/apps/notes/spec.md, "Backup contents"). Data version 1: two record
 * types, `note` and `attachment`, named after their tables, and the stream
 * of each file, byte for byte as it is stored, under its file's `id`. A
 * file's key is only in its record, wrapped.
 *
 * Writing ([list]) is one snapshot: one read transaction gives every
 * record of both tables, deleted ones too, and the list of files. The
 * records are read and given to the backup a page at a time
 * ([NoteLimits.NOTES_AT_A_TIME], [NoteLimits.FILES_AT_A_TIME]), in the
 * order of their change numbers, because every text or every file record
 * at once is more than the app's memory holds. A file whose note is not on
 * this phone, which only sync can bring, is left out with its stream: a
 * restore refuses a file without its note. The streams of the files of
 * that read that are not deleted and are whole on the phone follow, and
 * the rest are counted as left out: a stream that is missing or of another
 * length, and one that was found damaged or could not be read
 * ([FilesLook.mayGoIntoABackup]). No stream is removed while it runs: it
 * holds `NotesRepository.streams`. The wipe of the deleted records and the
 * look through every file come before it ([NotesBackup]). A deleted
 * record that still holds content stops it with [NotWipedException], so a
 * backup never holds deleted content.
 *
 * Reading ([restore]) takes the records in one write transaction through
 * `RecordWriter.takeFromBackup`, and stops with [UnreadableBackupException]
 * at the first thing this version cannot read. Then the transaction rolls
 * back and nothing changes. After it, the streams move in for the files
 * that have no whole one here, also when the stored record was newer and
 * stayed: **Undo** makes a file's record newer, and its key and its bytes
 * never change. A stream that a read found damaged is not whole. Which ones
 * come is told to [streamsCome] in the transaction, so that a stop of the
 * app before they are in loses nothing. Each that
 * moved in is told to [look], so that damage a read found in the stream
 * before no longer counts. Then [afterRestore] runs the sweep of every
 * start: deleted records are wiped, the files of deleted and wiped notes
 * go with their note's time, and streams that no record needs go (spec,
 * "After a restore"). If the stream of a file did not move in, the sweep
 * still runs, and then [restore] throws [FilesNotMovedInException] if that
 * file is still not deleted: a file that the sweep deleted with its note
 * needs no stream. Those files show "Not on this phone" or "This file is
 * damaged" (spec, "A write fails").
 *
 * The check of a backup runs the same checks of the records and the File
 * entries as the restore, and writes nothing ([checker]).
 */
class NotesBackupContent(
    private val database: NotesDatabase,
    private val repository: NotesRepository,
    clock: Clock,
    ids: IdSource,
    private val look: FilesLook,
    private val streamsCome: suspend (fileIds: Set<String>) -> Unit = {},
    private val afterRestore: suspend () -> Unit = {},
) : BackupContent {
    // takeFromBackup keeps the record fields it is given; the clock and the ID source are never used for it.
    private val notes = RecordWriter(database, database.notes(), clock, ids)
    private val files = RecordWriter(database, database.attachments(), clock, ids)
    private val store = repository.store

    override val dataVersion: Int = DATA_VERSION

    override suspend fun list(into: BackupSink) = repository.streams.withLock {
        // One snapshot: every row is read in one read transaction. A stream never changes, and none is removed while
        // this holds the lock, so each stream below is the file its record describes.
        val shown = database.withReadTransaction {
            val unwiped = database.notes().deletedNotWipedIds().isNotEmpty() || database.attachments().deletedNotWipedIds().isNotEmpty()
            if (unwiped) throw NotWipedException()
            eachRecord(database.notes()::changedSince, NoteLimits.NOTES_AT_A_TIME) { into.record(NotesBackupCodec.encode(it)) }
            // A file whose note is not on this phone, which only sync brings, stays out: a restore refuses it.
            eachRecord(database.attachments()::changedSinceWithNote, NoteLimits.FILES_AT_A_TIME) { into.record(NotesBackupCodec.encode(it)) }
            database.attachments().shownSizes()
        }
        val whole = shown.filter { look.mayGoIntoABackup(it.id, it.size) }
        // Not on this phone, damaged or not to be read: its record is in the backup, its stream is not (spec, "Writing", point 4).
        into.filesLeftOut((shown.size - whole.size).toLong())
        into.fileBytes(whole.sumOf { StreamLength.of(it.size) })
        whole.forEach { file ->
            store.open(file.id).use { into.file(file.id, StreamLength.of(file.size), it) }
        }
    }

    /**
     * Gives every record that [changedSince] reads to [action], deleted
     * ones too, in the order of their change numbers. A page of [pageSize]
     * records is given before the next is read, so only a few are in
     * memory.
     */
    private suspend fun <T : Record<T>> eachRecord(
        changedSince: suspend (afterChangeNumber: Long, limit: Int) -> List<T>,
        pageSize: Int,
        action: suspend (T) -> Unit,
    ) {
        var after = BEFORE_FIRST_CHANGE
        do {
            val page = changedSince(after, pageSize)
            page.forEach { action(it) }
            page.lastOrNull()?.let { after = it.changeNumber }
        } while (page.size == pageSize)
    }

    override fun checker(dataVersion: Int): BackupChecker = NotesBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = NotesBackupChecks(from.dataVersion)
        val notMovedIn = try {
            // The streams that will move in are named inside the transaction: whoever sees the records sees that too.
            val moveIn = database.withWriteTransaction {
                takeRecords(from, checks).also {
                    store.movingIn = needTheirStream(it)
                    streamsCome(store.movingIn)
                }
            }
            moveStreamsIn(from, moveIn)
        } finally {
            store.movingIn = emptySet()
        }
        afterRestore()
        // A file that the sweep deleted with its note needs no stream, and a second restore would bring none.
        if (notMovedIn.any { needsItsStream(it) }) throw FilesNotMovedInException()
    }

    /**
     * True if the file [id] is not deleted after the sweep, so that
     * restoring the same backup again brings its stream. A read that fails
     * counts as true: the restore did change Notes, so its ending must
     * not say that nothing changed, and a second restore does no harm.
     */
    private suspend fun needsItsStream(id: String): Boolean = try {
        database.attachments().find(id)?.record?.isDeleted == false
    } catch (_: SQLException) {
        true
    }

    /**
     * Takes every record of [from] and checks every File entry through
     * [checks], inside the restore's transaction. Returns the size of each
     * file whose stream may move in, whichever record won: it is not
     * deleted after the transaction, and the stream is as long as the
     * stored record says.
     */
    private suspend fun takeRecords(from: CheckedBackup, checks: NotesBackupChecks): Map<String, Long> {
        from.forEachRecord { record ->
            when (val row = checks.take(record)) {
                is NoteEntity -> notes.takeFromBackup(row)
                is AttachmentEntity -> files.takeFromBackup(row)
                else -> error("take gives only the two record types")
            }
        }
        val staged = HashMap<String, Long>()
        from.forEachFile { file ->
            checks.file(file.id, file.length)
            staged[file.id] = file.length
        }
        checks.end()
        return staged.mapNotNull { (id, length) ->
            // A file's `id` has one key and one content for good, so the backup's stream is the file's, also when the stored
            // record is newer: Undo writes the record again, never the file.
            val stored = database.attachments().find(id)
            val mayMove = stored != null && !stored.record.isDeleted && length == StreamLength.of(stored.size)
            if (mayMove) id to stored.size else null
        }.toMap()
    }

    /** The `id` of each file of [moveIn] whose stream a restore replaces, or brings: it is not whole here, or was found damaged. */
    private fun needTheirStream(moveIn: Map<String, Long>): Set<String> =
        moveIn.filterNot { (id, size) -> store.isWhole(id, size) && !look.isFoundDamaged(id) }.keys

    /**
     * Moves in, by a rename, each stream of [moveIn] that is not whole on
     * the phone: none there, or one of another length, which the staged one
     * replaces, or one that a read found damaged, if the staged one is
     * whole (spec, "After a restore", point 1). A rename that fails, or a
     * list of the staged streams that cannot be read, leaves those files as
     * a stop would: they show "Not on this phone", or "This file is
     * damaged", and restoring the same backup again brings them. Returns
     * the `id`s of the files of [moveIn] that this is true of at the end.
     * Each stream that moved in is told to [look], also when what follows
     * its rename failed.
     */
    private suspend fun moveStreamsIn(from: CheckedBackup, moveIn: Map<String, Long>): Set<String> {
        if (moveIn.isEmpty()) return emptySet()
        // The files whose stream in this backup is damaged like the one here: restoring it again would bring nothing better.
        val noBetter = mutableSetOf<String>()
        return repository.streams.withLock {
            try {
                from.forEachFile { file: CheckedFile ->
                    moveIn[file.id]?.let { size -> if (!moveOneIn(file, size)) noBetter += file.id }
                    store.movingIn -= file.id
                }
            } catch (_: IOException) {
                // The list of the staged streams could not be read: those it did not reach stay out, as after a stop.
            }
            moveIn.filter { (id, size) -> !store.mayBeWhole(id, size) || (look.isFoundDamaged(id) && id !in noBetter) }.keys
        }
    }

    /**
     * Moves the stream [file] of the backup in for its file of [size]
     * bytes, if that file needs it. False only if the one here was found
     * damaged and this one is damaged too: then the one here stays, because
     * what found it damaged may have been a fault of the storage that
     * passed, and backups that Notes made up to 1.1.1 can hold damaged
     * files. While that cannot be told, the one here stays too.
     */
    private suspend fun moveOneIn(file: CheckedFile, size: Long): Boolean {
        val isMissing = !store.mayBeWhole(file.id, size)
        if (!isMissing) {
            if (store.isWhole(file.id, size) && !look.isFoundDamaged(file.id)) return true
            // Damaged, or a look at the storage failed: what is here goes only for a copy that is certainly whole.
            val isWhole = look.isWholeCopy(file.id, size, file::open)
            if (isWhole != true) return isWhole == null
        }
        var isRenamed = false
        try {
            store.moveIn(file.id) { target ->
                file.moveTo(target)
                isRenamed = true
            }
        } catch (_: IOException) {
            // As a stop between the transaction and the moves: the record is there, its stream is not yet.
        }
        // Where none was before, a whole one now moved in, also when what followed the rename threw.
        if (isRenamed || (isMissing && store.isWhole(file.id, size))) look.streamMovedIn(file.id)
        return true
    }

    /** Notes' data version. */
    companion object {
        /** The data version Notes writes and reads. */
        const val DATA_VERSION: Int = 1
    }
}

/**
 * Every check of a restore of Notes before it writes, for a backup with
 * the data version [dataVersion]: of each record, of the records as a
 * whole, and of each File entry. A restore takes each record through
 * [take], and the check of a backup uses the same checks
 * ([NotesBackupContent.checker]), so a backup the check takes, the
 * restore takes too. Each refuses with [UnreadableBackupException].
 */
internal class NotesBackupChecks(dataVersion: Int) : BackupChecker {
    private val noteIds = HashSet<String>()
    private val notesOfFiles = HashSet<String>()
    private val backupFiles = HashMap<String, BackupFile>()
    private val fileEntries = HashSet<String>()
    private var recordsChecked = false

    /** What the checks know of one file record of the backup, to check its File entry. */
    private class BackupFile(val size: Long, val wiped: Boolean)

    init {
        if (dataVersion != NotesBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** Checks [record] and returns the note or the file it holds, as [NotesBackupCodec] decodes it. */
    fun take(record: BackupRecord): Record<*> {
        // takeFromBackup does not check the form of an ID. A file's ID names its stream on the phone.
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        return when (record.type) {
            NoteEntity.TABLE -> {
                if (!noteIds.add(record.fields.id)) throw UnreadableBackupException("a note ID is there twice")
                NotesBackupCodec.decodeNote(record, cleansTexts = true)
            }
            AttachmentEntity.TABLE -> {
                if (record.fields.id in backupFiles) throw UnreadableBackupException("a file ID is there twice")
                val row = NotesBackupCodec.decodeFile(record, cleansTexts = true)
                backupFiles[record.fields.id] = BackupFile(row.size, NoteRules.isWiped(row))
                notesOfFiles += row.noteId
                row
            }
            else -> throw UnreadableBackupException("a record of the type ${record.type}")
        }
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) {
        recordsAsAWhole()
        val backupFile = backupFiles[id] ?: throw UnreadableBackupException("a file entry with no file record")
        if (backupFile.wiped) throw UnreadableBackupException("a file entry of a wiped file")
        if (!fileEntries.add(id)) throw UnreadableBackupException("a file entry that is there twice")
        if (length != StreamLength.of(backupFile.size)) throw UnreadableBackupException("a file entry of another length")
    }

    override fun end() = recordsAsAWhole()

    /** Checks the records as a whole, once: after the last record, before the first File entry. */
    private fun recordsAsAWhole() {
        if (recordsChecked) return
        recordsChecked = true
        // A note is never purged, so every file's note is in the backup, deleted or not.
        if (!noteIds.containsAll(notesOfFiles)) throw UnreadableBackupException("a file whose note is not in the backup")
    }
}

/**
 * The content of the two record types, as docs/apps/notes/spec.md,
 * "Backup contents", fixes it. Numbers are big-endian. The four record
 * fields travel in the container.
 *
 * `note`, 11 + n + m bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 1 | `pinned`, `00` or `01` |
 * | 1 | 4 | `fileChanges`, int32 |
 * | 5 | 2 | n, the title's length in bytes, unsigned, 0 to 800 |
 * | 7 | n | The title, in UTF-8 |
 * | 7 + n | 4 | m, the text's length in bytes, 0 to 400,000 |
 * | 11 + n | m | The text, in UTF-8 |
 *
 * `attachment`, 29 + t + n + k bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 16 | `noteId`, the 16 bytes of the ID |
 * | 16 | 8 | `size`, int64 |
 * | 24 | 1 | t, the type's length, 0 to 127 |
 * | 25 | t | `mimeType`, in ASCII |
 * | 25 + t | 2 | n, the name's length in bytes, 0 to 1,020 |
 * | 27 + t | n | `name`, in UTF-8 |
 * | 27 + t + n | 2 | k, the wrapped key's length, 0 to 1,024 |
 * | 29 + t + n | k | `wrappedKey`, exactly as in the row |
 */
object NotesBackupCodec {
    /** The bytes of a note's content around its title and its text. */
    const val NOTE_FIXED_LENGTH: Int = 11

    /** The bytes of a file's content around its type, its name and its key. */
    const val FILE_FIXED_LENGTH: Int = 29

    /** The most bytes a title takes: 200 code points of 4 bytes. */
    const val MOST_TITLE_BYTES: Int = 4 * NoteLimits.MOST_TITLE

    /** The most bytes a text takes: 100,000 code points of 4 bytes. */
    const val MOST_BODY_BYTES: Int = 4 * NoteLimits.MOST_BODY

    /** The most bytes a file name takes: 255 code points of 4 bytes. */
    const val MOST_NAME_BYTES: Int = 4 * NoteLimits.MOST_NAME

    private const val ID_BYTES = 16
    private const val NOT_PINNED: Byte = 0
    private const val PINNED: Byte = 1

    /** A note as a backup record. */
    fun encode(row: NoteEntity): BackupRecord {
        val title = row.title.toByteArray(Charsets.UTF_8)
        val body = row.body.toByteArray(Charsets.UTF_8)
        return BackupRecord(
            NoteEntity.TABLE,
            row.record,
            ByteBuffer.allocate(NOTE_FIXED_LENGTH + title.size + body.size)
                .put(if (row.pinned) PINNED else NOT_PINNED)
                .putInt(row.fileChanges)
                .putShort(title.size.toShort())
                .put(title)
                .putInt(body.size)
                .put(body)
                .array(),
        )
    }

    /** A file as a backup record. Its wrapped key goes in exactly as it is in the row. */
    fun encode(row: AttachmentEntity): BackupRecord {
        val type = row.mimeType.toByteArray(Charsets.US_ASCII)
        val name = row.name.toByteArray(Charsets.UTF_8)
        val note = UUID.fromString(row.noteId)
        return BackupRecord(
            AttachmentEntity.TABLE,
            row.record,
            ByteBuffer.allocate(FILE_FIXED_LENGTH + type.size + name.size + row.wrappedKey.size)
                .putLong(note.mostSignificantBits)
                .putLong(note.leastSignificantBits)
                .putLong(row.size)
                .put(type.size.toByte())
                .put(type)
                .putShort(name.size.toShort())
                .put(name)
                .putShort(row.wrappedKey.size.toShort())
                .put(row.wrappedKey)
                .array(),
        )
    }

    /**
     * The note a `note` record holds, with the record fields of the backup
     * and change number 0, which `takeFromBackup` replaces. Throws
     * [UnreadableBackupException] for another type, another length, a
     * title or text that is not UTF-8 or breaks its limits, a value outside
     * its limits, or a record time that no record can hold.
     *
     * With [cleansTexts], a title comes back without the spaces that an
     * older version may have stored at its ends (ADR 0061): a restore
     * takes it so, and sync does not.
     */
    fun decodeNote(record: BackupRecord, cleansTexts: Boolean = false): NoteEntity {
        if (record.type != NoteEntity.TABLE) throw UnreadableBackupException("a record of the type ${record.type}")
        val bytes = record.content
        val content = Reading(bytes, NoteEntity.TABLE)
        val pinned = when (content.byte()) {
            NOT_PINNED.toInt() -> false
            PINNED.toInt() -> true
            else -> throw outside(NoteEntity.TABLE, "pinned")
        }
        val fileChanges = content.int()
        val title = content.text(content.short(), MOST_TITLE_BYTES, Charsets.UTF_8, "title")
        val body = content.text(content.int(), MOST_BODY_BYTES, Charsets.UTF_8, "text")
        content.end()
        val row = NoteEntity(record.fields, NO_CHANGE_NUMBER, title = title, body = body, pinned = pinned, fileChanges = fileChanges)
            .let { if (cleansTexts) NoteRules.ofBackup(it) else it }
        if (!NoteRules.isStored(row)) throw outside(NoteEntity.TABLE, "title, text or fileChanges")
        if (!record.fields.timesAreWithinLimits) throw outside(NoteEntity.TABLE, "createdAt, updatedAt or deletedAt")
        return row
    }

    /**
     * The file an `attachment` record holds, with the record fields of the
     * backup and change number 0, which `takeFromBackup` replaces. Throws
     * [UnreadableBackupException] for another type, another length, a
     * name or type that breaks its limits, a value outside its limits, the
     * wiped form included (`NoteRules.isStored`), or a record time that no
     * record can hold. [cleansTexts] is as in [decodeNote], for the name.
     */
    fun decodeFile(record: BackupRecord, cleansTexts: Boolean = false): AttachmentEntity {
        if (record.type != AttachmentEntity.TABLE) throw UnreadableBackupException("a record of the type ${record.type}")
        val content = Reading(record.content, AttachmentEntity.TABLE)
        val note = ByteBuffer.wrap(content.bytes(ID_BYTES))
        val noteId = UUID(note.long, note.long).toString()
        val size = content.long()
        val type = content.text(content.byte(), NoteLimits.TYPE_LENGTH.last, Charsets.US_ASCII, "mimeType")
        val name = content.text(content.short(), MOST_NAME_BYTES, Charsets.UTF_8, "name")
        val keyLength = content.short()
        if (keyLength > NoteLimits.WRAPPED_KEY_LENGTH.last) throw outside(AttachmentEntity.TABLE, "wrappedKey")
        val wrappedKey = content.bytes(keyLength)
        content.end()
        val row = AttachmentEntity(record.fields, NO_CHANGE_NUMBER, noteId, name, type, size, wrappedKey)
            .let { if (cleansTexts) NoteRules.ofBackup(it) else it }
        if (!NoteRules.isStored(row)) throw outside(AttachmentEntity.TABLE, "noteId, name, mimeType, size or wrappedKey")
        if (!record.fields.timesAreWithinLimits) throw outside(AttachmentEntity.TABLE, "createdAt, updatedAt or deletedAt")
        return row
    }

    /**
     * Reads the fields of one content in their order. A content that ends
     * inside a field, or goes on after the last one, has another length
     * than its fields give.
     */
    private class Reading(bytes: ByteArray, private val type: String) {
        private val buffer = ByteBuffer.wrap(bytes)

        fun byte(): Int = take(Byte.SIZE_BYTES) { buffer.get().toInt() and BYTE_MASK }

        fun short(): Int = take(Short.SIZE_BYTES) { buffer.short.toInt() and SHORT_MASK }

        fun int(): Int = take(Int.SIZE_BYTES) { buffer.int }

        fun long(): Long = take(Long.SIZE_BYTES) { buffer.long }

        fun bytes(count: Int): ByteArray = take(count) { ByteArray(count).also { buffer.get(it) } }

        /** A text of [length] bytes, at most [most], in [charset]. One that is not of that charset breaks its limits. */
        fun text(length: Int, most: Int, charset: Charset, what: String): String {
            if (length !in 0..most) throw outside(type, what)
            return decoded(bytes(length), charset) ?: throw outside(type, what)
        }

        /** The content must end here. */
        fun end() {
            if (buffer.hasRemaining()) throw lengthProblem()
        }

        private inline fun <T> take(count: Int, read: () -> T): T {
            if (count < 0 || buffer.remaining() < count) throw lengthProblem()
            return read()
        }

        private fun lengthProblem() = UnreadableBackupException("a $type record of ${buffer.capacity()} bytes, not the length its fields give")
    }

    /** [bytes] in [charset], or null if they are not of it. */
    private fun decoded(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun outside(type: String, what: String) = UnreadableBackupException("a $type record whose $what is outside its limits")

    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff

    /** `takeFromBackup` ignores the change number that comes with a record. */
    private const val NO_CHANGE_NUMBER = 0L
}
