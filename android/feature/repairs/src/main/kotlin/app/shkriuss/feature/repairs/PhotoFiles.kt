package app.shkriuss.feature.repairs

import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.files.FileRecords
import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StoredFileKey
import app.shkriuss.core.photos.files.StreamKeeper
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.RepairsDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * The photos as the files that `core/photos` knows, and the end of their
 * streams (docs/apps/repairs/spec.md, "Deleting and the wipe" and "Stopped
 * between two writes"). [RepairsRepository] writes the records.
 *
 * The database is the truth: a stream is there before its record, and goes
 * after its record is wiped. A **new photo** of the open form has a stream
 * and no record. Until a Save writes the record or the form drops the
 * photo, [StreamKeeper] keeps its `id` reserved, so that no sweep takes the
 * stream, and holds its key, in memory only.
 */
class PhotoFiles internal constructor(
    private val database: RepairsDatabase,
    private val writer: RecordWriter<PhotoEntity>,
    override val store: StreamStore,
    private val writeAhead: WriteAheadFile,
) : FileRecords {
    private val photos = database.photos()

    /** Holds the new photos, and removes the streams that no photo needs. */
    private val keeper = StreamKeeper(store, writer, isShown = { photos.find(it)?.record?.isDeleted == false }, notWiped = { photos.notWiped() })

    /**
     * Held while streams are removed. A backup holds it while it writes, and
     * a restore while it moves streams in, so that none goes meanwhile.
     */
    internal val removals: Mutex get() = keeper.removals

    override suspend fun wrappedKeyOf(id: String): ByteArray? {
        val stored = photos.find(id) ?: return keeper.keyOfNew(id)
        return stored.wrappedKey.takeUnless { stored.record.isDeleted }
    }

    /** Every photo that is not deleted and whose entry is stored. A photo whose entry is not here is in no backup. */
    override suspend fun filesOfABackup(): List<FileSize> = photos.ofStoredEntries().map { FileSize(it.id, it.size) }

    override fun reserveFileId(): String = keeper.reserve()

    override fun releaseFileId(id: String): Unit = keeper.release(id)

    override fun keepNewFile(file: NewFile): Unit = keeper.keep(file)

    override fun hasNewFiles(): Boolean = keeper.hasNew()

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
    internal fun recordsWritten(written: List<NewFile>) = keeper.written(written)

    /** Waits while [id] is a new photo, whose record a Save may still write. */
    internal suspend fun awaitWritten(id: String) = keeper.awaitEndOfNew(id)

    /** No Save will write the records of [dropped]: their streams go now. One that cannot be removed goes at the next start. */
    suspend fun drop(dropped: List<NewFile>) = keeper.drop(dropped)

    /** Removes the stream of each photo of [ids] that is deleted. The write before it is done, so this never throws: what is left goes at the next start. */
    internal suspend fun removeStreams(ids: List<String>) = keeper.removeDeleted(ids)

    /** Removes every stream and part that no photo needs. False if something could not be removed. */
    internal suspend fun removeUnneeded(): Boolean = keeper.removeUnneeded()
}
