package app.shkriuss.feature.repairs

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
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.RepairsDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The photos as the files that `core/photos` knows, and the end of their
 * streams (docs/apps/repairs/spec.md, "Deleting and the wipe" and "Stopped
 * between two writes"). [RepairsRepository] writes the records.
 *
 * The database is the truth: a stream is there before its record, and goes
 * after its record is wiped. A **new photo** of the open form has a stream
 * and no record. Until a Save writes the record or the form drops the
 * photo, its `id` stays reserved in [writer], so that no sweep takes the
 * stream, and its key is only here, in memory.
 */
class PhotoFiles internal constructor(
    private val database: RepairsDatabase,
    private val writer: RecordWriter<PhotoEntity>,
    override val store: StreamStore,
    private val writeAhead: WriteAheadFile,
) : FileRecords {
    private val photos = database.photos()

    /** The new photos by their `id`. */
    private val new = MutableStateFlow(emptyMap<String, NewFile>())

    /** Held while streams go. A backup will hold it while it reads them. */
    private val removal = Mutex()

    override suspend fun wrappedKeyOf(id: String): ByteArray? {
        val stored = photos.find(id) ?: return new.value[id]?.wrappedKey
        return stored.wrappedKey.takeUnless { stored.record.isDeleted }
    }

    /** Every photo that is not deleted and whose entry is stored. A photo whose entry is not here is in no backup. */
    override suspend fun filesOfABackup(): List<FileSize> = photos.ofStoredEntries().map { FileSize(it.id, it.size) }

    override fun reserveFileId(): String = writer.reserveId()

    override fun releaseFileId(id: String): Unit = writer.release(id)

    override fun keepNewFile(file: NewFile): Unit = new.update { it + (file.id to file) }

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
            val goesOn = mayGoOn()
            if (goesOn) {
                writer.sealFileKeyAgain(id) { photo ->
                    val key = photo.wrappedKey
                    if (key.isEmpty() || !needsNewSeal(key)) null else photo.copy(wrappedKey = sealAgain(id, key))
                }
            }
            goesOn
        }
    }

    override suspend fun flushWrites(): Boolean = writeAhead.tryCheckpoint()

    /** A Save wrote the records of [written]. */
    internal fun recordsWritten(written: List<NewFile>) = forget(written)

    /** Waits while [id] is a new photo, whose record a Save may still write. */
    internal suspend fun awaitWritten(id: String) {
        new.first { id !in it }
    }

    /** No Save will write the records of [dropped]: their streams go now. One that cannot be removed goes at the next start. */
    suspend fun drop(dropped: List<NewFile>) {
        if (dropped.isEmpty()) return
        withContext(NonCancellable) {
            removal.withLock { dropped.forEach { store.remove(it.id) } }
            forget(dropped)
        }
    }

    private fun forget(files: List<NewFile>) {
        val gone = files.map { it.id }.toSet()
        new.update { it - gone }
        gone.forEach(writer::release)
    }

    /** Removes the stream of each photo of [ids] that is deleted. The write before it is done, so this never throws: what is left goes at the next start. */
    internal suspend fun removeStreams(ids: List<String>) {
        if (ids.isEmpty()) return
        removal.withLock {
            try {
                ids.filter { photos.find(it)?.record?.isDeleted != false }.forEach(store::remove)
            } catch (_: SQLException) {
                // The next start removes them.
            }
        }
    }

    /**
     * Removes every stream and part that no photo needs. The order keeps one
     * that is being made: first the folder is listed, then the reserved
     * `id`s are read, then the records. A stream that comes after the list is
     * not looked at, and one that a Save turns into a stored photo after the
     * second read has its record in the third. False if something could not
     * be removed.
     */
    internal suspend fun removeUnneeded(): Boolean = removal.withLock {
        val listed = store.list() ?: return@withLock false
        val reserved = writer.reservedIds()
        store.removeAllBut(listed, keep = reserved + photos.notWiped())
    }
}
