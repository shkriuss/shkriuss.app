package app.shkriuss.feature.shelf

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PhotoOfWipedItem
import app.shkriuss.feature.shelf.data.PhotoTotals
import app.shkriuss.feature.shelf.data.PlaceEntity
import app.shkriuss.feature.shelf.data.ShelfDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * The places, the items and the records of their photos. Every write goes
 * through a `RecordWriter` (docs/architecture/data.md) and never holds a
 * value outside the limits ([ShelfRules]). Each action is one transaction
 * (docs/apps/shelf/spec.md, "Stopped between two writes").
 *
 * **A photo is written with its item.** The item is written first and gets
 * a time later than the last one of each photo that the write is about.
 * The photo then gets the very time of the item. So an item is never older
 * than a photo that a Save or a delete of it touched (ADR 0046).
 *
 * **An item is never written because of its place.** It goes on naming a
 * place that was deleted, and shows under No place until the place comes
 * back ("Deleting and the wipe", point 5).
 *
 * A write that began runs to its end, also when its caller is cancelled.
 * One that the database refuses throws an `android.database.SQLException`,
 * and nothing of the action is written.
 */
class ShelfRepository(
    private val database: ShelfDatabase,
    clock: Clock,
    ids: IdSource,
    /** The streams of the photos. */
    store: StreamStore,
    /** Where a checkpoint that could not finish is tried again, so that no caller waits. None: it waits for the next wipe or start. */
    background: CoroutineScope? = null,
    checkpoint: suspend () -> Boolean = { database.checkpoint() },
    wait: suspend (Long) -> Unit = { delay(it) },
    /** Called after each action of Shelf's own that wrote, outside its transaction, so that the Sync app can be poked ("Sync", point 9). */
    private val changed: () -> Unit = {},
) {
    private val places = database.places()
    private val items = database.items()
    private val photos = database.photos()
    private val placeWriter = RecordWriter(database, places, clock, ids)
    private val itemWriter = RecordWriter(database, items, clock, ids)
    private val photoWriter = RecordWriter(database, photos, clock, ids)
    private val writeAhead = WriteAheadFile(background, checkpoint, wait)

    /** The files of the photos, for `core/photos`, and the new photos of the open form. */
    val files: PhotoFiles = PhotoFiles(database, photoWriter, store, writeAhead)

    /** The `id`s from [newItemId] whose write has not ended. */
    private val unwritten = MutableStateFlow(emptySet<String>())

    /** Set once Room failed to start to watch the tables: no read could follow a write from then on ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives, and again after each write. A read that fails
     * gives its failure and is tried again until it works. It follows all
     * three tables whatever [read] needs, so that Room starts to watch them
     * with the first screen, and no form that opens later can fail at that.
     */
    private fun <T> reads(read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(PlaceEntity.TABLE, ItemEntity.TABLE, PhotoEntity.TABLE)
            .readEach { database.withReadTransaction { read() } }
            .startedAgain(cannotWatch) { places.tryTables() }

    /** The shown places and items, for the lists ([reads]). With a search, [inNote] says whether it is in a note. */
    fun shelf(inNote: ((note: String) -> Boolean)? = null): Flow<Result<Shelf>> = reads {
        Shelf(
            places = livePlaces(),
            items = items.liveHeads(),
            // A photo whose item is deleted or not here is the first of no shown item, so it shows nowhere.
            firstPhotos = photos.liveHeads().groupBy { it.itemId }.mapValues { (_, own) -> Photo.of(own.minWith(Photo.ORDER)) },
            foundInNote = if (inNote == null) emptySet() else itemsWithNote(inNote),
        )
    }

    /** The shown places, each with how many items are in it ([reads]). */
    fun placesAndCounts(): Flow<Result<PlacesAndCounts>> = reads {
        PlacesAndCounts(livePlaces(), items.liveCountsByPlace().associate { it.placeId to it.count })
    }

    /** The item [id] with its photos ([reads]). Null once it is deleted: its form then closes. */
    fun item(id: String): Flow<Result<Item?>> = reads { itemNow(id) }

    /** How many photos are shown, and their bytes ([reads]): the line of Settings. */
    fun photoTotals(): Flow<Result<PhotoTotals>> = reads { photos.shownTotals() }

    /** The item [id] as it is stored now, or null if it is deleted or not stored. */
    suspend fun findItem(id: String): Item? = database.withReadTransaction { itemNow(id) }

    /** The place [id] as it is stored now, or null if it is deleted or not stored. */
    suspend fun findPlace(id: String): Place? = places.find(id)?.takeUnless { it.record.isDeleted }?.toPlace()

    /** How many items are shown now: at [ShelfLimits.MOST_ITEMS] **Add an item** opens no form. */
    suspend fun itemCount(): Int = items.liveCount()

    /** The bytes of all shown photos now, but for those of [removed], for the limit of 2 GB. */
    suspend fun photoBytes(removed: Set<String>): Long = database.withReadTransaction {
        photos.shownTotals().bytes - removed.sumOf { id -> photos.find(id)?.takeUnless { it.record.isDeleted }?.size ?: 0 }
    }

    /** The `id` for an item that [addItem] will store. A form keeps it, so that a Save that Android cut off is found again ([isStored]). */
    fun newItemId(): String = itemWriter.reserveId().also { id -> unwritten.update { it + id } }

    /**
     * True if an item or a photo with [id] is stored, deleted or not. While
     * the Save that may store it still runs, this waits for its end.
     */
    suspend fun isStored(id: String): Boolean {
        unwritten.first { id !in it }
        files.awaitEndOf(id)
        return database.withReadTransaction { items.find(id) != null || photos.find(id) != null }
    }

    /**
     * **Save** of a new item: stores it under [id], from [newItemId], with
     * the photos [new]. False, and nothing written, if
     * [ShelfLimits.MOST_ITEMS] items are shown by now. Then [id] is given
     * up, and the photos stay with the form.
     */
    suspend fun addItem(id: String, content: ItemContent, new: List<NewFile>): Boolean {
        val isAdded = try {
            writing {
                if (items.liveCount() >= ShelfLimits.MOST_ITEMS) return@writing false
                val item = itemWriter.create(id) { fields, number ->
                    allowed(
                        ItemEntity(
                            fields,
                            number,
                            name = content.name,
                            placeId = content.placeId,
                            spot = content.spot,
                            pieces = content.pieces,
                            note = content.note,
                            photoChanges = if (new.isEmpty()) 0 else 1,
                        ),
                    )
                }
                addPhotos(item, new)
                true
            }
        } finally {
            itemWriter.release(id)
            unwritten.update { it - id }
        }
        if (isAdded) {
            files.recordsWritten(new)
            changed()
            if (new.isNotEmpty()) flushNewPhotos()
        }
        return isAdded
    }

    /**
     * Flushes the records of new photos to storage before their Save ends,
     * with a checkpoint: the user may delete the originals next. Until then
     * a write is only in the write-ahead file, so a power loss could take
     * the records, and the next start would remove the streams. A flush
     * that cannot finish now is tried again in the background: the Save is
     * written all the same.
     */
    private suspend fun flushNewPhotos() {
        writeAhead.checkpointOrRetry()
    }

    /**
     * **Save** of the stored item [id]: only what [edit] says. A photo that
     * sync added meanwhile stays. Then the removed photos are wiped, and
     * their streams go. If that fails, the next start does it.
     *
     * The Save and the wipe are one turn of [turns]. Else the move of the
     * file keys could come between them and give a removed photo a new
     * change number, and the wipe would pass over it.
     */
    suspend fun changeItem(id: String, edit: ItemEdit, turns: UndoTurns): Written = withContext(NonCancellable) {
        var wiped = emptyList<String>()
        val written = turns.inTurn {
            val removed = mutableListOf<PhotoEntity>()
            writing { writeEdit(id, edit, removed) }.also {
                if (it == Written.WRITTEN) {
                    files.recordsWritten(edit.photos.new)
                    changed()
                    wiped = wipeRemoved(removed)
                }
            }
        }
        if (wiped.isNotEmpty()) {
            changed()
            files.removeStreamsOf(wiped)
            writeAhead.checkpointOrRetry()
        } else if (written == Written.WRITTEN && edit.photos.new.isNotEmpty()) {
            // The checkpoint after a wipe flushes them too.
            flushNewPhotos()
        }
        written
    }

    /** The transaction of [changeItem]. It puts the photos that it marked deleted into [removed]. */
    private suspend fun writeEdit(id: String, edit: ItemEdit, removed: MutableList<PhotoEntity>): Written {
        val before = items.find(id)?.takeUnless { it.record.isDeleted } ?: return Written.IS_GONE
        val going = photos.liveOf(id).filter { it.record.id in edit.photos.removed }
        val after = before.edited(edit, photosChange = going.isNotEmpty() || edit.photos.new.isNotEmpty())
        if (after == before) return Written.NO_CHANGE
        val item = checkNotNull(itemWriter.update(id, notBefore = laterThan(going)) { allowed(after) })
        going.mapNotNullTo(removed) { photoWriter.markDeleted(it.record.id, at = item.record.updatedAt) }
        addPhotos(item, edit.photos.new)
        return Written.WRITTEN
    }

    /** Stores [new] as photos of [item], with its time, inside the caller's transaction. */
    private suspend fun addPhotos(item: ItemEntity, new: List<NewFile>) = new.forEachIndexed { position, photo ->
        photoWriter.create(photo.id, at = item.record.updatedAt) { fields, number ->
            allowed(PhotoEntity(fields, number, itemId = item.record.id, position = position, size = photo.size, wrappedKey = photo.wrappedKey))
        }
    }

    /** Wipes [removed], and returns their `id`s, or none if the database refused it: the next start wipes them. */
    private suspend fun wipeRemoved(removed: List<PhotoEntity>): List<String> = try {
        writing { removed.map { it.record.id }.filter { wipePhoto(it) } }
    } catch (_: SQLException) {
        emptyList()
    }

    /** **Save** of a new place. Its `id`, or null, and nothing written, if [ShelfLimits.MOST_PLACES] places are shown by now. */
    suspend fun addPlace(name: String): String? = writing {
        if (places.liveCount() >= ShelfLimits.MOST_PLACES) return@writing null
        placeWriter.create { fields, number -> allowed(PlaceEntity(fields, number, name)) }.record.id
    }?.also { changed() }

    /** **Save** of the name of the place [id]. */
    suspend fun renamePlace(id: String, name: String): Written = writing {
        val before = places.find(id)?.takeUnless { it.record.isDeleted } ?: return@writing Written.IS_GONE
        if (before.name == name) return@writing Written.NO_CHANGE
        placeWriter.update(id) { allowed(it.copy(name = name)) }
        Written.WRITTEN
    }.also { if (it == Written.WRITTEN) changed() }

    /** **Delete**: the item [id], then its shown photos with its time. Null if it was deleted already. Their content stays until the Undo ends. */
    suspend fun deleteItem(id: String): Undo? = writing {
        val own = photos.liveOf(id)
        val item = itemWriter.markDeleted(id, notBefore = laterThan(own)) ?: return@writing null
        val changes = own.mapNotNull { photoWriter.markDeleted(it.record.id, at = item.record.updatedAt) }.associate { it.record.id to it.changeNumber }
        Undo(Undo.Deleted.ITEM, id, item.changeNumber, changes)
    }?.also { changed() }

    /** **Delete place**: the place [id] only. Null if it was deleted already. */
    suspend fun deletePlace(id: String): Undo? = writing {
        placeWriter.markDeleted(id)?.let { Undo(Undo.Deleted.PLACE, id, it.changeNumber) }
    }?.also { changed() }

    /**
     * **Undo**: brings back each record of [undo] that is still as its
     * delete left it, an item before its photos. A photo comes back only to
     * an item that is shown, also one that sync brought back meanwhile
     * ("A press twice or late").
     */
    suspend fun undo(undo: Undo) {
        val wrote = when (undo.deleted) {
            Undo.Deleted.PLACE -> writing { places.find(undo.id)?.changeNumber == undo.change && placeWriter.restore(undo.id) != null }
            Undo.Deleted.ITEM -> writing { bringBackItem(undo) }
        }
        if (wrote) changed()
    }

    private suspend fun bringBackItem(undo: Undo): Boolean {
        val own = undo.photoChanges.mapNotNull { (id, change) -> photos.find(id)?.takeIf { it.record.isDeleted && it.changeNumber == change } }
        val stored = items.find(undo.id) ?: return false
        val item = when {
            // It is shown again already. Its photos come back to it, which is a change of its own.
            !stored.record.isDeleted && own.isNotEmpty() ->
                itemWriter.update(undo.id, notBefore = laterThan(own)) { it.copy(photoChanges = oneMore(it.photoChanges)) }
            stored.record.isDeleted && stored.changeNumber == undo.change -> itemWriter.restore(undo.id, notBefore = laterThan(own))
            else -> null
        } ?: return false
        own.forEach { photoWriter.restore(it.record.id, at = item.record.updatedAt) }
        return true
    }

    /**
     * Wipes each record of [undo] that is still as its delete left it, once
     * the Undo has ended, and with an item also what [sweep] deletes of it.
     * [whenWiped] runs last in the transaction: from then on no Undo can
     * bring the records back. Then the streams of the wiped photos go, and
     * the write-ahead file is cut.
     */
    suspend fun wipe(undo: Undo, whenWiped: () -> Unit = {}): Unit = withContext(NonCancellable) {
        var isWiped = false
        val wipedPhotos = writing {
            isWiped = when (undo.deleted) {
                Undo.Deleted.PLACE -> places.find(undo.id)?.changeNumber == undo.change && wipePlace(undo.id)
                Undo.Deleted.ITEM -> items.find(undo.id)?.changeNumber == undo.change && wipeItem(undo.id)
            }
            val own = undo.photoChanges.filter { (id, change) -> photos.find(id)?.changeNumber == change && wipePhoto(id) }
            val late = deleteWithTheirItem(photos.olderThanTheirWipedItem(undo.id))
            whenWiped()
            own.keys + late
        }
        // Sync holds a deleted record back until it is wiped. Now it can go.
        if (isWiped || wipedPhotos.isNotEmpty()) changed()
        files.removeStreamsOf(wipedPhotos.toList())
        writeAhead.checkpointOrRetry()
    }

    /**
     * Wipes every deleted record that is not wiped yet, but those of an
     * Undo that is still open, [openUndo]. Then it deletes and wipes each
     * photo that is older than its deleted and wiped item, removes the
     * streams that nothing needs, and cuts the write-ahead file, also when
     * the database refused the rest ("Deleting and the wipe", point 4). It
     * runs at every start, before a backup and after a restore. False if a
     * stream could not be removed now, or the file not be cut.
     */
    suspend fun sweep(openUndo: Set<String> = emptySet()): Boolean = withContext(NonCancellable) {
        val areRemoved = try {
            val wiped = writing {
                places.deletedNotWipedIds().count { it !in openUndo && wipePlace(it) } +
                    items.deletedNotWipedIds().count { it !in openUndo && wipeItem(it) } +
                    photos.deletedNotWipedIds().count { it !in openUndo && wipePhoto(it) } +
                    deleteWithTheirItem(photos.olderThanTheirWipedItem()).size
            }
            if (wiped > 0) changed()
            files.removeUnneeded()
        } catch (refused: SQLException) {
            // What an earlier wipe cleared can still be in the file.
            writeAhead.checkpointOrRetry()
            throw refused
        }
        writeAhead.checkpointOrRetry() && areRemoved
    }

    private suspend fun livePlaces(): List<Place> = places.live().map { it.toPlace() }

    private suspend fun itemNow(id: String): Item? = items.find(id)?.takeUnless { it.record.isDeleted }?.let { row ->
        Item(
            id,
            ItemContent(row.name, row.placeId, row.spot, row.pieces, row.note),
            photos.liveHeadsOf(id).sortedWith(Photo.ORDER).map(Photo::of),
        )
    }

    /** The `id`s of the shown items whose note [holds] what is searched, read a page at a time: all notes at once can be large. */
    private suspend fun itemsWithNote(holds: (note: String) -> Boolean): Set<String> = buildSet {
        var last = ""
        while (true) {
            val page = items.liveNotesAfter(last, NOTES_AT_A_TIME)
            page.forEach { if (holds(it.note)) add(it.id) }
            last = page.lastOrNull()?.id ?: return@buildSet
        }
    }

    private suspend fun wipePlace(id: String): Boolean = placeWriter.wipe(id, ShelfRules::wiped) != null

    private suspend fun wipeItem(id: String): Boolean = itemWriter.wipe(id, ShelfRules::wiped) != null

    private suspend fun wipePhoto(id: String): Boolean = photoWriter.wipe(id, ShelfRules::wiped) != null

    /** Deletes and wipes [older] with the time of their item, and returns the `id`s of those it wrote. */
    private suspend fun deleteWithTheirItem(older: List<PhotoOfWipedItem>): List<String> =
        older.filter { photoWriter.deleteAndWipeAt(it.id, it.itemUpdatedAt, ShelfRules::wiped) != null }.map { it.id }

    private suspend fun <T> writing(write: suspend () -> T): T = withContext(NonCancellable) { database.withWriteTransaction<T> { write() } }

    private companion object {
        /** How many notes a search has in memory at once. Each can take about 4,000 bytes. */
        const val NOTES_AT_A_TIME = 500

        fun PlaceEntity.toPlace() = Place(record.id, record.createdAt, name)

        fun ItemEntity.edited(edit: ItemEdit, photosChange: Boolean) = copy(
            name = edit.name ?: name,
            placeId = edit.whereabouts?.placeId ?: placeId,
            spot = edit.whereabouts?.spot ?: spot,
            pieces = edit.pieces ?: pieces,
            note = edit.note ?: note,
            photoChanges = if (photosChange) oneMore(photoChanges) else photoChanges,
        )

        /** `photoChanges` after one more change. After the last number it starts again. */
        fun oneMore(photoChanges: Int): Int = if (photoChanges == Int.MAX_VALUE) 0 else photoChanges + 1

        /** The first time after the last ones of [photos], within the times a record can hold. With none, the clock decides alone. */
        fun laterThan(photos: List<PhotoEntity>): Long =
            photos.maxOfOrNull { it.record.updatedAt }?.let { (it + 1).coerceAtMost(RecordTimes.LAST_MILLIS) } ?: RecordWriter.NO_TIME

        /** [row], checked last: nothing outside the limits is ever written. The text says nothing of what it holds. */
        fun allowed(row: PlaceEntity): PlaceEntity = row.also { require(ShelfRules.isAllowed(it)) { "A place outside its limits" } }

        fun allowed(row: ItemEntity): ItemEntity = row.also { require(ShelfRules.isAllowed(it)) { "An item outside its limits" } }

        fun allowed(row: PhotoEntity): PhotoEntity = row.also { require(ShelfRules.isAllowed(it)) { "A photo outside its limits" } }
    }
}
