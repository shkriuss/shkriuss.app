package app.shkriuss.feature.meals

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.PhotoEntity
import app.shkriuss.feature.meals.data.PhotoOfWipedMeal
import app.shkriuss.feature.meals.data.PhotoTotals
import app.shkriuss.feature.meals.data.checkpoint
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What **Undo** acts on: the meal of one "Meal deleted" snackbar and its
 * photos, each with the change number that **Delete** gave it
 * (docs/apps/meals/spec.md, "A press twice or late", Undo). A record
 * changed since then has another change number and stays as it is. When
 * the Undo ends, pressed or not, the records that are still deleted are
 * wiped ([MealsRepository.wipe]).
 */
class Undo internal constructor(
    /** The meal it deleted. */
    internal val meal: UndoStep,
    /** The photos it deleted with the meal. */
    internal val photos: List<UndoStep>,
) {
    /** The `id` of every record of the action. The sweep and the move of the file keys leave them alone while the Undo is open. */
    val ids: Set<String>
        get() = buildSet {
            add(meal.id)
            photos.forEach { add(it.id) }
        }
}

/** One record that [Undo] acts on, with the change number the action's write gave it. */
internal data class UndoStep(val id: String, val changeNumber: Long)

/**
 * A photo made in the open form and not saved yet (docs/apps/meals/spec.md,
 * "Words used on this page"): its stream is stored under its reserved
 * [id], and its record is written by the form's Save. Its wrapped key
 * stays here, in memory, until then.
 */
class NewPhoto internal constructor(
    /** The reserved `id` of its record, which also names its stream. */
    val id: String,
    /** The JPEG's length in bytes, before encryption. */
    val size: Long,
    /** Its file key, wrapped. Only `core/crypto` opens it. */
    internal val wrappedKey: ByteArray,
)

/** A new meal, as its form's Save writes it (docs/apps/meals/spec.md, "The meal form"). */
data class NewMeal(
    /** Its kind. */
    val kind: MealKind,
    /** What you ate, as stored. */
    val name: String,
    /** Its day and time. */
    val dayTime: DayTime,
    /** Its note, as stored. */
    val note: String,
    /** Its photos, in the order they were made. */
    val photos: List<NewPhoto> = emptyList(),
    /** Its `id`, if [MealsRepository.reserveMealId] handed one out for it. Null: it gets a new one. */
    val id: String? = null,
)

/**
 * What a Save of an edited meal changes (docs/apps/meals/spec.md, "The
 * meal form", rule 4): each field that changed, or null; the new photos,
 * in the order they were made; and the photos removed in the form.
 */
data class MealChanges(
    /** The new kind, or null. */
    val kind: MealKind? = null,
    /** The new name, as stored, or null. */
    val name: String? = null,
    /** The new day and time, which change as one, or null. */
    val dayTime: DayTime? = null,
    /** The new note, as stored, or null. */
    val note: String? = null,
    /** The photos made in the form, in the order they were made. */
    val newPhotos: List<NewPhoto> = emptyList(),
    /** The `id`s of the photos removed in the form. */
    val removedPhotoIds: Set<String> = emptySet(),
) {
    /** True if the Save changes nothing. */
    val isEmpty: Boolean
        get() = kind == null && name == null && dayTime == null && note == null && newPhotos.isEmpty() && removedPhotoIds.isEmpty()
}

/** What a Save of an edited meal did. */
enum class Saved {
    /** It wrote the change. */
    WRITTEN,

    /** Nothing changed: nothing was written. */
    NOTHING,

    /** The meal is deleted, or not stored: nothing was written. */
    GONE,
}

/**
 * The meals and the records of their photos, and the folder of their
 * streams. Every write goes through a `RecordWriter`, so it is stamped,
 * gets a change number and never removes a row
 * (docs/architecture/data.md). Every read that shows records leaves
 * deleted ones out. Each action is one transaction
 * (docs/apps/meals/spec.md, "Stopped between two writes").
 *
 * Meals writes to the database and to the folder of streams ([store]).
 * The database is the truth: a stream is written before its record and
 * removed after its record is wiped.
 *
 * The new photos of the open form are held here ([keepNewPhoto]): their
 * `id`s stay reserved, so the sweep keeps their streams, and their keys
 * stay in memory until a Save writes their records or the form drops
 * them ([dropNewPhotos]).
 *
 * Once a write has begun, it runs to its end, also when its caller is
 * cancelled. A write the database refuses throws its
 * `android.database.SQLException`, and nothing of the action is written
 * (spec, "A write fails").
 *
 * After each write of Meals' own that wrote, outside its transaction, it
 * calls [changed], so that the Sync app is poked (spec, "Sync", point 7).
 * What sync takes comes in past this class, and pokes nothing.
 */
class MealsRepository(
    private val database: MealsDatabase,
    clock: Clock,
    ids: IdSource,
    /** The streams of the photos and the capture file. */
    val store: PhotoStore,
    /** Where a checkpoint that could not finish is tried again, so that no caller waits for it. None: it waits for the next wipe or start. */
    private val background: CoroutineScope? = null,
    private val checkpoint: suspend () -> Boolean = { database.checkpoint() },
    private val wait: suspend (Long) -> Unit = { delay(it) },
    /** Called after each write of Meals' own that wrote, outside its transaction. */
    private val changed: () -> Unit = {},
    /** Called with a photo's `id` once sync moved in its stream: what found the stream before damaged looks at it again. */
    private val streamMovedIn: (photoId: String) -> Unit = {},
) {
    private val meals = database.meals()
    private val photos = database.photos()
    private val mealWriter = RecordWriter(database, meals, clock, ids)
    private val photoWriter = RecordWriter(database, photos, clock, ids)

    /** The new photos of the open form, by `id`, until a Save writes them or the form drops them. */
    private val held = ConcurrentHashMap<String, NewPhoto>()

    /**
     * Held while streams are removed, and by a backup while it writes, so
     * that no stream is removed while a backup is written.
     */
    val streams: Mutex = Mutex()

    /**
     * The failure of Room to start to watch a table, once it happened. Room
     * does not repeat that start: it takes the table for watched from then
     * on, and no write shows on a screen until Android stops Meals.
     */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] answers, at once and again after each write of one of
     * [tables]. A read that fails gives its failure and is tried again
     * until it works ([readEach]), so "Could not open your meals." goes by
     * itself.
     *
     * One read, whose answer is not used, comes before Room starts to watch
     * the tables: a database that cannot be read does not get that far. If
     * that start fails all the same, every screen gives its failure from
     * then on ([startedAgain]), also one that opens later.
     */
    private fun <T> reads(vararg tables: String, read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(*tables)
            .readEach { read() }
            .startedAgain(cannotWatch) { read() }

    /**
     * The shown meals of [day], in the order of the day, each with its
     * shown photos in photo order, read again after each write of a meal
     * or a photo, in one read transaction: a Save, a restore or what sync
     * brings is seen whole. A read that fails gives its failure ([reads]).
     */
    fun day(day: LocalDate): Flow<Result<List<MealRow>>> {
        val stored = MealDays.of(day)
        return reads(MealEntity.TABLE, PhotoEntity.TABLE) {
            database.withReadTransaction {
                val byMeal = photos.shownOn(stored).map(::photoOf).groupBy { it.mealId }
                meals.shownOn(stored).map(::mealOf).sortedWith(MealOrder.MEALS).map { meal ->
                    MealRow(meal, byMeal[meal.id].orEmpty().sortedWith(MealOrder.PHOTOS))
                }
            }
        }
    }

    /**
     * The rows of History: each day with a shown meal, newest first, read
     * again after each write of a meal or a photo. A read that fails gives
     * its failure ([reads]).
     */
    fun history(): Flow<Result<List<DaySummary>>> = reads(MealEntity.TABLE, PhotoEntity.TABLE) {
        database.withReadTransaction {
            val photoCounts = photos.shownCountsByDay().associate { it.day to it.count }
            meals.shownCountsByDay()
                .sortedByDescending { it.day }
                .map { DaySummary(MealDays.dateOf(it.day), it.count, photoCounts[it.day] ?: 0) }
        }
    }

    /** The first photo of the first meal of [day] that has one, or null: the image of its row in History. */
    suspend fun firstPhotoOn(day: LocalDate): Photo? = photos.firstOn(MealDays.of(day))?.let(::photoOf)

    /**
     * The meal [id], read again after each write of a meal. Null while it
     * is deleted or not stored: a form open on it closes. A read that
     * fails gives its failure ([reads]).
     */
    fun meal(id: String): Flow<Result<Meal?>> = reads(MealEntity.TABLE) { findMeal(id) }

    /**
     * The shown photos of the meal [id], in photo order, read again after
     * each write of a photo. A read that fails gives its failure ([reads]).
     */
    fun photosOf(id: String): Flow<Result<List<Photo>>> =
        reads(PhotoEntity.TABLE) { photos.shownRowsOf(id).map(::photoOf).sortedWith(MealOrder.PHOTOS) }

    /**
     * How many photos are shown, and their bytes, read again after each
     * write of a meal or a photo: the line of Settings. A read that fails
     * gives its failure ([reads]).
     */
    fun totals(): Flow<Result<PhotoTotals>> = reads(MealEntity.TABLE, PhotoEntity.TABLE) { photos.shownTotals() }

    /** The meal [id], or null if it is not stored or is deleted. */
    suspend fun findMeal(id: String): Meal? = meals.find(id)?.takeUnless { it.record.isDeleted }?.let(::mealOf)

    /** How many meals are shown: **Add a meal** opens no form at [MealLimits.MOST_MEALS]. */
    suspend fun shownMealCount(): Int = meals.shownCount()

    /** The photos of the meal [id] that are not deleted, in no order: a photo's add counts them when it starts. */
    suspend fun shownPhotosOf(id: String): List<Photo> = photos.shownRowsOf(id).map(::photoOf)

    /** The bytes of all shown photos: no photo is added past [MealLimits.MOST_ALL_PHOTO_BYTES]. */
    suspend fun shownBytes(): Long = photos.shownTotals().bytes

    /**
     * The wrapped key of the photo [id]: of its record if it is shown, or
     * of the new photo of the open form. Null if it is neither, as a photo
     * deleted meanwhile. Only `core/crypto` opens it.
     */
    internal suspend fun wrappedKeyOf(id: String): ByteArray? =
        photos.find(id)?.takeUnless { it.record.isDeleted }?.wrappedKey ?: held[id]?.wrappedKey

    /** The bytes of the new photos of the open form: their streams are on the phone, and their records not yet. */
    fun newPhotoBytes(): Long = held.values.sumOf { it.size }

    /** The `id` of a photo being made, reserved until its form drops it or a Save writes it: its stream is written under it first. */
    fun reservePhotoId(): String = photoWriter.reserveId()

    /** Ends the reservation of the photo [id] whose making failed or came too late: nothing of it is kept. */
    fun releasePhotoId(id: String) = photoWriter.release(id)

    /** Keeps the photo [id], whose stream of a JPEG of [size] bytes is written, as a new photo of the open form. */
    fun keepNewPhoto(id: String, size: Long, wrappedKey: ByteArray): NewPhoto = NewPhoto(id, size, wrappedKey).also { held[id] = it }

    /** True while a photo is being made or a form holds a new photo: a key is wrapped whose record does not exist yet. */
    fun hasNewPhotos(): Boolean = photoWriter.reservedIds().isNotEmpty()

    /**
     * Drops [dropped], new photos that no Save will write: their streams
     * are removed while this holds [streams], and their `id`s are given
     * up. A stream that could not be removed goes at the next start.
     */
    suspend fun dropNewPhotos(dropped: Collection<NewPhoto>) = withContext(NonCancellable) {
        if (dropped.isEmpty()) return@withContext
        streams.withLock { dropped.forEach { store.remove(it.id) } }
        dropped.forEach { forget(it) }
    }

    private fun forget(photo: NewPhoto) {
        held.remove(photo.id)
        photoWriter.release(photo.id)
    }

    /**
     * The `id` of a new meal that [addMeal] writes next, reserved until that
     * write has ended. Its form keeps it, so that a form that comes back
     * after a stop can ask [isStored] whether the meal was written.
     */
    fun reserveMealId(): String = mealWriter.reserveId()

    /**
     * True if the meal or the photo [id] is stored, deleted or not. While a
     * write that may store it still goes on, its `id` is reserved: then
     * this waits for the end of that write.
     */
    internal suspend fun isStored(id: String): Boolean {
        while (id in mealWriter.reservedIds() || id in photoWriter.reservedIds()) wait(WRITE_LOOK_MILLIS)
        return meals.find(id) != null || photos.find(id) != null
    }

    /**
     * Writes the new meal [new] and the records of its photos, in one
     * transaction: the meal first, then its photos with its very time, in
     * the order they were made (spec, "The meal form", rule 4). Returns the
     * new meal's `id`: [NewMeal.id] if it has one, whose reservation ends
     * here, also when the database refuses the write.
     */
    suspend fun addMeal(new: NewMeal): String = withContext(NonCancellable) {
        val id = new.id ?: reserveMealId()
        try {
            database.withWriteTransaction {
                val meal = mealWriter.create(id) { fields, number ->
                    stored(
                        MealEntity(
                            fields,
                            number,
                            kind = new.kind.code,
                            name = new.name,
                            day = MealDays.of(new.dayTime.day),
                            minuteOfDay = new.dayTime.minuteOfDay,
                            note = new.note,
                            photoChanges = if (new.photos.isEmpty()) 0 else 1,
                        ),
                    )
                }
                writeNewPhotos(meal, new.photos)
            }
        } finally {
            mealWriter.release(id)
        }
        new.photos.forEach(::forget)
        changed()
        id
    }

    /**
     * Saves [changes] to the meal [id], in one transaction, and only what
     * changed (spec, "The meal form", rule 4). When photos changed, the
     * meal's `photoChanges` goes up, the meal is written later than each
     * removed photo's last time, the removed photos are marked deleted
     * and the new ones made, both with the meal's very `updatedAt`. A
     * photo that sync added meanwhile stays. Right after the transaction,
     * the removed photos are wiped and their streams removed; if that
     * fails, the next start does it. Nothing is written if the meal is
     * deleted or nothing changed.
     *
     * The Save and that wipe are one turn of [turns], as the sweep is: the
     * move of the file keys, which gives a photo a new change number, never
     * comes between them and keeps a removed photo from its wipe.
     */
    suspend fun saveMeal(id: String, changes: MealChanges, turns: UndoTurns): Saved = withContext(NonCancellable) {
        var wiped: List<String>? = null
        val saved = turns.inTurn {
            val (answer, removed) = writeSave(id, changes)
            if (answer == Saved.WRITTEN) {
                changes.newPhotos.forEach(::forget)
                changed()
                if (removed.isNotEmpty()) wiped = wipeRemoved(removed)
            }
            answer
        }
        wiped?.let { photoIds ->
            if (photoIds.isNotEmpty()) changed()
            removeStreamsOfDeleted(photoIds)
            checkpointOrRetry()
        }
        saved
    }

    /** The transaction of [saveMeal]. Returns what it did, and the photos it marked deleted. */
    private suspend fun writeSave(id: String, changes: MealChanges): Pair<Saved, List<UndoStep>> {
        var removed: List<UndoStep> = emptyList()
        val saved = database.withWriteTransaction<Saved> {
            val current = meals.find(id)
            if (current == null || current.record.isDeleted) return@withWriteTransaction Saved.GONE
            val removing = changes.removedPhotoIds.mapNotNull { photoId ->
                photos.find(photoId)?.takeIf { !it.record.isDeleted && it.mealId == id }
            }
            val photosChange = removing.isNotEmpty() || changes.newPhotos.isNotEmpty()
            val updated = current.copy(
                kind = changes.kind?.code ?: current.kind,
                name = changes.name ?: current.name,
                day = changes.dayTime?.let { MealDays.of(it.day) } ?: current.day,
                minuteOfDay = changes.dayTime?.minuteOfDay ?: current.minuteOfDay,
                note = changes.note ?: current.note,
                photoChanges = if (photosChange) MealRules.nextPhotoChanges(current.photoChanges) else current.photoChanges,
            )
            if (updated == current) return@withWriteTransaction Saved.NOTHING
            // A photo can hold the last time a record can: then the meal takes that time too.
            val after = removing.maxOfOrNull { minOf(it.record.updatedAt + 1, RecordTimes.LAST_MILLIS) } ?: RecordWriter.NO_TIME
            val meal = checkNotNull(mealWriter.update(id, notBefore = after) { stored(updated) })
            removed = removing.mapNotNull { photo ->
                photoWriter.markDeleted(photo.record.id, at = meal.record.updatedAt)?.let { UndoStep(it.record.id, it.changeNumber) }
            }
            writeNewPhotos(meal, changes.newPhotos)
            Saved.WRITTEN
        }
        return saved to removed
    }

    /** Makes the records of [new], with the time of [meal] and their positions in the order they were made. Inside the caller's transaction. */
    private suspend fun writeNewPhotos(meal: MealEntity, new: List<NewPhoto>) {
        new.forEachIndexed { position, photo ->
            photoWriter.create(photo.id, at = meal.record.updatedAt) { fields, number ->
                stored(PhotoEntity(fields, number, meal.record.id, position, photo.size, photo.wrappedKey))
            }
        }
    }

    /**
     * Wipes the photos that a Save removed, each only while it still has
     * the change number the Save gave it, in one transaction (spec,
     * "Deleting and the wipe", point 3). Returns the `id`s of those it
     * wiped, or null if the database refused: the next start wipes them
     * (spec, "A write fails").
     */
    private suspend fun wipeRemoved(removed: List<UndoStep>): List<String>? = try {
        database.withWriteTransaction<List<String>> {
            removed.mapNotNull { step ->
                if (photos.find(step.id)?.changeNumber != step.changeNumber) null else photoWriter.wipe(step.id, MealRules::wiped)?.record?.id
            }
        }
    } catch (_: SQLException) {
        null
    }

    /**
     * **Delete**: marks the meal [id] and its shown photos deleted, in one
     * transaction, all at one time: the meal's, later than each photo's
     * last time (spec, "Deleting and the wipe", point 1). Their content
     * stays until the Undo ends. Null if it was deleted or not stored.
     */
    suspend fun deleteMeal(id: String): Undo? = withContext(NonCancellable) {
        database.withWriteTransaction<Undo?> {
            val shown = photos.shownOf(id)
            // A photo can hold the last time a record can: then the meal takes that time too.
            val after = shown.maxOfOrNull { minOf(it.record.updatedAt + 1, RecordTimes.LAST_MILLIS) } ?: RecordWriter.NO_TIME
            val meal = mealWriter.markDeleted(id, notBefore = after) ?: return@withWriteTransaction null
            val deleted = shown.mapNotNull { photoWriter.markDeleted(it.record.id, at = meal.record.updatedAt) }
            Undo(UndoStep(id, meal.changeNumber), deleted.map { UndoStep(it.record.id, it.changeNumber) })
        }?.also { changed() }
    }

    /**
     * **Undo**. It acts only on the records of [undo] whose change number
     * is still the one **Delete** gave them, in one transaction. A photo
     * comes back only while its meal is shown, or comes back with it. A
     * photo that comes back while its meal stays raises the meal's
     * `photoChanges`. The meal is written first, later than each photo's
     * last time, and the photos take its time: the meal is never the
     * older. Undo may bring a count past its limit. True if it brought
     * anything back.
     */
    suspend fun undo(undo: Undo): Boolean = withContext(NonCancellable) {
        val brought = database.withWriteTransaction<Boolean> {
            val stored = meals.find(undo.meal.id)
            val mealComesBack = stored?.changeNumber == undo.meal.changeNumber && stored.record.isDeleted
            val mealShown = mealComesBack || stored?.record?.isDeleted == false
            val back = if (!mealShown) {
                emptyList()
            } else {
                undo.photos.mapNotNull { step -> photos.find(step.id)?.takeIf { it.changeNumber == step.changeNumber && it.record.isDeleted } }
            }
            if (!mealComesBack && back.isEmpty()) return@withWriteTransaction false
            // A photo can hold the last time a record can: then the meal takes that time too.
            val after = back.maxOfOrNull { minOf(it.record.updatedAt + 1, RecordTimes.LAST_MILLIS) } ?: RecordWriter.NO_TIME
            val meal = if (mealComesBack) mealWriter.restore(undo.meal.id, notBefore = after) else raisePhotoChanges(undo.meal.id, notBefore = after)
            back.forEach { photoWriter.restore(it.record.id, at = checkNotNull(meal).record.updatedAt) }
            true
        }
        if (brought) changed()
        brought
    }

    /**
     * Wipes the records of [undo] that are still deleted, as **Delete**
     * left them, in one transaction, once its Undo has ended (spec,
     * "Deleting and the wipe", point 2). A record that changed since is
     * left to the sweep at the next start. With a wiped meal go, with its
     * time, the photos of it that sync brought while the Undo was open
     * (ADR 0046). Then it removes the stream of each of them that is still
     * deleted while it holds [streams]. A wipe, a stream or a checkpoint
     * that fails is tried again at the next start.
     *
     * [whenWiped] runs last in the transaction: from then on no Undo can
     * bring the records back.
     */
    suspend fun wipe(undo: Undo, whenWiped: () -> Unit = {}) = withContext(NonCancellable) {
        var wroteAny = false
        val wiped = database.withWriteTransaction<List<String>> {
            // Only what this action deleted and nothing changed since: the rest goes at the next start. A meal whose
            // content was that of the wiped form writes nothing, but its Undo is over all the same: its deletion may
            // go, and its photos with it.
            val mealEnded = meals.find(undo.meal.id)?.changeNumber == undo.meal.changeNumber
            if (mealEnded) mealWriter.wipe(undo.meal.id, MealRules::wiped)
            val wipedPhotos = undo.photos.mapNotNull { step ->
                if (photos.find(step.id)?.changeNumber != step.changeNumber) null else photoWriter.wipe(step.id, MealRules::wiped)?.record?.id
            }
            val withTheMeal = if (mealEnded) deleteWithTheirMeal(photos.olderThanTheirWipedMeal(undo.meal.id)) else emptyList()
            if (mealEnded || wipedPhotos.isNotEmpty()) wroteAny = true
            whenWiped()
            wipedPhotos + withTheMeal
        }
        // The deletions wait on this phone until they are wiped: now they can go.
        if (wroteAny) changed()
        removeStreamsOfDeleted(wiped)
        checkpointOrRetry()
    }

    /**
     * What Meals does at every start, before a backup lists its records,
     * and after a restore, in this order (spec, "Deleting and the wipe",
     * point 4): it wipes every deleted record that is not wiped yet;
     * deletes and wipes, with its meal's time, each photo of a deleted and
     * wiped meal that is older than the meal (ADR 0046); removes every
     * stream that no unwiped photo names, and every part, but those of the
     * new photos of an open form and of a photo being made, whose `id`s
     * are reserved; and checkpoints the write-ahead file. A stop between
     * any two of these is mended at the next start.
     *
     * The writes take their turn with the making and the press of Undo
     * ([turns]) and leave alone the records of the Undo that is open. If
     * it wrote, the Sync app is poked. Returns false if a stream or the
     * checkpoint could not be done now. If the database refuses the
     * writes, or the read of the photos to keep, it still checkpoints,
     * then throws: the streams wait for the next start.
     */
    suspend fun sweep(turns: UndoTurns): Boolean = withContext(NonCancellable) {
        val wrote = try {
            turns.inTurn { openUndo ->
                database.withWriteTransaction<Boolean> {
                    val mealsWiped = meals.deletedNotWipedIds().filter { it !in openUndo }.count { mealWriter.wipe(it, MealRules::wiped) != null }
                    val photosWiped = photos.deletedNotWipedIds().filter { it !in openUndo }.count { photoWriter.wipe(it, MealRules::wiped) != null }
                    // A deleted meal that looks wiped while its Undo is open: its photos wait for the end of the Undo.
                    val withTheirMeal = deleteWithTheirMeal(photos.olderThanTheirWipedMeal().filter { it.mealId !in openUndo })
                    mealsWiped + photosWiped + withTheirMeal.size > 0
                }
            }
        } catch (refused: SQLException) {
            // An earlier wipe may still be in the write-ahead file.
            checkpointOrRetry()
            throw refused
        }
        if (wrote) changed()
        removeUnneededStreamsAndCheckpoint()
    }

    /**
     * Deletes and wipes each of [list] with its meal's time
     * (`RecordWriter.deleteAndWipeAt`), inside the caller's transaction.
     * Returns the `id`s of those it wrote: a photo that changed since the
     * read is left as it is.
     */
    private suspend fun deleteWithTheirMeal(list: List<PhotoOfWipedMeal>): List<String> =
        list.filter { RecordTimes.allows(it.mealUpdatedAt) }
            .mapNotNull { photo -> photoWriter.deleteAndWipeAt(photo.id, photo.mealUpdatedAt, MealRules::wiped)?.record?.id }

    /**
     * In the transaction of a page of sync that took the meal [mealId] or
     * one of its photos: if the meal is deleted and wiped, its photos that
     * are older go with its time (spec, "Sync", point 3; ADR 0046).
     * Returns the `id`s of those it wrote. Their streams go in
     * [tidyAfterSync]. The caller leaves out a meal whose Undo may still be
     * open: a deleted meal can look wiped.
     */
    internal suspend fun deletePhotosWithTheirMeal(mealId: String): List<String> =
        deleteWithTheirMeal(photos.olderThanTheirWipedMeal(mealId))

    /**
     * After a page of sync that wiped a record here, or deleted photos with
     * their meal: the streams that no unwiped photo names go, and the
     * write-ahead file is checkpointed, as after every wipe (spec,
     * "Deleting and the wipe", points 3 and 4). It pokes nothing. Returns
     * false if a stream or the checkpoint could not be done now: the next
     * sweep tries again. If the database refuses the read of the photos to
     * keep, it still checkpoints, then throws.
     */
    internal suspend fun tidyAfterSync(): Boolean = withContext(NonCancellable) { removeUnneededStreamsAndCheckpoint() }

    /**
     * Moves a stream that sync fetched and checked in as the stream of the
     * photo [photoId], by a rename, if the photo is still not deleted while
     * this holds [streams]; else deletes [fetched] (spec, "Sync", point 8,
     * as Notes' streams). [fetched] is flushed to storage before the
     * rename, and the folder after it. A stream there of another length is
     * replaced. True if it moved in. Once the rename is done,
     * [streamMovedIn] is called, also when the flush of the folder after it
     * throws.
     */
    internal suspend fun moveFetchedStreamIn(photoId: String, fetched: File): Boolean = withContext(NonCancellable) {
        var renamed = false
        try {
            streams.withLock {
                val live = photos.find(photoId)?.takeIf { !it.record.isDeleted }
                if (live == null) {
                    fetched.delete()
                    return@withLock false
                }
                try {
                    FileOutputStream(fetched, true).use { it.fd.sync() }
                    store.moveIn(photoId) { target ->
                        Files.move(fetched.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                        renamed = true
                    }
                } catch (failed: IOException) {
                    fetched.delete()
                    throw failed
                }
                true
            }
        } finally {
            // The stream that a read may have found damaged is replaced, whatever came after the rename.
            if (renamed) streamMovedIn(photoId)
        }
    }

    /**
     * Removes this phone's stream of the photo [photoId], whose deleted
     * record sync took, if the photo is still deleted, or gone, while this
     * holds [streams]. A stream that could not be removed goes at the next
     * sweep.
     */
    internal suspend fun removeStreamOfDeleted(photoId: String) = withContext(NonCancellable) {
        removeStreamsOfDeleted(listOf(photoId))
    }

    /**
     * Removes the stream of each photo of [photoIds] that is deleted, or
     * gone, while this holds [streams]. It never throws: it follows a
     * write that is done, which must not be reported as failed.
     */
    private suspend fun removeStreamsOfDeleted(photoIds: List<String>) {
        if (photoIds.isEmpty()) return
        streams.withLock {
            try {
                photoIds.forEach { id -> if (photos.find(id)?.record?.isDeleted != false) store.remove(id) }
            } catch (_: SQLException) {
                // The write before is done: the sweep of the next start removes the streams that are left (spec, "A write fails").
            }
        }
    }

    /**
     * What follows a wipe: the streams that no unwiped photo names go, then
     * the write-ahead file is checkpointed. It holds what was wiped until
     * then, so it is checkpointed also if the database refuses the read of
     * the photos to keep. Then this throws. False if a stream or the
     * checkpoint could not be done now.
     */
    private suspend fun removeUnneededStreamsAndCheckpoint(): Boolean {
        val removed = try {
            removeUnneededStreams()
        } catch (refused: SQLException) {
            checkpointOrRetry()
            throw refused
        }
        return checkpointOrRetry() && removed
    }

    /**
     * Checkpoints the write-ahead file. A checkpoint that cannot finish,
     * because a read stays open past SQLite's busy time, is tried again in
     * [background] after 1, 5 and 30 seconds, so that no caller waits; then
     * at the next wipe or start. True if it finished now.
     */
    private suspend fun checkpointOrRetry(): Boolean {
        if (tryCheckpoint()) return true
        background?.launch {
            for (pause in CHECKPOINT_RETRY_MILLIS) {
                wait(pause)
                if (tryCheckpoint()) break
            }
        }
        return false
    }

    /**
     * Flushes every write so far to storage, with a checkpoint. A write
     * is not flushed when it ends, so a power loss can take it back.
     * [PhotoKeyMove] asks for this before it deletes the old keys. False if it
     * could not be done now.
     */
    internal suspend fun flushWrites(): Boolean = tryCheckpoint()

    /** Checkpoints the write-ahead file ([checkpoint]). False if it could not finish or failed: the next wipe or start tries again. */
    private suspend fun tryCheckpoint(): Boolean = try {
        checkpoint()
    } catch (_: SQLException) {
        false
    }

    /**
     * Removes every stream that no unwiped photo names, and every part of
     * a photo that is not being made. The folder is listed first, then the
     * reserved `id`s are read, then the records: a stream that appears
     * after the list is not touched, and a Save that ends between the two
     * reads has its records by the second. False if a stream could not be
     * removed, or the folder is there and cannot be listed.
     */
    private suspend fun removeUnneededStreams(): Boolean = streams.withLock {
        val listed = store.list() ?: return@withLock false
        val reserved = photoWriter.reservedIds()
        val keep = reserved + photos.unwipedIds()
        store.removeAllBut(listed, keep)
    }

    /**
     * The photos whose wrapped key [needsNewSeal] says must be sealed
     * again, deleted ones that are not wiped too, without those in
     * [leaveAlone]: the records of an Undo that is still open (spec,
     * "Before the recovery key: the file key move"). Null if [mayGoOn] says
     * no: it is asked before each page of keys, and right before
     * [needsNewSeal] looks at each key.
     */
    internal suspend fun photosToSealAgain(
        leaveAlone: Set<String>,
        mayGoOn: suspend () -> Boolean = { true },
        needsNewSeal: (ByteArray) -> Boolean,
    ): List<String>? {
        val found = ArrayList<String>()
        // A page of keys is looked at before the next is read, so only a few are in memory. Nothing is written meanwhile.
        var after = ""
        do {
            if (!mayGoOn()) return null
            val page = photos.keysAfter(after, MealLimits.PHOTOS_AT_A_TIME)
            for (photo in page) {
                if (photo.id in leaveAlone) continue
                if (!mayGoOn()) return null
                if (needsNewSeal(photo.wrappedKey)) found += photo.id
            }
            page.lastOrNull()?.let { after = it.id }
        } while (page.size == MealLimits.PHOTOS_AT_A_TIME)
        return found
    }

    /**
     * Writes the photo [id] with its key sealed again by [sealAgain], in
     * its own transaction, with `updatedAt` as it was
     * (`RecordWriter.sealFileKeyAgain`). [needsNewSeal] is asked again
     * inside the transaction, so a key that changed meanwhile is left as it
     * is. So is [mayGoOn], before any key is looked at: the wait for the
     * transaction can be long. False if it said no: nothing was written.
     */
    internal suspend fun sealAgain(
        id: String,
        mayGoOn: suspend () -> Boolean,
        needsNewSeal: (ByteArray) -> Boolean,
        sealAgain: (String, ByteArray) -> ByteArray,
    ): Boolean = withContext(NonCancellable) {
        database.withWriteTransaction<Boolean> {
            if (!mayGoOn()) return@withWriteTransaction false
            photoWriter.sealFileKeyAgain(id) { row ->
                if (row.wrappedKey.isEmpty() || !needsNewSeal(row.wrappedKey)) null else row.copy(wrappedKey = sealAgain(id, row.wrappedKey))
            }
            true
        }
    }

    /** Raises the `photoChanges` of the meal [id], if it is shown, with an `updatedAt` not before [notBefore]. Inside the caller's transaction. */
    private suspend fun raisePhotoChanges(id: String, notBefore: Long = RecordWriter.NO_TIME): MealEntity? =
        mealWriter.update(id, notBefore) { it.copy(photoChanges = MealRules.nextPhotoChanges(it.photoChanges)) }

    private companion object {
        /** The pauses before each new try of a checkpoint that could not finish. */
        val CHECKPOINT_RETRY_MILLIS = listOf(1_000L, 5_000L, 30_000L)

        /** The pause between two looks for the end of a write ([isStored]). */
        const val WRITE_LOOK_MILLIS = 50L
    }

    /** [row], checked against the limits: the repository never writes a value outside them. */
    private fun stored(row: MealEntity): MealEntity = row.also { check(MealRules.isStored(it)) { "A meal outside its limits" } }

    /** [row], checked against the limits: the repository never writes a value outside them. */
    private fun stored(row: PhotoEntity): PhotoEntity = row.also { check(MealRules.isStored(it)) { "A photo outside its limits" } }
}
