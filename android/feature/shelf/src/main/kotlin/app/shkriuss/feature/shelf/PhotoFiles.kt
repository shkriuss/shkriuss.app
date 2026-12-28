package app.shkriuss.feature.shelf

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.files.FileRecords
import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StoredFileKey
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.ShelfDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What Shelf answers `core/photos` about the files of its photos, and which
 * streams may go (docs/apps/shelf/spec.md, "Photos", "Deleting and the
 * wipe" and "Stopped between two writes"). [ShelfRepository] writes the
 * records.
 *
 * The database is the truth. A stream is written before its record and
 * removed after its record is wiped. The **new photos** of the open form
 * have a stream and no record yet: their `id`s stay reserved in [writer],
 * so that no sweep removes their streams, and their keys stay here in
 * memory until a Save writes them or the form drops them.
 */
class PhotoFiles internal constructor(
    private val database: ShelfDatabase,
    private val writer: RecordWriter<PhotoEntity>,
    override val store: StreamStore,
    private val writeAhead: WriteAheadFile,
) : FileRecords {
    private val photos = database.photos()

    /** The new photos, by `id`. */
    private val held = MutableStateFlow(emptyMap<String, NewFile>())

    /** Held while streams are removed, so that none goes that is looked at. A backup, once there is one, holds it while it writes. */
    private val removals = Mutex()

    override suspend fun wrappedKeyOf(id: String): ByteArray? =
        photos.find(id)?.takeUnless { it.record.isDeleted }?.wrappedKey ?: held.value[id]?.wrappedKey

    /** Every photo that is not deleted and whose item is stored. */
    override suspend fun filesOfABackup(): List<FileSize> = photos.sizesOfStoredItems().map { FileSize(it.id, it.size) }

    override fun reserveFileId(): String = writer.reserveId()

    override fun releaseFileId(id: String): Unit = writer.release(id)

    override fun keepNewFile(file: NewFile): Unit = held.update { it + (file.id to file) }

    override fun hasNewFiles(): Boolean = writer.reservedIds().isNotEmpty()

    override suspend fun fileKeysAfter(afterId: String, limit: Int): List<StoredFileKey> =
        photos.keysAfter(afterId, limit).map { StoredFileKey(it.id, it.wrappedKey) }

    override suspend fun sealAgain(
        id: String,
        mayGoOn: suspend () -> Boolean,
        needsNewSeal: (ByteArray) -> Boolean,
        sealAgain: (String, ByteArray) -> ByteArray,
    ): Boolean = withContext(NonCancellable) {
        database.withWriteTransaction<Boolean> {
            if (!mayGoOn()) return@withWriteTransaction false
            writer.sealFileKeyAgain(id) { photo ->
                photo.wrappedKey.takeIf { it.isNotEmpty() && needsNewSeal(it) }?.let { photo.copy(wrappedKey = sealAgain(id, it)) }
            }
            true
        }
    }

    override suspend fun flushWrites(): Boolean = writeAhead.tryCheckpoint()

    /** The records of [saved] are written: they are new photos no more. */
    internal fun recordsWritten(saved: List<NewFile>) = forget(saved)

    /** Waits until the photo [id] is no new photo: a Save wrote its record, or it was dropped. */
    internal suspend fun awaitEndOf(id: String) {
        held.first { id !in it }
    }

    /** Drops [dropped], new photos that no Save will write: their streams go at once. One that cannot be removed goes at the next start. */
    suspend fun drop(dropped: List<NewFile>) {
        if (dropped.isEmpty()) return
        withContext(NonCancellable) { removals.withLock { dropped.forEach { store.remove(it.id) } } }
        forget(dropped)
    }

    private fun forget(files: List<NewFile>) {
        held.update { all -> all - files.map { it.id }.toSet() }
        files.forEach { writer.release(it.id) }
    }

    /**
     * Removes the stream of each photo of [ids] that is deleted. It follows
     * a write that is done, so it never throws: what stays goes at the next
     * start.
     */
    internal suspend fun removeStreamsOf(ids: List<String>) {
        if (ids.isEmpty()) return
        removals.withLock {
            try {
                ids.forEach { id -> if (photos.find(id)?.record?.isDeleted != false) store.remove(id) }
            } catch (_: SQLException) {
                // The next start removes them.
            }
        }
    }

    /**
     * Removes every stream that no unwiped photo names and that is not of a
     * new photo, and every part that is not written now. The folder is
     * listed first, then the reserved `id`s are read, and the records last:
     * a stream that appears after the list is not touched, and a Save that
     * ends between the last two has its records by then. False if something
     * could not be removed.
     */
    internal suspend fun removeUnneeded(): Boolean = removals.withLock {
        val listed = store.list() ?: return@withLock false
        val new = writer.reservedIds()
        store.removeAllBut(listed, keep = new + photos.unwipedIds())
    }
}
