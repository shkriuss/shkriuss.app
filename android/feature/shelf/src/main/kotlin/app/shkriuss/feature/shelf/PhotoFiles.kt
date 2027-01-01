package app.shkriuss.feature.shelf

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
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.ShelfDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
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

    private val keeper = StreamKeeper(store, writer, isShown = { photos.find(it)?.record?.isDeleted == false }, notWiped = { photos.unwipedIds() })

    /** Held while streams are removed: by whoever moves one in, and by a backup while it reads them. */
    internal val removals: Mutex get() = keeper.removals

    override suspend fun wrappedKeyOf(id: String): ByteArray? =
        photos.find(id)?.takeUnless { it.record.isDeleted }?.wrappedKey ?: keeper.keyOfNew(id)

    /** Every photo that is not deleted and whose item is stored. */
    override suspend fun filesOfABackup(): List<FileSize> = photos.sizesOfStoredItems().map { FileSize(it.id, it.size) }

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
            if (!mayGoOn()) return@withWriteTransaction false
            writer.sealFileKeyAgain(id) { photo ->
                photo.wrappedKey.takeIf { it.isNotEmpty() && needsNewSeal(it) }?.let { photo.copy(wrappedKey = sealAgain(id, it)) }
            }
            true
        }
    }

    override suspend fun flushWrites(): Boolean = writeAhead.tryCheckpoint()

    /** The records of [saved] are written: they are new photos no more. */
    internal fun recordsWritten(saved: List<NewFile>) = keeper.written(saved)

    /** Waits until the photo [id] is no new photo: a Save wrote its record, or it was dropped. */
    internal suspend fun awaitEndOf(id: String) = keeper.awaitEndOfNew(id)

    /** Drops [dropped], new photos that no Save will write. */
    suspend fun drop(dropped: List<NewFile>) = keeper.drop(dropped)

    internal suspend fun removeStreamsOf(ids: List<String>) = keeper.removeDeleted(ids)

    internal suspend fun removeUnneeded(): Boolean = keeper.removeUnneeded()
}
