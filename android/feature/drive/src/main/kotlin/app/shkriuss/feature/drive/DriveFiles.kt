package app.shkriuss.feature.drive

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
import app.shkriuss.feature.drive.data.DriveDatabase
import app.shkriuss.feature.drive.data.FileEntity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * What Drive answers `core/photos` about its files, and which streams may
 * go (docs/apps/drive/spec.md, "The trash" and "Stopped between two
 * writes"). [DriveRepository] writes the records.
 *
 * The database is the truth. A stream is written before its record and
 * removed after its record is wiped. A file that is being added has a
 * stream and no record yet: its `id` stays reserved in [writer], so that no
 * sweep removes its stream, and its key stays here in memory until the
 * record is written or the file is dropped.
 */
class DriveFiles internal constructor(
    private val database: DriveDatabase,
    private val writer: RecordWriter<FileEntity>,
    override val store: StreamStore,
    private val writeAhead: WriteAheadFile,
) : FileRecords {
    private val files = database.files()

    private val keeper = StreamKeeper(store, writer, isShown = { files.find(it)?.record?.isDeleted == false }, notWiped = { files.unwipedIds() })

    override suspend fun wrappedKeyOf(id: String): ByteArray? =
        files.find(id)?.takeUnless { it.record.isDeleted }?.wrappedKey ?: keeper.keyOfNew(id)

    /** Every file that is not deleted, also those in the trash. */
    override suspend fun filesOfABackup(): List<FileSize> = files.sizes().map { FileSize(it.id, it.size) }

    override fun reserveFileId(): String = keeper.reserve()

    override fun releaseFileId(id: String): Unit = keeper.release(id)

    override fun keepNewFile(file: NewFile): Unit = keeper.keep(file)

    override fun hasNewFiles(): Boolean = keeper.hasNew()

    override suspend fun fileKeysAfter(afterId: String, limit: Int): List<StoredFileKey> =
        files.keysAfter(afterId, limit).map { StoredFileKey(it.id, it.wrappedKey) }

    override suspend fun sealAgain(
        id: String,
        mayGoOn: suspend () -> Boolean,
        needsNewSeal: (ByteArray) -> Boolean,
        sealAgain: (String, ByteArray) -> ByteArray,
    ): Boolean = withContext(NonCancellable) {
        database.withWriteTransaction<Boolean> {
            if (!mayGoOn()) return@withWriteTransaction false
            writer.sealFileKeyAgain(id) { file ->
                file.wrappedKey.takeIf { it.isNotEmpty() && needsNewSeal(it) }?.let { file.copy(wrappedKey = sealAgain(id, it)) }
            }
            true
        }
    }

    override suspend fun flushWrites(): Boolean = writeAhead.tryCheckpoint()

    /** The record of [file] is written: it is a new file no more. */
    internal fun recordWritten(file: NewFile) = keeper.written(listOf(file))

    /** Drops [file], whose record nothing will write: its stream goes now. */
    suspend fun drop(file: NewFile): Unit = keeper.drop(listOf(file))

    internal suspend fun removeStreamsOf(ids: List<String>) = keeper.removeDeleted(ids)

    internal suspend fun removeUnneeded(): Boolean = keeper.removeUnneeded()
}
