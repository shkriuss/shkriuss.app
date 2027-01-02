package app.shkriuss.feature.meals

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.KeptFile
import app.shkriuss.core.sync.StreamRoom
import app.shkriuss.core.sync.SyncFiles
import app.shkriuss.core.sync.mayBeStored
import app.shkriuss.feature.meals.data.MealsDatabase
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * What Meals answers sync about its photos (docs/apps/meals/spec.md,
 * "Sync", as Notes' files): the stream of every photo that is not deleted
 * goes and comes byte for byte as it is stored.
 *
 * A stream moves in, and goes, only under the lock that Meals' own writes
 * of streams take ([repository]). [fileKeysPending] says while the move
 * of the file keys is pending: every photo's record then waits.
 * [sealAgain] runs that move, after a new recovery key.
 */
class MealsSyncFiles(
    private val database: MealsDatabase,
    private val repository: MealsRepository,
    private val fileKeysPending: () -> Boolean,
    private val sealAgain: suspend () -> Unit,
    /** Where sync writes the bytes of a fetch, one file per photo's `id`, before they move in. */
    fetchFolder: File,
    /** The most bytes of photos that sync fills this phone with: Meals' 2 GB. Tests give less. */
    mostStreamBytes: Long = MealLimits.MOST_ALL_PHOTO_BYTES,
) : SyncFiles {
    private val store = repository.store

    /**
     * What the photos here, and those on their way, leave of Meals' 2 GB.
     * The new photos of an open form count too: their streams are on the
     * phone, and their records not yet.
     */
    private val room = StreamRoom(
        mostStreamBytes,
        fetchFolder,
        recordsState = { database.photos().lastChangeNumber() },
        streamsState = store::changeCount,
        keptFiles = { database.photos().keptSizes().map { KeptFile(it.id, it.size) } },
        isHere = store::isWhole,
        bytesWithoutARecord = repository::newPhotoBytes,
    )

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
        RecordIds.allows(fileId) && store.stream(fileId).let { it.isFile && it.length() == length }

    // The restore is asked first: when it no longer names the stream, the move has ended, and the look sees what it left.
    override fun mayHaveStream(fileId: String, length: Long): Boolean =
        RecordIds.allows(fileId) && (fileId in store.movingIn || mayBeStored(store.stream(fileId), length))

    override fun isMovingIn(fileId: String): Boolean = fileId in store.movingIn

    override fun openStream(fileId: String): InputStream = FileInputStream(store.stream(fileId))

    override suspend fun moveStreamIn(fileId: String, fetched: File): Boolean = repository.moveFetchedStreamIn(fileId, fetched)

    override suspend fun replaceStream(fileId: String, fetched: File, isTheDamagedOne: () -> Boolean): Boolean =
        repository.moveFetchedStreamIn(fileId, fetched, isTheDamagedOne)

    override suspend fun removeStream(fileId: String) = repository.removeStreamOfDeleted(fileId)

    /**
     * Only the stream of a photo whose meal is here and not deleted is
     * fetched: a photo shows nowhere else (spec, "Sync", point 3). The meal
     * is sent before its photo, so a photo usually finds it here. And only
     * while the photos whose stream is here, or is being fetched, shown or
     * not, and the new photos of an open form, with this one, stay within
     * Meals' 2 GB (point 4): so a server that hands out old meals and
     * photos cannot fill the phone, in one run or in many, nor with fetches
     * it never ends. A fetch counts its photo's whole size from its first
     * byte. A photo past that shows "Not on this phone" until photos are
     * removed.
     */
    override suspend fun wantsStream(fileId: String): Boolean {
        val photo = database.photos().find(fileId) ?: return false
        if (database.meals().find(photo.mealId)?.record?.isDeleted != false) return false
        return room.has(fileId, photo.size)
    }

    /** Seals the file keys again under the new recovery key: the move of the file keys. */
    override suspend fun sealFileKeysAgain() = sealAgain()
}
