package app.shkriuss.core.photos.files

import android.database.SQLException
import app.shkriuss.core.data.RecordWriter
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the streams of an app that something needs, and removes the others
 * (docs/apps/meals/spec.md, "Deleting and the wipe" and "Stopped between
 * two writes"). The database is the truth: a stream is written before its
 * record, and removed after its record is wiped.
 *
 * A **new file** has a stream and no record yet, as a photo of an open
 * form. Until the app wrote its record ([written]) or drops it ([drop]),
 * its `id` stays reserved in [writer], so that nothing here removes its
 * stream, and its wrapped key stays here, in memory only.
 *
 * The app has the table of its files, and with it the two answers below.
 * Neither has a default: a wrong one removes the stream of a file that is
 * still needed, and that file is lost.
 */
class StreamKeeper(
    private val store: StreamStore,
    /** Writes the records of the files, and reserves the `id`s of those that have none yet. */
    private val writer: RecordWriter<*>,
    /** True if the file with this `id` has a record that is not deleted. */
    private val isShown: suspend (id: String) -> Boolean,
    /** The `id` of every file whose record is not wiped, also of the deleted ones: their streams stay until the wipe. */
    private val notWiped: suspend () -> Collection<String>,
) {
    /**
     * Held while streams are removed. A backup holds it while it writes, and
     * so does whoever moves a stream in, so that no stream goes meanwhile.
     */
    val removals: Mutex = Mutex()

    /** The new files, by `id`. */
    private val held = MutableStateFlow(emptyMap<String, NewFile>())

    /** The `id` of a file being made, reserved until [written], [drop] or [release]. */
    fun reserve(): String = writer.reserveId()

    /** Ends the reservation of [id], whose making failed or came too late: nothing of it is kept. */
    fun release(id: String): Unit = writer.release(id)

    /** Keeps [file], whose stream is stored under its reserved `id`, as a new file. */
    fun keep(file: NewFile): Unit = held.update { it + (file.id to file) }

    /** True while a file is being made, or is a new one: a key is wrapped whose record does not exist yet. */
    fun hasNew(): Boolean = writer.reservedIds().isNotEmpty()

    /** The wrapped key of the new file [id], or null if it is none. */
    fun keyOfNew(id: String): ByteArray? = held.value[id]?.wrappedKey

    /** The bytes of all new files: their streams are on the phone, and their records are not. */
    fun newBytes(): Long = held.value.values.sumOf { it.size }

    /**
     * Waits until the file [id] is no new file: its record is written, or it
     * was dropped. For a form that comes back after Android stopped its
     * screen, while the Save of the earlier one may still write.
     */
    suspend fun awaitEndOfNew(id: String) {
        held.first { id !in it }
    }

    /** The records of [files] are written: they are new files no more. */
    fun written(files: Collection<NewFile>): Unit = forget(files)

    /**
     * Drops [files], new ones whose records nothing will write: their
     * streams go now, and their `id`s are given up. A stream that cannot be
     * removed goes at the next start ([removeUnneeded]).
     */
    suspend fun drop(files: Collection<NewFile>): Unit = withContext(NonCancellable) {
        if (files.isEmpty()) return@withContext
        removals.withLock { files.forEach { store.remove(it.id) } }
        forget(files)
    }

    private fun forget(files: Collection<NewFile>) {
        held.update { all -> all - files.map { it.id }.toSet() }
        files.forEach { writer.release(it.id) }
    }

    /**
     * Removes the stream of each file of [ids] that is deleted, or has no
     * record. It never throws: it follows a write that is done, which must
     * not be reported as failed. What stays goes at the next start.
     */
    suspend fun removeDeleted(ids: Collection<String>) {
        if (ids.isEmpty()) return
        removals.withLock {
            try {
                ids.forEach { id -> if (!isShown(id)) store.remove(id) }
            } catch (_: SQLException) {
                // The write before is done: the next start removes the streams that are left.
            }
        }
    }

    /**
     * Removes every stream and every thumbnail whose file is wiped or has no
     * record, and every part of a file that is not being made. The folders
     * are listed first, then the reserved `id`s are read, then the records: a
     * stream that appears after the list is not touched, and a new file whose
     * record is written between the two reads has it by the second. False if
     * one could not be removed, or a folder is there and cannot be listed.
     * Throws what the read of the records throws.
     */
    suspend fun removeUnneeded(): Boolean = removals.withLock {
        val listed = store.list() ?: return@withLock false
        val thumbnails = store.thumbnails.list()
        val reserved = writer.reservedIds()
        val keep = reserved + notWiped()
        val areStreamsGone = store.removeAllBut(listed, keep)
        thumbnails != null && store.thumbnails.removeAllBut(thumbnails, keep) && areStreamsGone
    }
}
