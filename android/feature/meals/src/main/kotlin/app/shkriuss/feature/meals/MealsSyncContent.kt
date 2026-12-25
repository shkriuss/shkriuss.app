package app.shkriuss.feature.meals

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SyncTaken
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.SyncChange
import app.shkriuss.core.sync.SyncContent
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.core.sync.mayBeStored
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.PhotoEntity
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.coroutines.cancellation.CancellationException

/**
 * Meals' records and streams for sync (docs/apps/meals/spec.md, "Sync",
 * as Notes' notes and files): every meal and every photo's record,
 * deleted ones too, as a backup holds them, in data version 1
 * ([MealsBackupCodec]), and the stream of every photo that is not
 * deleted, byte for byte as it is stored. Meals wipes (ADR 0042), so sync
 * sends a deleted record only in its wiped form. New photos of an open
 * form have no record, so they do not go.
 *
 * Every write of a record that came goes through `RecordWriter.takeFromSync`
 * of its table. When a page takes a meal that is deleted and wiped, or a
 * photo of such a meal, the photos of that meal that are older go with
 * the meal's time, in the page's transaction
 * (`MealsRepository.deletePhotosWithTheirMeal`, ADR 0046). After a page
 * that wiped a record here or deleted photos so, [afterPage] lets the
 * streams that no record needs go and checkpoints the write-ahead file, as
 * after every wipe.
 *
 * A stream moves in, and goes, only under the lock that Meals' own writes
 * of streams take ([repository]). [fileKeysPending] says while the move
 * of the file keys is pending: every photo's record then waits.
 * [sealAgain] runs that move, after a new recovery key. A deleted meal can
 * look wiped while its Undo is open, so [undoMayBringBack] keeps such a
 * meal from going, and its photos from going with it, until the Undo is
 * over. Sync makes its calls one at a time, so [take], [afterPage] and
 * [afterImport] never run together.
 */
class MealsSyncContent(
    private val database: MealsDatabase,
    private val repository: MealsRepository,
    clock: Clock,
    ids: IdSource,
    private val fileKeysPending: () -> Boolean,
    private val sealAgain: suspend () -> Unit,
    private val undoMayBringBack: (id: String) -> Boolean = { false },
    /** The most bytes of photos that sync fills this phone with: Meals' 2 GB. Tests give less. */
    private val mostStreamBytes: Long = MealLimits.MOST_ALL_PHOTO_BYTES,
    /** Where sync writes the bytes of a fetch, one file per photo's `id`, before they move in. None: no fetch is counted. */
    private val fetchFolder: File? = null,
) : SyncContent {
    // takeFromSync keeps the record fields it is given; the clock and the ID source are never used for it.
    private val meals = RecordWriter(database, database.meals(), clock, ids)
    private val photos = RecordWriter(database, database.photos(), clock, ids)
    private val store = repository.store

    /** The bytes of the photos whose stream is here or being fetched, as worked out last, and for which state. */
    @Volatile
    private var counted: StreamsHeld? = null

    /** True once a page wiped a record here, or deleted photos with their meal, until [afterPage] tidied. */
    @Volatile
    private var tidy = false

    override val dataVersion: Int = MealsBackupContent.DATA_VERSION

    override val wipes: Boolean = true

    override suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange> {
        // Each table gives its lowest change numbers; the lowest of the two lists together are the lowest of both.
        val changed = database.meals().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) } +
            database.photos().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) }
        return changed.sortedBy { it.changeNumber }.take(limit)
    }

    override suspend fun find(id: String): SyncRecord? =
        database.meals().find(id)?.let(::storedRecordOf) ?: database.photos().find(id)?.let(::syncRecordOf)

    /**
     * A record that came, read as a restore reads it: the same types, the
     * same lengths and the same limits, the wiped form included, and an ID
     * that is a version 4 UUID, because a photo's ID names its stream on
     * the phone. Meals has one data version, so a record of another one is
     * not valid. A photo may come before its meal: only a backup must hold
     * the meal of each photo.
     */
    override fun read(dataVersion: Int, entry: BackupRecord): SyncRecord? {
        if (dataVersion != MealsBackupContent.DATA_VERSION || !MealRules.isId(entry.fields.id)) return null
        return try {
            when (entry.type) {
                MealEntity.TABLE -> syncRecordOf(MealsBackupCodec.decodeMeal(entry))
                else -> syncRecordOf(MealsBackupCodec.decodePhoto(entry))
            }
        } catch (_: UnreadableBackupException) {
            null
        }
    }

    override suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        if (record.entry.type == MealEntity.TABLE) {
            val came = MealsBackupCodec.decodeMeal(record.entry)
            val result = meals.takeFromSync(came, { yields(storedRecordOf(it)) }) { stored, other -> tie(storedRecordOf(stored), syncRecordOf(other)) }
            if (result.answer == SyncTake.TAKEN && came.record.isDeleted) {
                // Its content is gone from this phone too: the write-ahead file still holds it until the checkpoint.
                tidy = true
                repository.deletePhotosWithTheirMeal(came.record.id)
            }
            return result
        }
        val came = MealsBackupCodec.decodePhoto(record.entry)
        val result = photos.takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }
        if (result.answer == SyncTake.TAKEN) {
            // A photo that came for a meal deleted and wiped here goes with the meal's time, if it is older. Not while an Undo
            // may bring the meal back: its wipe at the end of the Undo, or the next sweep, does it then.
            if (came.record.isDeleted) {
                tidy = true
            } else if (!undoMayBringBack(came.mealId) && repository.deletePhotosWithTheirMeal(came.mealId).isNotEmpty()) {
                tidy = true
            }
        }
        return result
    }

    /**
     * True while a file key is sealed by the random key of this phone: the
     * move of the file keys is pending. If the keys cannot be read now, it
     * is true too, so that no photo's record goes before its key opens
     * elsewhere.
     */
    override fun fileKeysOnlyOnThisPhone(): Boolean = try {
        fileKeysPending()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        true
    }

    override fun hasStream(fileId: String, length: Long): Boolean =
        MealRules.isId(fileId) && store.stream(fileId).let { it.isFile && it.length() == length }

    // The restore is asked first: when it no longer names the stream, the move has ended, and the look sees what it left.
    override fun mayHaveStream(fileId: String, length: Long): Boolean =
        MealRules.isId(fileId) && (fileId in store.movingIn || mayBeStored(store.stream(fileId), length))

    override fun openStream(fileId: String): InputStream = FileInputStream(store.stream(fileId))

    override suspend fun moveStreamIn(fileId: String, fetched: File): Boolean = repository.moveFetchedStreamIn(fileId, fetched)

    override suspend fun removeStream(fileId: String) = repository.removeStreamOfDeleted(fileId)

    /**
     * Only the stream of a photo whose meal is here and not deleted is
     * fetched: a photo shows nowhere else (spec, "Sync", point 3). The meal
     * is sent before its photo, so a photo usually finds it here. And only
     * while the photos whose stream is here, or is being fetched, shown or
     * not, and the new photos of an open form, with this one, stay within
     * Meals' 2 GB (point 4): so a server
     * that hands out old meals and photos cannot fill the phone, in one run
     * or in many, nor with fetches it never ends. A fetch counts its
     * photo's whole size from its first byte. A photo past that shows "Not
     * on this phone" until photos are removed.
     */
    override suspend fun wantsStream(fileId: String): Boolean {
        val photo = database.photos().find(fileId) ?: return false
        if (database.meals().find(photo.mealId)?.record?.isDeleted != false) return false
        val fetching = fetchesNow()
        // Once held, as while its fetch goes on, or damaged but as long as it should be, it is counted already: not twice.
        val own = if (isHeld(fileId, photo.size, fetching)) photo.size else 0L
        return bytesHeld(fetching) + repository.newPhotoBytes() - own + photo.size <= mostStreamBytes
    }

    /** The `id` of each photo whose bytes sync is fetching now, by the names in [fetchFolder]. */
    private fun fetchesNow(): Set<String> = fetchFolder?.list()?.toSortedSet().orEmpty()

    /**
     * The bytes of the photos whose stream is on the phone, or is being
     * fetched ([fetching]): every photo that is not wiped, also one that
     * shows nowhere, as a photo of a deleted meal, whose stream Meals
     * keeps. Sync asks for every stream of a look, so it is worked out once
     * for each state of the database, of the folder of streams and of the
     * fetches, not once a photo.
     */
    private suspend fun bytesHeld(fetching: Set<String>): Long {
        val state = Triple(database.photos().lastChangeNumber(), store.changeCount, fetching)
        counted?.takeIf { it.state == state }?.let { return it.bytes }
        val bytes = database.photos().keptSizes().sumOf { if (isHeld(it.id, it.size, fetching)) it.size else 0L }
        counted = StreamsHeld(state, bytes)
        return bytes
    }

    /** True if the photo [id] of [size] bytes takes room on the phone: a stream of its length is here, or it is being fetched. */
    private fun isHeld(id: String, size: Long, fetching: Set<String>): Boolean = id in fetching || store.isWhole(id, size)

    /** [bytes] of kept photos whose stream is here or being fetched, worked out in [state]: the change number, the store's changes and the fetches. */
    private class StreamsHeld(val state: Triple<Long, Long, Set<String>>, val bytes: Long)

    /**
     * After a page is written: if it wiped a record here, or deleted
     * photos with their meal, the streams that no record needs go, and the
     * write-ahead file is checkpointed. It never throws, as
     * [SyncContent.afterPage] asks: what it leaves undone, the next page or
     * the next sweep does.
     */
    override suspend fun afterPage() {
        if (!tidy) return
        try {
            tidy = false
            if (!repository.tidyAfterSync()) tidy = true
        } catch (cancelled: CancellationException) {
            tidy = true
            throw cancelled
        } catch (_: Exception) {
            tidy = true
        }
    }

    /** After the last page: what [afterPage] left undone. Meals sets no alarm. */
    override suspend fun afterImport() = afterPage()

    /** Seals the file keys again under the new recovery key: the move of the file keys. */
    override suspend fun sealFileKeysAgain() = sealAgain()

    /** The stored meal [row]. Deleted, and with an Undo that may still bring it back, it is not wiped yet, though it may look so: it waits. */
    private fun storedRecordOf(row: MealEntity): SyncRecord = syncRecordOf(row, mayBeWiped = !undoMayBringBack(row.record.id))

    /** A meal as its content says. The Undo of this phone says nothing of a version that came: that one may be wiped. */
    private fun syncRecordOf(row: MealEntity, mayBeWiped: Boolean = true): SyncRecord = SyncRecord(
        MealsBackupCodec.encode(row),
        wiped = mayBeWiped && row.record.isDeleted && MealRules.isWiped(row),
        changeNumber = row.changeNumber,
    )

    private fun syncRecordOf(row: PhotoEntity): SyncRecord {
        val wiped = row.record.isDeleted && MealRules.isWiped(row)
        return SyncRecord(
            MealsBackupCodec.encode(row),
            isFile = true,
            streamLength = if (wiped) null else StreamLength.of(row.size),
            wrappedKeyId = keyIdOf(row.wrappedKey),
            wiped = wiped,
            changeNumber = row.changeNumber,
        )
    }

    private companion object {
        /** Where the key ID is in a wrapped file key: after its five header bytes and Tink's byte `01`. */
        const val KEY_ID_OFFSET = 6

        /** The key ID that the wrapped key [key] names in its bytes 6 to 9, or null for a wiped one. */
        fun keyIdOf(key: ByteArray): KeyId? =
            if (key.size < KEY_ID_OFFSET + Int.SIZE_BYTES) null else KeyId(ByteBuffer.wrap(key, KEY_ID_OFFSET, Int.SIZE_BYTES).int)
    }
}
