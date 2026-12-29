package app.shkriuss.feature.repairs

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.core.money.Money
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.EntryHead
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.PhotoHead
import app.shkriuss.feature.repairs.data.PhotoTime
import app.shkriuss.feature.repairs.data.PhotoTotals
import app.shkriuss.feature.repairs.data.RepairsDatabase
import app.shkriuss.feature.repairs.data.ThingEntity
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** What the list **Things** needs, read in one go. */
class StoredThings(
    /** The shown things, in no order. */
    val things: List<Thing>,
    /** How many shown entries name each thing, by the `id` that they name: also one that is not shown, and [OTHER]. */
    val counts: Map<String, Int>,
    /** The shown entries with a next one, the soonest first. */
    val nextOnes: List<EntryHead>,
)

/** What one open thing needs, read in one go. */
class StoredThing(
    /** The thing, or null for Other. */
    val thing: Thing?,
    /** Its shown entries, the latest first. */
    val entries: List<EntryHead>,
    /** The shown photos of each entry that has one, in photo order, by the `id` of the entry. */
    val photos: Map<String, List<PhotoHead>>,
)

/**
 * The things, the entries and the records of their photos
 * (docs/apps/repairs/spec.md, "Data" and "When things go wrong"). Each
 * action is one transaction, and each write goes through a `RecordWriter`
 * and is checked against [RepairsRules] last.
 *
 * - **An entry is never older than its photos** (ADR 0046). A write that
 *   touches photos writes the entry first, later than each of them, and
 *   gives them its very time.
 * - **An entry is never written because of its thing.** It goes on naming
 *   one that is deleted or not here, and shows in Other until the thing
 *   comes back.
 * - **A write that began runs to its end**, also when its caller is
 *   cancelled. One that the database refuses throws an [SQLException], and
 *   nothing of the action is written.
 * - **The reminders follow each write that moves a next one**, before
 *   anything else does ([NextOneWrites]).
 */
class RepairsRepository(
    private val database: RepairsDatabase,
    private val clock: Clock,
    ids: IdSource,
    /** The streams of the photos. */
    store: StreamStore,
    /** What follows the writes that move a next one. */
    private val reminders: NextOneWrites,
    /** Where a checkpoint that could not finish is tried again, so that nothing waits for it. Null: the next one tries it. */
    background: CoroutineScope? = null,
    checkpoint: suspend () -> Boolean = { database.checkpoint() },
    wait: suspend (Long) -> Unit = { delay(it) },
    /** Runs after each action of Repairs' own that wrote a record, outside its transaction: sync pokes the Sync app with it. */
    private val changed: () -> Unit = {},
) {
    private val things = database.things()
    private val entries = database.entries()
    private val photos = database.photos()
    private val thingWriter = RecordWriter(database, things, clock, ids)
    private val entryWriter = RecordWriter(database, entries, clock, ids)
    private val photoWriter = RecordWriter(database, photos, clock, ids)
    private val writeAhead = WriteAheadFile(background, checkpoint, wait)

    /** The photos as files, for `core/photos`, with the new ones of the open form. */
    val files: PhotoFiles = PhotoFiles(database, photoWriter, store, writeAhead)

    /** The `id`s of [newEntryId] that a Save may still store. */
    private val pendingEntries = MutableStateFlow(emptySet<String>())

    /** Why no read can follow a write any more, or null ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives now and after each write. A read that fails gives
     * its failure, and is tried again until it works. All three tables are
     * watched whatever [read] needs: Room then starts to watch them with the
     * first screen, and no form can be the first to fail at it.
     */
    private fun <T> following(read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(ThingEntity.TABLE, EntryEntity.TABLE, PhotoEntity.TABLE)
            .readEach { database.withReadTransaction { read() } }
            .startedAgain(cannotWatch) { entries.tryTables() }

    /** The shown things with what their rows say ([following]). */
    fun things(): Flow<Result<StoredThings>> = following {
        StoredThings(shownThings(), entries.shownCounts().associate { it.thingId to it.count }, entries.shownWithNext())
    }

    /** The shown things alone, in no order, for the form and the thing dialog ([following]). */
    fun thingNames(): Flow<Result<List<Thing>>> = following { shownThings() }

    /** The thing [id] with its entries, or the group [OTHER] ([following]). Null once the thing is deleted: it closes. */
    fun thing(id: String): Flow<Result<StoredThing?>> = following {
        if (id == OTHER) return@following StoredThing(null, entries.shownOfOther(), photos.shownOfOther().groupBy { it.entryId })
        shownThing(id)?.let { StoredThing(it, entries.shownOf(id), photos.shownOfThing(id).groupBy { photo -> photo.entryId }) }
    }

    /** The entry [id] with its photos ([following]). Null once it is deleted: its form closes. */
    fun entry(id: String): Flow<Result<Entry?>> = following { shownEntry(id) }

    /** How many photos are shown, and their bytes ([following]). */
    fun photoTotals(): Flow<Result<PhotoTotals>> = following { photos.shownTotals() }

    /** The entry [id] now, or null if it is deleted or not stored. */
    suspend fun findEntry(id: String): Entry? = database.withReadTransaction { shownEntry(id) }

    /**
     * The thing that shows the entry [id]: its own, or [OTHER] if that one is
     * deleted or not here. Null if the entry is deleted or not stored.
     */
    suspend fun placeOf(id: String): String? = database.withReadTransaction {
        val thingId = entries.find(id)?.takeUnless { it.record.isDeleted }?.thingId
        if (thingId == null || shownThing(thingId) != null) thingId else OTHER
    }

    /** True if the thing [id] is shown now, or for [OTHER], which always is. */
    suspend fun isThing(id: String): Boolean = id == OTHER || shownThing(id) != null

    /** True while no entry may be added: [RepairsLimits.MOST_ENTRIES] are shown. */
    suspend fun isFull(): Boolean = entries.shownCount() >= RepairsLimits.MOST_ENTRIES

    /** The currency of the shown entry with a cost that was made last, or null while there is none. */
    suspend fun lastCurrency(): String? = entries.lastCurrency()

    /** The currencies of the shown entries with a cost. */
    suspend fun currenciesInUse(): Set<String> = entries.shownCurrencies().toSet()

    /** The bytes of all shown photos without those of [removed], for the limit of 2 GB. */
    suspend fun photoBytes(removed: Set<String>): Long = database.withReadTransaction {
        photos.shownTotals().bytes - removed.sumOf { id -> photos.find(id)?.takeUnless { it.record.isDeleted }?.size ?: 0 }
    }

    /** An `id` for the entry that a Save will add. The form keeps it, so that after a stop it can ask whether that Save was written ([isStored]). */
    fun newEntryId(): String = entryWriter.reserveId().also { id -> pendingEntries.update { it + id } }

    /** True if an entry or a photo has the [id], deleted or not. If a Save that may store it still runs, this waits for its end. */
    suspend fun isStored(id: String): Boolean {
        pendingEntries.first { id !in it }
        files.awaitWritten(id)
        return database.withReadTransaction { entries.find(id) != null || photos.find(id) != null }
    }

    /** **Save** in "New thing". The `id` of the thing, or null, and nothing written, if [RepairsLimits.MOST_THINGS] are shown. */
    suspend fun addThing(name: String): String? = inTransaction {
        if (things.shownCount() >= RepairsLimits.MOST_THINGS) return@inTransaction null
        thingWriter.create { fields, number -> checked(ThingEntity(fields, number, name)) }.record.id
    }.also { if (it != null) changed() }

    /** **Save** in "Rename thing". */
    suspend fun renameThing(id: String, name: String): Written = inTransaction {
        val stored = things.find(id)?.takeUnless { it.record.isDeleted } ?: return@inTransaction Written.GONE
        if (stored.name == name) return@inTransaction Written.NOTHING
        thingWriter.update(id) { checked(it.copy(name = name)) }
        Written.WRITTEN
    }.also { if (it == Written.WRITTEN) changed() }

    /**
     * **Save** of a new entry: stores it under [id], from [newEntryId], with
     * the photos [new]. If **Log it** opened its form, [logged] says from
     * which entry: that one loses its next one in the same transaction, if
     * it is still shown and still has that very day and time.
     *
     * False, and nothing written, if [RepairsLimits.MOST_ENTRIES] are shown.
     * The [id] is given up then, and the photos stay with the form.
     *
     * [pressed] is the moment for which the form found that its next one is
     * still to come. If that is over by now, it still reminds.
     */
    suspend fun addEntry(
        id: String,
        content: EntryContent,
        new: List<NewFile> = emptyList(),
        logged: LoggedEntry? = null,
        pressed: Long = clock.nowMillis(),
    ): Boolean {
        val isAdded = try {
            reminders.following(began = pressed) { moved -> inTransaction { writeNew(id, content, new, logged, moved) } }
        } finally {
            entryWriter.release(id)
            pendingEntries.update { it - id }
        }
        if (isAdded) {
            files.recordsWritten(new)
            changed()
            if (new.isNotEmpty()) writeAhead.checkpointOrRetry()
        }
        return isAdded
    }

    /** The transaction of [addEntry]. */
    private suspend fun writeNew(id: String, content: EntryContent, new: List<NewFile>, logged: LoggedEntry?, moved: MovedNextOnes): Boolean {
        if (isFull()) return false
        val entry = entryWriter.create(id) { fields, number ->
            checked(rowOf(content, fields, number, photoChanges = if (new.isEmpty()) 0 else 1))
        }
        if (content.next != null) moved[id] = content.next
        addPhotos(entry, new)
        logged?.let { takeNextOne(it, moved) }
        return true
    }

    /** Takes the next one from the entry that [logged] names, if it still has that one. */
    private suspend fun takeNextOne(logged: LoggedEntry, moved: MovedNextOnes) {
        val old = entries.find(logged.id) ?: return
        if (old.record.isDeleted || nextOneOf(old) != logged.next) return
        entryWriter.update(logged.id) { checked(it.copy(nextDay = null, nextMinute = null)) }
        moved[logged.id] = null
    }

    /**
     * **Save** of the stored entry [id]: writes only [changes]. A photo that
     * sync added meanwhile stays.
     *
     * The removed photos are wiped right after it, and their streams go. If
     * that fails, the next start does it. Both are one turn of [turns]: the
     * move of the file keys, which writes photos too, could else come
     * between them, and the wipe would pass over a photo that it wrote.
     *
     * A Save with new photos ends with a checkpoint: only that flushes their
     * records to storage, and the user may delete the originals next.
     *
     * [pressed] is as in [addEntry]: a next one can become due also while
     * this waits for its turn.
     */
    suspend fun changeEntry(
        id: String,
        changes: EntryChanges,
        turns: UndoTurns,
        pressed: Long = clock.nowMillis(),
    ): Written = withContext(NonCancellable) {
        var wiped = emptyList<String>()
        val written = turns.inTurn {
            val removed = mutableListOf<String>()
            val written = reminders.following(began = pressed) { moved -> inTransaction { writeChanges(id, changes, removed, moved) } }
            if (written == Written.WRITTEN) {
                files.recordsWritten(changes.photos.new)
                changed()
                wiped = wipeRemoved(removed)
            }
            written
        }
        if (wiped.isNotEmpty()) {
            changed()
            files.removeStreams(wiped)
        }
        if (wiped.isNotEmpty() || (written == Written.WRITTEN && changes.photos.new.isNotEmpty())) writeAhead.checkpointOrRetry()
        written
    }

    /** The transaction of [changeEntry]. [removed] gets the `id` of each photo that it marked deleted. */
    private suspend fun writeChanges(id: String, changes: EntryChanges, removed: MutableList<String>, moved: MovedNextOnes): Written {
        val stored = entries.find(id)?.takeUnless { it.record.isDeleted } ?: return Written.GONE
        val going = photos.timesOfEntry(id).filter { it.id in changes.photos.removed }
        val hasOtherPhotos = going.isNotEmpty() || changes.photos.new.isNotEmpty()
        val next = changes.applyTo(stored).let { if (hasOtherPhotos) it.withPhotoChange() else it }
        if (next == stored) return Written.NOTHING
        val entry = checkNotNull(entryWriter.update(id, notBefore = after(going)) { checked(next) })
        if (nextOneOf(next) != nextOneOf(stored)) moved[id] = nextOneOf(next)
        going.forEach { photo -> photoWriter.markDeleted(photo.id, at = entry.record.updatedAt)?.let { removed += photo.id } }
        addPhotos(entry, changes.photos.new)
        return Written.WRITTEN
    }

    /** Stores [new] as photos of [entry], with its time, in the transaction of the caller. */
    private suspend fun addPhotos(entry: EntryEntity, new: List<NewFile>) = new.forEachIndexed { position, photo ->
        photoWriter.create(photo.id, at = entry.record.updatedAt) { fields, number ->
            checked(PhotoEntity(fields, number, entry.record.id, position, photo.size, photo.wrappedKey))
        }
    }

    private suspend fun wipeRemoved(removed: List<String>): List<String> = try {
        inTransaction { removed.filter { wipePhoto(it) } }
    } catch (_: SQLException) {
        // The Save is written. The next start wipes them.
        emptyList()
    }

    /** **Delete** in the form: the entry [id], and its shown photos with its time. Null if it is deleted already. */
    suspend fun deleteEntry(id: String): Undo? = reminders.following(began = clock.nowMillis()) { moved ->
        inTransaction { markDeleted(id, photos.timesOfEntry(id), moved)?.let { Undo(thing = null, listOf(it)) } }
    }.also { if (it != null) changed() }

    /**
     * **Delete thing**: the thing [id], each entry of [counted] that is
     * still shown in it, and their shown photos. An entry that came into the
     * thing after the question counted stays, and shows in Other
     * (docs/apps/repairs/spec.md, "A thing", point 7). Null if the thing is
     * deleted already: then nothing is deleted.
     */
    suspend fun deleteThing(id: String, counted: Set<String>): Undo? = reminders.following(began = clock.nowMillis()) { moved ->
        inTransaction {
            val times = photos.timesOfThing(id).groupBy { it.entryId }
            val thing = thingWriter.markDeleted(id) ?: return@inTransaction null
            val own = entries.shownOf(id).filter { it.id in counted }
            Undo(Undo.Step(id, thing.changeNumber), own.mapNotNull { markDeleted(it.id, times[it.id].orEmpty(), moved) })
        }
    }.also { if (it != null) changed() }

    private suspend fun markDeleted(id: String, own: List<PhotoTime>, moved: MovedNextOnes): Undo.DeletedEntry? {
        val entry = entryWriter.markDeleted(id, notBefore = after(own)) ?: return null
        if (nextOneOf(entry) != null) moved[id] = null
        val steps = own.mapNotNull { photo ->
            photoWriter.markDeleted(photo.id, at = entry.record.updatedAt)?.let { Undo.Step(photo.id, it.changeNumber) }
        }
        return Undo.DeletedEntry(Undo.Step(id, entry.changeNumber), steps)
    }

    /**
     * **Undo**: brings back each record of [undo] that is still as its delete
     * left it, an entry before its photos, and the photos with the entry's
     * new time. A photo comes back only to a shown entry, also to one that
     * sync brought back meanwhile. A next one reminds only if it is still to
     * come now.
     */
    suspend fun undo(undo: Undo) {
        val hasWritten = reminders.following(began = clock.nowMillis(), comingBack = { nextOnesOf(undo) }) {
            inTransaction {
                val isThingBack = undo.thing?.let { isUntouched(it) && thingWriter.restore(it.id) != null } ?: false
                undo.entries.count { bringBack(it) } > 0 || isThingBack
            }
        }
        if (hasWritten) changed()
    }

    private suspend fun isUntouched(step: Undo.Step): Boolean = things.find(step.id)?.changeNumber == step.change

    /** The next ones of the entries that [undo] brings back. */
    private suspend fun nextOnesOf(undo: Undo): Map<String, NextOne> = undo.entries.mapNotNull { deleted ->
        val (id, change) = deleted.step.id to deleted.step.change
        entries.find(id)?.takeIf { it.changeNumber == change }?.let(::nextOneOf)?.let { id to it }
    }.toMap()

    private suspend fun bringBack(deleted: Undo.DeletedEntry): Boolean {
        val stored = entries.find(deleted.step.id) ?: return false
        val own = deleted.photos.mapNotNull { step -> photos.find(step.id)?.takeIf { it.changeNumber == step.change && it.record.isDeleted } }
        val notBefore = after(own.map { PhotoTime(it.record.id, it.entryId, it.record.updatedAt) })
        val entry = when {
            stored.changeNumber == deleted.step.change -> entryWriter.restore(stored.record.id, notBefore)
            // It is shown again already, without the photos that this delete took.
            !stored.record.isDeleted && own.isNotEmpty() -> entryWriter.update(stored.record.id, notBefore) { it.withPhotoChange() }
            else -> null
        } ?: return false
        own.forEach { photoWriter.restore(it.record.id, at = entry.record.updatedAt) }
        return true
    }

    /**
     * Wipes each record of [undo] that is still as its delete left it, once
     * the Undo has ended. A photo that came to such an entry meanwhile and is
     * older than it goes with it. [whenWiped] runs last in the transaction:
     * from then on nothing can bring the records back. Then the streams of
     * the wiped photos go, and the write-ahead file is cut.
     */
    suspend fun wipe(undo: Undo, whenWiped: () -> Unit = {}): Unit = withContext(NonCancellable) {
        var records = 0
        val streams = inTransaction {
            val gone = mutableListOf<String>()
            undo.thing?.let { if (isUntouched(it) && wipeThing(it.id)) records++ }
            undo.entries.forEach { deleted ->
                val isOver = entries.find(deleted.step.id)?.changeNumber == deleted.step.change
                if (isOver && wipeEntry(deleted.step.id)) records++
                deleted.photos.filter { photos.find(it.id)?.changeNumber == it.change && wipePhoto(it.id) }.mapTo(gone) { it.id }
                if (isOver) gone += deleteWithTheirEntries(photos.leftByEntry(deleted.step.id))
            }
            whenWiped()
            gone
        }
        if (records > 0 || streams.isNotEmpty()) changed()
        files.removeStreams(streams)
        writeAhead.checkpointOrRetry()
    }

    /**
     * Wipes every deleted record that still has content, but those of an
     * open Undo, [openUndo]. Deletes and wipes each photo that its deleted
     * and wiped entry left behind. Removes the streams that nothing needs,
     * and cuts the write-ahead file, also after a refusal of the database:
     * an earlier wipe may have left something in it ("Deleting and the
     * wipe", point 4). It runs at each start, before a backup and after a
     * restore. False if a stream or the file could not be cleared now.
     */
    suspend fun sweep(openUndo: Set<String> = emptySet()): Boolean = withContext(NonCancellable) {
        val areStreamsGone = try {
            val wiped = inTransaction {
                things.deletedWithContent().count { it !in openUndo && wipeThing(it) } +
                    entries.deletedWithContent().count { it !in openUndo && wipeEntry(it) } +
                    photos.deletedWithContent().count { it !in openUndo && wipePhoto(it) } +
                    deleteWithTheirEntries(photos.leftByTheirEntries()).size
            }
            if (wiped > 0) changed()
            files.removeUnneeded()
        } catch (refused: SQLException) {
            writeAhead.checkpointOrRetry()
            throw refused
        }
        writeAhead.checkpointOrRetry() && areStreamsGone
    }

    private suspend fun wipeThing(id: String): Boolean = thingWriter.wipe(id, RepairsRules::wiped) != null

    private suspend fun wipeEntry(id: String): Boolean = entryWriter.wipe(id, RepairsRules::wiped) != null

    private suspend fun wipePhoto(id: String): Boolean = photoWriter.wipe(id, RepairsRules::wiped) != null

    /** Deletes and wipes [left], each with the time of its entry (ADR 0046). The `id`s of those it wrote. */
    private suspend fun deleteWithTheirEntries(left: List<PhotoTime>): List<String> =
        left.filter { photoWriter.deleteAndWipeAt(it.id, it.updatedAt, RepairsRules::wiped) != null }.map { it.id }

    private suspend fun shownThings(): List<Thing> = things.shown().map { Thing(it.record.id, it.record.createdAt, it.name) }

    private suspend fun shownThing(id: String): Thing? =
        things.find(id)?.takeUnless { it.record.isDeleted }?.let { Thing(id, it.record.createdAt, it.name) }

    private suspend fun shownEntry(id: String): Entry? = entries.find(id)?.takeUnless { it.record.isDeleted }?.let { row ->
        Entry(id, contentOf(row), photos.shownOfEntry(id).map { Photo(it.id, it.size) })
    }

    private suspend fun <T> inTransaction(write: suspend () -> T): T = withContext(NonCancellable) { database.withWriteTransaction<T> { write() } }

    private companion object {
        fun contentOf(row: EntryEntity) = EntryContent(
            thingId = row.thingId,
            kind = EntryKind.of(row.kind),
            title = row.title,
            day = dateOf(row.day),
            cost = costOf(row.costMinor, row.currency),
            note = row.note,
            next = nextOneOf(row),
        )

        fun nextOneOf(row: EntryEntity): NextOne? = nextOneOf(row.nextDay, row.nextMinute)

        fun rowOf(content: EntryContent, fields: RecordFields, number: Long, photoChanges: Int) = EntryEntity(
            fields,
            number,
            thingId = content.thingId,
            kind = content.kind.stored,
            title = content.title,
            day = content.day.toStored(),
            costMinor = content.cost?.minor,
            currency = content.cost?.currency.orEmpty(),
            note = content.note,
            photoChanges = photoChanges,
            nextDay = content.next?.day?.toStored(),
            nextMinute = content.next?.minute,
        )

        /** [row] with these changes, but for the photos. */
        fun EntryChanges.applyTo(row: EntryEntity): EntryEntity = row.copy(
            thingId = if (thingId != null) thingId.value else row.thingId,
            kind = if (kind != null) kind.value.stored else row.kind,
            title = if (title != null) title.value else row.title,
            day = if (day != null) day.value.toStored() else row.day,
            costMinor = if (cost != null) cost.value?.minor else row.costMinor,
            currency = if (cost != null) cost.value?.currency.orEmpty() else row.currency,
            note = if (note != null) note.value else row.note,
            nextDay = if (next != null) next.value?.day?.toStored() else row.nextDay,
            nextMinute = if (next != null) next.value?.minute else row.nextMinute,
        )

        fun LocalDate.toStored(): Int = Math.toIntExact(toEpochDay())

        /** After its last number, `photoChanges` starts again: only that it changes counts. */
        fun EntryEntity.withPhotoChange(): EntryEntity = copy(photoChanges = if (photoChanges == Int.MAX_VALUE) 0 else photoChanges + 1)

        /** The first time that is later than each of [photos], or the last one a record can have. With no photo, the clock decides alone. */
        fun after(photos: List<PhotoTime>): Long =
            photos.maxOfOrNull { it.updatedAt }?.let { minOf(it + 1, RecordTimes.LAST_MILLIS) } ?: RecordWriter.NO_TIME

        fun checked(row: ThingEntity): ThingEntity = row.also { require(RepairsRules.isWithinLimits(it)) { "A thing outside its limits" } }

        fun checked(row: EntryEntity): EntryEntity = row.also { require(RepairsRules.isWithinLimits(it)) { "An entry outside its limits" } }

        fun checked(row: PhotoEntity): PhotoEntity = row.also { require(RepairsRules.isWithinLimits(it)) { "A photo outside its limits" } }
    }
}

/** The day that is stored as [stored]. */
internal fun dateOf(stored: Int): LocalDate = LocalDate.ofEpochDay(stored.toLong())

/** The cost from its two columns, or null for none. */
internal fun costOf(minor: Long?, currency: String): Money? = minor?.let { Money(it, currency) }

/** The next one from its two columns, or null for none. */
internal fun nextOneOf(day: Int?, minute: Int?): NextOne? = if (day == null || minute == null) null else NextOne(dateOf(day), minute)
