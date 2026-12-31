package app.shkriuss.feature.notes

import android.content.ContentResolver
import android.database.SQLException
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.FileCrypto
import app.shkriuss.core.crypto.FileKey
import java.io.FilterInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * One file the system's "open document" screen gave (docs/apps/notes/spec.md,
 * "Adding a file", point 1). Notes keeps no lasting permission: it reads
 * the file once, when its add starts.
 */
interface PickedFile {
    /** The name the picker gives, or null. */
    fun name(): String?

    /** The type the picker gives, or null. */
    fun type(): String?

    /**
     * The size the picker reports, for the progress bar, or null. The count
     * of the bytes read is the size. A file of which fewer bytes come than
     * this says came incomplete, and is not added.
     */
    fun reportedSize(): Long?

    /** Opens the file to read it. Throws [IOException] or [SecurityException] if it cannot be read now. */
    fun open(): InputStream
}

/** A document the picker gave, read through [resolver]. */
class PickedDocument(private val resolver: ContentResolver, private val uri: Uri) : PickedFile {
    override fun name(): String? = column(OpenableColumns.DISPLAY_NAME) { cursor, index -> cursor.getString(index) }

    // From the provider's column, as the name and the size: `ContentResolver.getType` logs the address when a provider fails.
    override fun type(): String? = column(DocumentsContract.Document.COLUMN_MIME_TYPE) { cursor, index -> cursor.getString(index) }

    override fun reportedSize(): Long? = column(OpenableColumns.SIZE) { cursor, index -> if (cursor.isNull(index)) null else cursor.getLong(index) }

    override fun open(): InputStream = resolver.openInputStream(uri) ?: throw FileNotFoundException("The picker gave no file")

    private fun <T> column(name: String, read: (android.database.Cursor, Int) -> T?): T? = try {
        resolver.query(uri, arrayOf(name), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(name)
            if (index >= 0 && cursor.moveToFirst()) read(cursor, index) else null
        }
    } catch (_: RuntimeException) {
        // A provider that cannot answer gives no name: the file gets the name of a file with none.
        null
    }
}

/**
 * Where **Save a copy** writes: the document that Android's "create
 * document" screen made. Notes never deletes it, also after a copy that
 * failed: when a delete fails, Android writes the storage app's error to
 * the phone's log from Notes' own process, and that error names the file
 * (docs/apps/notes/spec.md, "A write fails").
 */
interface CopyTarget {
    /** Opens the document to write, in the mode that cuts off old content. */
    fun open(): OutputStream

    /** True only if the provider says the document holds no bytes. A provider that cannot tell gives false. */
    fun isEmpty(): Boolean
}

/**
 * True if a copy that failed left this document as it was: Notes never
 * [opened] it to write, and its provider did not say it is empty, as for a
 * file the user chose to replace. Then the message says nothing of it, so
 * that it never asks the user to delete a file that may be theirs.
 * Otherwise part of the copy, or an empty document, stays, and the message
 * asks the user to delete it (docs/apps/notes/spec.md, "A write fails").
 */
internal fun CopyTarget.keptAsItWas(opened: Boolean): Boolean = !opened && !isEmpty()

/** A document the "create document" screen made, written through [resolver]. */
class ChosenDocument(private val resolver: ContentResolver, private val uri: Uri) : CopyTarget {
    override fun open(): OutputStream = resolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException("No document to write")

    override fun isEmpty(): Boolean = try {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            index >= 0 && cursor.moveToFirst() && !cursor.isNull(index) && cursor.getLong(index) == 0L
        } ?: false
    } catch (_: RuntimeException) {
        // A provider that cannot answer may hold something: the document stays.
        false
    }
}

/** What the row of a file says when it cannot be opened (docs/apps/notes/spec.md, "Files that cannot be opened"). */
enum class FileState {
    /** It can be opened. */
    READY,

    /** "Not on this phone": its stream is not here. */
    NOT_ON_PHONE,

    /** "Notes cannot open its files now. Open Recovery key in Settings.": the app lock was reset, or a keyset file is damaged. */
    KEYS_NOT_USABLE,

    /** "This file can no longer be opened": its key was given up, or needs another recovery key. */
    NO_LONGER_OPENS,

    /** "This file is damaged": its wrapped key or its stream is damaged, cut, or of the wrong length. */
    DAMAGED,
}

/** What **Save a copy** did (docs/apps/notes/spec.md, "Showing an image, and saving a copy" and "A write fails"). */
enum class CopyResult {
    /** "Copy saved". */
    SAVED,

    /** "This file is damaged. No copy was saved.": the document was never opened to write and its provider did not say it is empty, so it stays as it was. */
    DAMAGED,

    /** "This file is damaged. Part of it may be in the place you chose. Delete it there.": part of the copy, or an empty document, stays. */
    DAMAGED_PART_LEFT,

    /** "Could not save the copy.": the document was never opened to write and its provider did not say it is empty, so it stays as it was. */
    FAILED,

    /** "Could not save the copy. Part of it may be in the place you chose. Delete it there.": part of the copy, or an empty document, stays. */
    FAILED_PART_LEFT,

    /** Another copy is being saved: one copy at a time. Nothing was written. */
    BUSY,
}

/**
 * Reads the files of the notes: the state of each row, the stream of a
 * file decrypted in memory for an image, and **Save a copy**, the one way
 * a file leaves Notes (docs/apps/notes/spec.md, "Showing an image, and
 * saving a copy"). A stream is checked segment by segment as it is read,
 * and is whole only when it has ended without an error. Nothing Notes
 * decrypts is written anywhere but into the document the user chose.
 *
 * A key is opened only while [fileKeysUsable] is true: while Notes is on
 * the screen and the gate of the app lock is open. A read that comes to
 * its turn later, as an image after the ones before it, waits until then
 * (docs/security/crypto-design.md, "Keys in memory", point 5).
 */
class FileReader(
    private val repository: NotesRepository,
    private val files: FileCrypto,
    /** True if a keyset file is damaged: then no file opens until the recovery key repairs it or the files are given up. */
    private val keysetIsDamaged: () -> Boolean,
    private val fileKeysUsable: Flow<Boolean>,
    private val work: CoroutineContext,
    /** Opens the stream of the file with this `id` for reading. Tests pass one that fails. */
    private val openStream: (fileId: String) -> InputStream = repository.store::open,
) {
    private val copying = Mutex()

    /**
     * The files whose stream a read found damaged while Notes runs. A
     * stream changes only when sync or a restore moves in a new one
     * ([streamMovedIn]): until then it stays damaged, unless the look
     * before a backup reads all of it without an error ([readThrough]).
     * Used only while holding its own lock, as [replaced].
     */
    private val foundDamaged = mutableSetOf<String>()

    /** How many new streams moved in for each file while Notes runs. Used only while holding the lock of [foundDamaged]. */
    private val replaced = mutableMapOf<String, Int>()

    private val movedIn = MutableStateFlow(0L)

    /**
     * Counts the streams that sync or a restore moved in while Notes runs.
     * An open note reads the states of its files again after each, so a
     * file that said "Not on this phone" shows once its stream is here.
     */
    val streamsMovedIn: StateFlow<Long> = movedIn.asStateFlow()

    /** Sync or a restore moved in a new stream of the file [fileId]: what a read found in the one before no longer counts. */
    fun streamMovedIn(fileId: String) {
        synchronized(foundDamaged) {
            replaced[fileId] = replacedSoFar(fileId) + 1
            foundDamaged -= fileId
        }
        movedIn.update { it + 1 }
    }

    /** How many new streams of the file [fileId] moved in so far. A read asks before it opens the stream. */
    internal fun replacedSoFar(fileId: String): Int = synchronized(foundDamaged) { replaced[fileId] ?: 0 }

    /** True if a read found the stream of the file [fileId] damaged while Notes runs, and it is still that stream. */
    fun isFoundDamaged(fileId: String): Boolean = synchronized(foundDamaged) { fileId in foundDamaged }

    /**
     * Keeps that a read found the stream of the file [fileId] damaged. It
     * counts only if no new stream moved in since the read asked for
     * [replacedBefore]: a read that is still open on the old stream says
     * nothing of the new one.
     */
    private fun markDamaged(fileId: String, replacedBefore: Int) {
        synchronized(foundDamaged) {
            if (replacedSoFar(fileId) == replacedBefore) foundDamaged += fileId
        }
    }

    /** Takes back what [markDamaged] kept of the file [fileId], for a read of that same stream that was whole. */
    private fun markWhole(fileId: String, replacedBefore: Int) {
        synchronized(foundDamaged) {
            if (replacedSoFar(fileId) == replacedBefore) foundDamaged -= fileId
        }
    }

    /**
     * The state of [file], from its stream on the phone and from what
     * `FileCrypto` answers for its key. A read of the database that fails
     * throws its `SQLException`: the screen shows that it cannot open the
     * notes. A look at the storage that fails says nothing against the
     * file: only a stream that is certainly not here is missing. A stream
     * of the right length is checked segment by segment only as it is read:
     * once a read, an image, a copy or the look before a backup, met
     * damage, the file is damaged from then on.
     */
    suspend fun stateOf(file: NoteFile): FileState = withContext(work) {
        val store = repository.store
        // Before the look at its length: a stream that moves in between the two is whole, not damaged.
        val isHere = store.has(file.id)
        val mayBeWhole = store.mayBeWhole(file.id, file.size)
        when {
            !mayBeWhole && !isHere -> FileState.NOT_ON_PHONE
            !mayBeWhole || isFoundDamaged(file.id) -> FileState.DAMAGED
            else -> try {
                if (keyOf(file.id) == null) FileState.NOT_ON_PHONE else FileState.READY
            } catch (refused: BlobException) {
                stateOf(refused.answer)
            }
        }
    }

    /**
     * Opens the stream of [file], decrypted. A read throws [BlobException]
     * at the first segment that is damaged; the file counts as whole only
     * when the stream has ended without one. Throws [BlobException] or
     * [IOException] if it cannot be opened. Close it after use.
     */
    suspend fun open(file: NoteFile): InputStream = openNoticing(file)

    private suspend fun openNoticing(file: NoteFile): Noticing = withContext(work) {
        val key = keyOf(file.id) ?: throw FileNotFoundException("The file is deleted")
        val replacedBefore = replacedSoFar(file.id)
        val input = openStream(file.id)
        val decrypting = try {
            key.decryptingStream(file.id, input)
        } catch (failed: Exception) {
            input.close()
            if (failed is BlobException && failed.answer == BlobAnswer.DAMAGED_OR_CHANGED) markDamaged(file.id, replacedBefore)
            throw failed
        }
        Noticing(decrypting) { markDamaged(file.id, replacedBefore) }
    }

    /**
     * The file key of the file [fileId], or null if the file is deleted. It
     * waits until Notes may use the file keys, and asks again right before
     * it opens the key.
     */
    private suspend fun keyOf(fileId: String): FileKey? {
        while (true) {
            fileKeysUsable.first { it }
            val wrapped = repository.wrappedKeyOf(fileId) ?: return null
            // Notes can leave the screen during the read. When it is back, the key may be sealed anew: it is read again.
            if (fileKeysUsable.first()) return files.unwrap(fileId, wrapped)
        }
    }

    /** How a read of a stream from its start to its end went ([readThrough]). */
    enum class StreamEnd {
        /** It ended without an error, with as many bytes as the file's record says. */
        WHOLE,

        /** A part of it is damaged, cut or swapped. */
        DAMAGED,

        /** The storage could not read it. This is no damage: another read may go well. */
        UNREADABLE,

        /** Every byte of it could be read. Whether they are right is not known, because its key cannot be used now. */
        NOT_JUDGED,
    }

    /** How a read of a stored stream went ([end]), and which stream it read: the one after [replacedBefore] new ones ([replacedSoFar]). */
    internal class ReadThrough(val end: StreamEnd, val replacedBefore: Int)

    /**
     * Reads the stored stream of the file [fileId] of [size] bytes to its
     * end and checks each segment with the file's key, for the look before
     * a backup (`FilesLook`). [read] gets the bytes read so far. Nothing
     * decrypted is kept or written. A damaged stream is damaged from now
     * on, as after every other read. One that is whole now no longer is,
     * whatever a read before said: a fault of the storage can pass. When
     * the file's key cannot be used, for example because it was given up,
     * its stream is read as it is stored, so that one that cannot be read
     * is found all the same. It does not wait for the keys as [open] does:
     * `FilesLook` calls it only while they may be used, and stops it when
     * that ends.
     */
    internal suspend fun readThrough(fileId: String, size: Long, read: (bytes: Long) -> Unit): ReadThrough = withContext(work) {
        val replacedBefore = replacedSoFar(fileId)
        val end = readToEnd(fileId, size, { openStream(fileId) }, read)
        if (end == StreamEnd.DAMAGED) markDamaged(fileId, replacedBefore)
        if (end == StreamEnd.WHOLE) markWhole(fileId, replacedBefore)
        ReadThrough(end, replacedBefore)
    }

    /**
     * Reads a copy of the stream of the file [fileId] of [size] bytes, such
     * as the one in a backup, which [open] opens, as [readThrough] reads
     * the stored one. It changes nothing that is known of the stored one.
     */
    internal suspend fun readCopy(fileId: String, size: Long, open: () -> InputStream): StreamEnd =
        withContext(work) { readToEnd(fileId, size, open) {} }

    private suspend fun readToEnd(fileId: String, size: Long, open: () -> InputStream, read: (bytes: Long) -> Unit): StreamEnd {
        val key = try {
            repository.wrappedKeyOf(fileId)?.let { files.unwrap(fileId, it) }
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
            val count = count(key?.decryptingStream(fileId, input) ?: input, read)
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

    /** A decrypted stream that tells [onDamage] when a read meets a damaged segment. */
    private class Noticing(input: InputStream, val onDamage: () -> Unit) : FilterInputStream(input) {
        override fun read(): Int = noticing { super.read() }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = noticing { super.read(buffer, offset, length) }

        override fun skip(count: Long): Long = noticing { super.skip(count) }

        private inline fun <T> noticing(read: () -> T): T {
            try {
                return read()
            } catch (damaged: BlobException) {
                if (damaged.answer == BlobAnswer.DAMAGED_OR_CHANGED) onDamage()
                throw damaged
            }
        }
    }

    /**
     * **Save a copy** of [file] into [target]: decrypted, byte for byte as
     * it was picked, with [progress] given the bytes written. One copy at a
     * time. A copy that meets damage or a failed write stops. The document
     * stays: Notes never deletes it ([CopyTarget]), and the result says
     * whether it was kept as it was ([keptAsItWas]).
     */
    suspend fun saveCopy(file: NoteFile, target: CopyTarget, progress: (Long) -> Unit = {}): CopyResult {
        if (!copying.tryLock()) return CopyResult.BUSY
        try {
            return withContext(work) {
                val opened = Opened()
                val outcome = copy(file, target, opened, progress)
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

    private suspend fun copy(file: NoteFile, target: CopyTarget, opened: Opened, progress: (Long) -> Unit): Outcome {
        val source = try {
            openNoticing(file)
        } catch (refused: BlobException) {
            return if (refused.answer == BlobAnswer.DAMAGED_OR_CHANGED && !keysetIsDamaged()) Outcome.DAMAGED else Outcome.FAILED
        } catch (_: IOException) {
            return Outcome.FAILED
        } catch (_: SQLException) {
            return Outcome.FAILED
        }
        try {
            return writeCopy(source, file, target, opened, progress)
        } finally {
            try {
                source.close()
            } catch (_: IOException) {
                // The reads and writes gave the copy its outcome: a close that fails after them changes nothing.
            }
        }
    }

    /** Writes [input], the decrypted stream of [file], into [target], and marks [opened] once the document is open. */
    private fun writeCopy(input: Noticing, file: NoteFile, target: CopyTarget, opened: Opened, progress: (Long) -> Unit): Outcome {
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
                    input.read(buffer)
                } catch (damaged: BlobException) {
                    return if (damaged.answer == BlobAnswer.DAMAGED_OR_CHANGED) Outcome.DAMAGED else Outcome.FAILED
                } catch (_: IOException) {
                    return Outcome.FAILED
                }
                if (read < 0) break
                output.write(buffer, 0, read)
                written += read
                progress(written)
            }
            output.close()
            // A stream that decrypts to another length than its record says is not the file that was picked.
            if (written == file.size) {
                Outcome.SAVED
            } else {
                input.onDamage()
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
                // Closed already, or the failure is reported: a provider can fail its own way here too, such as with a
                // SecurityException, and the copy has its outcome already.
            }
        }
    }

    /** The state a refusal of `core/crypto` gives. A damaged keyset file makes every file wait for the recovery key. */
    private fun stateOf(answer: BlobAnswer): FileState = when (answer) {
        BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW -> FileState.KEYS_NOT_USABLE
        BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY -> if (keysetIsDamaged()) FileState.KEYS_NOT_USABLE else FileState.NO_LONGER_OPENS
        BlobAnswer.DAMAGED_OR_CHANGED -> if (keysetIsDamaged()) FileState.KEYS_NOT_USABLE else FileState.DAMAGED
        BlobAnswer.NOT_ONE_OF_OURS, BlobAnswer.MADE_BY_A_NEWER_VERSION, BlobAnswer.WRONG_KIND -> FileState.DAMAGED
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}

/** A file that is waiting to be added, or being added: its row says "Adding ticket.jpg", with a progress bar. */
data class AddingFile(
    /** A number for the row, unique while Notes runs. */
    val key: Long,
    /** The note it goes to. */
    val noteId: String,
    /** Its name, once the add read it from the picker. */
    val name: String?,
    /** The bytes copied so far. */
    val done: Long,
    /** The size the picker reported, or null: the bar then shows no fraction. */
    val total: Long?,
)

/** Why a file was not added: the words of the snackbar (docs/apps/notes/spec.md, "Adding a file" and "A write fails"). */
sealed interface AddProblem {
    /** "A note holds at most 20 files. 3 files were not added." */
    data class NoteFull(val notAdded: Int) : AddProblem

    /** "Notes keeps 1 GB of files. Remove some to add more." */
    data object AllFull : AddProblem

    /** "ticket.jpg is larger than 25 MB." */
    data class TooLarge(val name: String) : AddProblem

    /** "The note was deleted. The file was not added." */
    data object NoteDeleted : AddProblem

    /** "Could not add ticket.jpg. The phone may be full." */
    data class CouldNotAdd(val name: String) : AddProblem

    /** "Could not read ticket.jpg. Pick it again." */
    data class CouldNotRead(val name: String) : AddProblem

    /** "Notes cannot open its files now. Open Recovery key in Settings.": no new file key can be sealed now. */
    data object KeysNotUsable : AddProblem
}

/**
 * The adds of files, one at a time in all of Notes, in the order the
 * files were picked, also across notes (docs/apps/notes/spec.md, "Adding
 * a file"). A note's screen hands its picked files here and they wait,
 * in memory only, until they start: a file starts only while [canStart]
 * says that Notes is on the screen and the gate of the app lock is open,
 * because no new file key is made otherwise. A file whose gate closes
 * before its key is made waits again. An add that has started
 * goes on when its note closes, when Notes locks and when the screen
 * turns off: its key is made before the copy starts.
 *
 * Each add checks the counts when it starts, so two adds never pass a
 * count together. It reserves the file's `id`, makes and wraps a new file
 * key, encrypts the picked bytes into `<id>.part`, counting them, renames
 * the part and writes the record with its note in one transaction. An add
 * holds [fileKeys] from the key to the record, so the move of the file
 * keys never finishes while a key is wrapped before its record exists.
 * [tell] gets the words of each problem. [unnamed] gives the name of a
 * file whose picker gives none, "File", from the app's strings.
 */
class FileAdds(
    private val repository: NotesRepository,
    private val files: FileCrypto,
    private val canStart: Flow<Boolean>,
    private val fileKeys: Mutex,
    private val tell: (AddProblem) -> Unit,
    private val unnamed: () -> String,
    scope: CoroutineScope,
    private val work: CoroutineContext,
    private val afterLastAdd: suspend (noteId: String) -> Unit = {},
) {
    private class Waiting(val key: Long, val batch: Long, val noteId: String, val picked: PickedFile)

    private val lock = Any()
    private val queue = ArrayDeque<Waiting>()

    /**
     * For each batch larger than one more than a note holds, its files that
     * wait outside the queue, in their order. Each that ends lets the next
     * one in ([done]), so a batch has at most that many files in the queue
     * and on the screen, and a file that fails leaves room for the next.
     */
    private val later = HashMap<Long, ArrayDeque<PickedFile>>()

    /** For each batch of a pick larger than the files tried of one, how many of its files are never tried. */
    private val neverTried = HashMap<Long, Int>()
    private var nextKey = 1L
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val rows = MutableStateFlow<List<AddingFile>>(emptyList())

    /** The files that wait or are being added, in their order. The first one may be running. */
    val adding: StateFlow<List<AddingFile>> = rows.asStateFlow()

    init {
        scope.launch(work) { runAdds() }
    }

    /**
     * Adds [picked] to the note [noteId], after every file picked before. A
     * new note is made with its first file. At most
     * [NoteLimits.MOST_FILES_TRIED_PER_PICK] of them are tried; those past
     * them, and [notTried] more that the pick had, are told as not added
     * (decided by the owner).
     */
    fun add(noteId: String, picked: List<PickedFile>, notTried: Int = 0) {
        val tried = picked.take(NoteLimits.MOST_FILES_TRIED_PER_PICK)
        val untried = picked.size - tried.size + notTried
        if (tried.isEmpty()) {
            if (untried > 0) tell(AddProblem.NoteFull(untried))
            return
        }
        // A note holds at most 20 files: one more than that waits in the queue at a time, enough to meet the count, and
        // the rest come in one by one as files end. So a picker that gives thousands of files costs no more than 21 rows.
        val queued = tried.take(MOST_QUEUED)
        synchronized(lock) {
            val batch = nextKey
            val waiting = queued.map { file -> Waiting(nextKey++, batch, noteId, file) }
            queue.addAll(waiting)
            if (tried.size > queued.size) later[batch] = ArrayDeque(tried.drop(queued.size))
            if (untried > 0) neverTried[batch] = untried
            rows.value += waiting.map { AddingFile(it.key, noteId, name = null, done = 0, total = null) }
        }
        wake.trySend(Unit)
    }

    /** True while a file waits to be added to the note [noteId], or is being added to it. */
    fun isAddingTo(noteId: String): Boolean = synchronized(lock) { queue.any { it.noteId == noteId } }

    /** New notes whose screen closed while files waited for them: given up once their last add ends without making them. */
    private val handedOver = mutableSetOf<String>()

    /**
     * The screen of the new note [noteId] closed, or went, while files may
     * still be added to it. Once no file waits for it any more, the note is
     * given up if no add made it, so that it no longer counts towards
     * 5,000. A note that an add made is kept.
     */
    fun giveUpNewNoteAfterAdds(noteId: String) {
        val now = synchronized(lock) {
            if (queue.any { it.noteId == noteId }) {
                handedOver += noteId
                false
            } else {
                true
            }
        }
        if (now) repository.giveUpNewNote(noteId)
    }

    /** True while a file was added whose record may not be flushed to storage yet. Used only by [runAdds]. */
    private var notFlushed = false

    private suspend fun runAdds() {
        while (true) {
            val next = synchronized(lock) { queue.firstOrNull() }
            if (next == null) {
                wake.receive()
                continue
            }
            // The rest of the pick may wait for long: what was added of it does not.
            if (!canStart.first()) flushAdded()
            canStart.first { it }
            var waits = false
            var last = false
            try {
                waits = !addOne(next)
                if (!waits && isLastOfItsBatch(next)) flushAdded()
            } finally {
                if (!waits) last = done(next)
            }
            // A closed note waits for its last add before it is looked at for being empty.
            if (last) afterLastAdd(next.noteId)
        }
    }

    private fun isLastOfItsBatch(waiting: Waiting): Boolean =
        synchronized(lock) { queue.none { it !== waiting && it.batch == waiting.batch } && waiting.batch !in later }

    /**
     * Flushes the records of the files added since the last flush, before
     * the row of the last one goes: the user may delete the originals next.
     * A write is only in the write-ahead file until then, so a power loss
     * could take a record, and the next start would remove its stream. A
     * flush that cannot finish now is tried again in the background.
     */
    private suspend fun flushAdded() {
        if (!notFlushed) return
        notFlushed = false
        repository.flushOrRetry()
    }

    /** How the add of one file ended. */
    private sealed interface AddEnd {
        /** The file is added. */
        data object Added : AddEnd

        /** The gate closed before the file's key was made: the file stays first in the queue and waits for it. */
        data object Waits : AddEnd

        /** The file is not added, for [problem]. */
        class Failed(val problem: AddProblem) : AddEnd
    }

    /**
     * Takes [waiting] off the queue and its row away, and lets the next
     * file of its batch that waits outside the queue in, after the last of
     * its batch, so the files keep the order they were picked in. When it
     * was the last of its batch and no file of it was refused for the
     * count, the files of the pick that were never tried are told as not
     * added. True when it was the last file that waited for its note.
     */
    private fun done(waiting: Waiting): Boolean {
        var noneLeft = false
        var notTried = 0
        val giveUp = synchronized(lock) {
            queue.remove(waiting)
            val rest = rows.value.filter { it.key != waiting.key }
            val next = later[waiting.batch]?.removeFirstOrNull()
            if (later[waiting.batch]?.isEmpty() == true) later.remove(waiting.batch)
            rows.value = if (next == null) {
                rest
            } else {
                val last = queue.indexOfLast { it.batch == waiting.batch }
                val entering = Waiting(nextKey++, waiting.batch, waiting.noteId, next)
                queue.add(last + 1, entering)
                val row = AddingFile(entering.key, entering.noteId, name = null, done = 0, total = null)
                val lastRow = if (last < 0) -1 else rest.indexOfFirst { it.key == queue[last].key }
                rest.toMutableList().apply { add(lastRow + 1, row) }
            }
            if (queue.none { it.batch == waiting.batch }) notTried = neverTried.remove(waiting.batch) ?: 0
            noneLeft = queue.none { it.noteId == waiting.noteId }
            noneLeft && handedOver.remove(waiting.noteId)
        }
        if (notTried > 0) tell(AddProblem.NoteFull(notTried))
        if (giveUp) repository.giveUpNewNote(waiting.noteId)
        return noneLeft
    }

    /**
     * Takes the other files of [waiting]'s batch off the queue, and returns
     * how many files of the batch are not added: [waiting], the rest of
     * the queue, and those that wait outside it.
     */
    private fun dropBatch(waiting: Waiting): Int = synchronized(lock) {
        val rest = queue.filter { it !== waiting && it.batch == waiting.batch }
        queue.removeAll(rest.toSet())
        val keys = rest.map { it.key }.toSet()
        rows.value = rows.value.filter { it.key !in keys }
        rest.size + 1 + (later.remove(waiting.batch)?.size ?: 0) + (neverTried.remove(waiting.batch) ?: 0)
    }

    private fun show(waiting: Waiting, change: (AddingFile) -> AddingFile) = synchronized(lock) {
        rows.value = rows.value.map { if (it.key == waiting.key) change(it) else it }
    }

    /**
     * Adds the file of [waiting], or tells why not. Returns false when the
     * gate closed after the add began but before the file's key was made:
     * the file then waits, first in the queue, for the gate to open again.
     */
    private suspend fun addOne(waiting: Waiting): Boolean {
        val noteId = waiting.noteId
        try {
            if (repository.findNote(noteId) == null && !repository.isNewNote(noteId)) {
                dropBatch(waiting)
                tell(AddProblem.NoteDeleted)
                return true
            }
            if (repository.shownFileCount(noteId) >= NoteLimits.MOST_FILES_PER_NOTE) {
                tell(AddProblem.NoteFull(dropBatch(waiting)))
                return true
            }
            val startBytes = repository.shownBytes()
            if (startBytes >= NoteLimits.MOST_ALL_FILE_BYTES) {
                dropBatch(waiting)
                tell(AddProblem.AllFull)
                return true
            }
            val name = FileText.name(readOrNull { waiting.picked.name() }, unnamed())
            val type = FileText.type(readOrNull { waiting.picked.type() })
            val total = readOrNull { waiting.picked.reportedSize() }
            show(waiting) { it.copy(name = name, total = total) }
            // The provider's answers and the turn for the keys take time, so the gate is looked at again just before the key.
            val end = fileKeys.withLock { if (canStart.first()) copyAndWrite(waiting, name, type, total, startBytes) else AddEnd.Waits }
            when (end) {
                AddEnd.Added -> notFlushed = true
                AddEnd.Waits -> return false
                is AddEnd.Failed -> tell(end.problem)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A database that refuses, a full disk while the first file key is stored, or anything else: the file is
            // not added, its part and stream are gone, and the files after it still wait their turn.
            tell(AddProblem.CouldNotAdd(FileText.name(readOrNull { waiting.picked.name() }, unnamed())))
        }
        return true
    }

    /** The copy and the record, holding [fileKeys]. [total] is the size the picker gave, or null. */
    private suspend fun copyAndWrite(waiting: Waiting, name: String, type: String, total: Long?, startBytes: Long): AddEnd {
        val fileId = repository.reserveFileId()
        try {
            val key = files.newFileKey()
            val wrapped = try {
                files.wrap(fileId, key)
            } catch (keys: BlobException) {
                // A lock takes the keys away and then closes the gate: a lock that came after the last look at it.
                val locked = keys.answer == BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW && !canStart.first()
                return if (locked) AddEnd.Waits else AddEnd.Failed(AddProblem.KeysNotUsable)
            } catch (_: IOException) {
                // The first file key of an app with no recovery key is stored here: the phone may be full.
                return AddEnd.Failed(AddProblem.CouldNotAdd(name))
            }
            val input = try {
                waiting.picked.open()
            } catch (_: IOException) {
                return AddEnd.Failed(AddProblem.CouldNotRead(name))
            } catch (_: SecurityException) {
                return AddEnd.Failed(AddProblem.CouldNotRead(name))
            }
            val copied = try {
                encrypt(waiting, input, fileId, key, name, total, startBytes)
            } finally {
                try {
                    input.close()
                } catch (_: Exception) {
                    // Every byte was read already, or the copy failed for its own reason: a close that fails changes nothing.
                }
            }
            if (copied is Copied.Stopped) return AddEnd.Failed(copied.problem)
            val size = (copied as Copied.Whole).size
            val added = try {
                repository.addFile(waiting.noteId, fileId, name, type, size, wrapped)
            } catch (failed: Exception) {
                repository.store.remove(fileId)
                throw failed
            }
            if (added == FileAdded.NOTE_DELETED) {
                repository.store.remove(fileId)
                return AddEnd.Failed(AddProblem.NoteDeleted)
            }
            return AddEnd.Added
        } finally {
            repository.releaseFileId(fileId)
        }
    }

    /** How a copy into the part ended. */
    private sealed interface Copied {
        /** The stream is whole and renamed to `<id>`: the file had [size] bytes. */
        class Whole(val size: Long) : Copied

        /** The copy stopped for [problem], and the part is deleted. */
        class Stopped(val problem: AddProblem) : Copied
    }

    /**
     * Encrypts [source] into `<id>.part`, counting the bytes, then flushes
     * it and renames it to `<id>`. Stops at 25,000,001 bytes, or when the
     * count takes all files past 1 GB. When fewer bytes came than [total],
     * the size the picker gave, the file came incomplete: some storage apps
     * end a stream early without an error, and the user may delete the
     * original next. On a problem the part is deleted.
     */
    private fun encrypt(
        waiting: Waiting,
        source: InputStream,
        fileId: String,
        key: FileKey,
        name: String,
        total: Long?,
        startBytes: Long,
    ): Copied {
        val part = try {
            repository.store.startPart(fileId)
        } catch (_: IOException) {
            return Copied.Stopped(AddProblem.CouldNotAdd(name))
        }
        val problem = try {
            copyInto(waiting, source, key.encryptingStream(fileId, part.output), name, total, startBytes)
        } catch (_: IOException) {
            CopyEnd(0, AddProblem.CouldNotAdd(name))
        } catch (cancelled: CancellationException) {
            part.abandon()
            throw cancelled
        } catch (_: Exception) {
            // A provider that fails in its own way while it is read, such as with a SecurityException.
            CopyEnd(0, AddProblem.CouldNotRead(name))
        }
        if (problem.stop == null) {
            try {
                part.finish()
                return Copied.Whole(problem.count)
            } catch (_: IOException) {
                part.abandon()
                repository.store.remove(fileId)
                return Copied.Stopped(AddProblem.CouldNotAdd(name))
            }
        }
        part.abandon()
        return Copied.Stopped(problem.stop)
    }

    /** How the copy loop ended: the bytes read, and the problem that stopped it, or null. */
    private class CopyEnd(val count: Long, val stop: AddProblem?)

    /** Copies [source] into [encrypting] and closes it, counting the bytes. A write that fails throws [IOException]. */
    private fun copyInto(
        waiting: Waiting,
        source: InputStream,
        encrypting: OutputStream,
        name: String,
        total: Long?,
        startBytes: Long,
    ): CopyEnd {
        var count = 0L
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = try {
                source.read(buffer)
            } catch (_: IOException) {
                return CopyEnd(count, AddProblem.CouldNotRead(name))
            }
            if (read < 0) break
            count += read
            if (count > NoteLimits.MOST_FILE_BYTES) return CopyEnd(count, AddProblem.TooLarge(name))
            if (startBytes + count > NoteLimits.MOST_ALL_FILE_BYTES) return CopyEnd(count, AddProblem.AllFull)
            encrypting.write(buffer, 0, read)
            val done = count
            show(waiting) { it.copy(done = done) }
        }
        if (total != null && count < total) return CopyEnd(count, AddProblem.CouldNotRead(name))
        encrypting.close()
        return CopyEnd(count, null)
    }

    /** [read], or null if the picker's provider fails: the name is then [unnamed] and the type `application/octet-stream`. */
    private inline fun <T> readOrNull(read: () -> T?): T? = try {
        read()
    } catch (_: RuntimeException) {
        null
    }

    private companion object {
        const val BUFFER = 64 * 1024

        /** The most files of one batch in the queue at a time: one more than a note holds, enough to meet its count. */
        const val MOST_QUEUED = NoteLimits.MOST_FILES_PER_NOTE + 1
    }
}
