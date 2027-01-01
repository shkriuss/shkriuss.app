package app.shkriuss.feature.photos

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
import app.shkriuss.feature.photos.data.PhotoEntity
import app.shkriuss.feature.photos.data.PhotosDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * What Photos answers `core/photos` about the streams of its photos, and
 * which of them may go (docs/apps/photos/spec.md, "The trash" and "Stopped
 * between two writes"). [PhotosRepository] writes the records.
 *
 * The database is the truth. A stream is written before its record and
 * removed after its record is wiped. A photo that is being added has a
 * stream and no record yet: its `id` stays reserved in [writer], so that no
 * sweep removes its stream, and its key stays here in memory until the
 * record is written or the photo is dropped.
 */
class PhotoFiles internal constructor(
    private val database: PhotosDatabase,
    private val writer: RecordWriter<PhotoEntity>,
    override val store: StreamStore,
    private val writeAhead: WriteAheadFile,
) : FileRecords {
    private val photos = database.photos()

    private val keeper = StreamKeeper(store, writer, isShown = { photos.isHere(it) }, notWiped = { photos.unwipedIds() })

    override suspend fun wrappedKeyOf(id: String): ByteArray? =
        photos.find(id)?.takeUnless { it.record.isDeleted }?.wrappedKey ?: keeper.keyOfNew(id)

    /** Every photo that is not deleted, also those in the trash. */
    override suspend fun filesOfABackup(): List<FileSize> = photos.sizes().map { FileSize(it.id, it.size) }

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

    /** The record of [file] is written: it is a new one no more. */
    internal fun recordWritten(file: NewFile) = keeper.written(listOf(file))

    /** Drops [file], whose record nothing will write: its stream goes now. */
    suspend fun drop(file: NewFile): Unit = keeper.drop(listOf(file))

    internal suspend fun removeStreamsOf(ids: List<String>) = keeper.removeDeleted(ids)

    internal suspend fun removeUnneeded(): Boolean = keeper.removeUnneeded()
}
