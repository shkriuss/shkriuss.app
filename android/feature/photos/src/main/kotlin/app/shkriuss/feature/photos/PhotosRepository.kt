package app.shkriuss.feature.photos

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.photos.files.TrashAge
import app.shkriuss.feature.photos.data.AlbumEntity
import app.shkriuss.feature.photos.data.AlbumPhotoEntity
import app.shkriuss.feature.photos.data.AlbumSquare
import app.shkriuss.feature.photos.data.PhotoEntity
import app.shkriuss.feature.photos.data.PhotoSquare
import app.shkriuss.feature.photos.data.PhotosDatabase
import app.shkriuss.feature.photos.data.TrashedPhoto
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * The records of the photos, the albums, and which photo is in which. Every
 * write goes through a `RecordWriter` (docs/architecture/data.md) and never
 * holds a value outside the limits ([PhotosRules]). Each action is one
 * transaction (docs/apps/photos/spec.md, "Stopped between two writes"), and
 * looks there at what is stored by then: a press can come late.
 *
 * Nothing deletes a record without wiping it in the same transaction.
 *
 * A write that began runs to its end, also when its caller is cancelled.
 * One that the database refuses throws an `android.database.SQLException`,
 * and nothing of the action is written.
 */
class PhotosRepository(
    private val database: PhotosDatabase,
    private val clock: Clock,
    ids: IdSource,
    /** The streams of the photos. */
    store: StreamStore,
    /** Where a checkpoint that could not finish is tried again, so that no caller waits. None: it waits for the next erase or start. */
    background: CoroutineScope? = null,
    checkpoint: suspend () -> Boolean = { database.checkpoint() },
    wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val photos = database.photos()
    private val albums = database.albums()
    private val entries = database.entries()
    private val photoWriter = RecordWriter(database, photos, clock, ids)
    private val albumWriter = RecordWriter(database, albums, clock, ids)
    private val entryWriter = RecordWriter(database, entries, clock, ids)
    private val writeAhead = WriteAheadFile(background, checkpoint, wait)

    /** The streams and the keys of the photos, for `core/photos`, and the photo that is being added. */
    val files: PhotoFiles = PhotoFiles(database, photoWriter, store, writeAhead)

    /** Set once Room failed to start to watch the tables: no read could follow a write from then on ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives, and again after each write to one of [tables]. A
     * read that fails gives its failure and is tried again until it works.
     */
    private fun <T> reads(vararg tables: String, read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(*tables)
            .readEach { database.withReadTransaction { read() } }
            .startedAgain(cannotWatch) { photos.tryTables() }

    /** Every shown photo, the latest first ([reads]). [PhotoDays] puts them under their days. */
    fun timeline(): Flow<Result<List<PhotoSquare>>> = reads(PhotoEntity.TABLE) { photos.shown() }

    /** What the album [id] shows ([reads]). Null once it is not there any more: then it closes. */
    fun album(id: String): Flow<Result<OpenAlbum?>> = reads(PhotoEntity.TABLE, AlbumEntity.TABLE, AlbumPhotoEntity.TABLE) {
        albums.nameOf(id)?.let { OpenAlbum(it, photos.shownIn(id)) }
    }

    /** Every album, in no order ([reads]). [AlbumOrder] puts them in order. */
    fun albums(): Flow<Result<List<AlbumSquare>>> = reads(PhotoEntity.TABLE, AlbumEntity.TABLE, AlbumPhotoEntity.TABLE) { albums.squares() }

    /** The photo [id] with its albums, for the open photo and its **Details** ([reads]). Null once it is erased. */
    fun photo(id: String): Flow<Result<OpenPhoto?>> = reads(PhotoEntity.TABLE, AlbumEntity.TABLE, AlbumPhotoEntity.TABLE) {
        photos.head(id)?.let { OpenPhoto(it, albums.namesOf(id)) }
    }

    /** What is in the trash, the latest trashed first ([reads]). */
    fun trash(): Flow<Result<List<TrashedPhoto>>> = reads(PhotoEntity.TABLE) { photos.trashed() }

    /** How many photos and videos are shown and in the trash, and their bytes ([reads]). */
    fun totals(): Flow<Result<PhotosTotals>> = reads(PhotoEntity.TABLE) { PhotosTotals.of(photos.totals()) }

    /** True if Photos holds as many photos as it takes: nothing more is added. */
    suspend fun isFull(): Boolean = photos.liveCount() >= PhotosLimits.MOST_PHOTOS

    /**
     * Writes the record of [file], whose stream is stored, and its entry in
     * the album that was open ("Adding photos and videos", point 6). If that
     * album is gone by now, the photo is added without it. False, and nothing
     * written, if [isFull] by now: the caller drops the file.
     */
    suspend fun addPhoto(file: NewFile, picked: PickedPhoto): Boolean {
        val isAdded = writing {
            if (isFull()) return@writing false
            photoWriter.create(file.id) { fields, number ->
                allowed(
                    PhotoEntity(
                        fields,
                        number,
                        name = picked.name,
                        mimeType = picked.mimeType,
                        size = file.size,
                        takenAt = picked.taken.at,
                        takenFrom = picked.taken.from.stored,
                        trashedAt = null,
                        wrappedKey = file.wrappedKey,
                    ),
                )
            }
            if (picked.albumId != null && isAlbum(picked.albumId)) addEntry(picked.albumId, file.id)
            true
        }
        if (isAdded) files.recordWritten(file)
        return isAdded
    }

    /**
     * The shown photos that can be the same as a file of [size] bytes, the
     * first that was added first. If the file holds the time [timeInFile], a
     * picture that holds another one is not among them: raw pictures of one
     * camera can all have the same size, and each would be read.
     */
    suspend fun shownLike(size: Long, timeInFile: Long?): List<String> = photos.shownLike(size, timeInFile)

    /**
     * Takes the photo [id] in place of a picked file with the same bytes, and
     * puts it into the album [albumId] that was open, if that is still there
     * ("An exact copy", point 2). False, and nothing written, if the photo is
     * not shown any more: then the file is no copy of anything.
     */
    suspend fun takeInstead(id: String, albumId: String?): Boolean = writing {
        if (!photos.isShown(id)) return@writing false
        if (albumId != null && isAlbum(albumId)) putInto(albumId, listOf(id))
        true
    }

    /**
     * Flushes the database to storage, with a checkpoint. Until then a
     * write is only in the write-ahead file, so a power loss could take the
     * record of an added photo, and the next start would remove its stream.
     * False if it could not finish now.
     */
    suspend fun flush(): Boolean = writeAhead.tryCheckpoint()

    /** **Save** in "New album". */
    suspend fun addAlbum(name: String): AlbumSaved = writing {
        val there = albums.names()
        when {
            there.any { NameText.keyOf(it.name) == NameText.keyOf(name) } -> AlbumSaved.Taken
            there.size >= PhotosLimits.MOST_ALBUMS -> AlbumSaved.TooMany
            else -> AlbumSaved.Done(albumWriter.create { fields, number -> allowed(AlbumEntity(fields, number, name)) }.record.id)
        }
    }

    /** **Save** in "Rename" of the album [id]. A name that did not change writes nothing. */
    suspend fun renameAlbum(id: String, name: String): AlbumSaved = writing {
        val there = albums.names()
        val now = there.find { it.id == id }?.name
        when {
            now == null -> AlbumSaved.IsGone
            now == name -> AlbumSaved.Done(id)
            there.any { it.id != id && NameText.keyOf(it.name) == NameText.keyOf(name) } -> AlbumSaved.Taken
            else -> AlbumSaved.Done(id).also { albumWriter.update(id) { allowed(it.copy(name = name)) } }
        }
    }

    /** **Delete album**: deletes and wipes the album [id] and its entries, for good. Its photos stay. */
    suspend fun deleteAlbum(id: String): Unit = withContext(NonCancellable) {
        val isDeleted = writing {
            entries.of(id).forEach { entryWriter.deleteAndWipe(it.id, PhotosRules::wiped) }
            albumWriter.deleteAndWipe(id, PhotosRules::wiped)
        }
        if (isDeleted) writeAhead.checkpointOrRetry()
    }

    /**
     * A tap on an album in **Add to album**: puts the photos [ids] into the
     * album [albumId]. One that is there already gets no second entry. Null,
     * and nothing written, if the album is gone: "Could not change your
     * photos. Try again."
     */
    suspend fun addToAlbum(albumId: String, ids: Collection<String>): AddedToAlbum? = writing {
        val name = albums.nameOf(albumId) ?: return@writing null
        val shown = ids.toSet().filter { photos.isShown(it) }
        val added = putInto(albumId, shown)
        AddedToAlbum(name, added, wereThere = shown.size - added)
    }

    /**
     * **Remove from album**: deletes and wipes every entry of the photos
     * [ids] in the album [albumId]. The photos themselves stay. Null if none
     * of them was in it. Its snackbar shows at once: the write-ahead file is
     * cut only when its **Undo** ends ([cutWriteAheadFile]), since that can
     * write the whole database anew.
     */
    suspend fun removeFromAlbum(albumId: String, ids: Collection<String>): PhotosUndo.Removal? = writing {
        val chosen = ids.toSet()
        val name = albums.nameOf(albumId) ?: return@writing null
        val gone = entries.of(albumId).filter { it.photoId in chosen }
        gone.forEach { entryWriter.deleteAndWipe(it.id, PhotosRules::wiped) }
        gone.mapTo(LinkedHashSet()) { it.photoId }.ifEmpty { null }?.let { PhotosUndo.Removal(albumId, name, it) }
    }

    /** Takes what was wiped out of the files of the database. If that cannot finish now, it is tried again. */
    suspend fun cutWriteAheadFile() {
        writeAhead.checkpointOrRetry()
    }

    /**
     * **OK** in **Change time**: the photo [id] has the date and the minute of
     * [chosen] from now on. At the same time of another day its seconds stay,
     * so that the photos of one minute keep their order. What it has already
     * is not written.
     */
    suspend fun changeTime(id: String, chosen: LocalDateTime): Unit = writing {
        val start = requireNotNull(ClockTime.of(chosen.truncatedTo(ChronoUnit.MINUTES))) { "The picker offers no such date" }
        photoWriter.update(id) {
            val isSameTimeOfDay = Math.floorMod(it.takenAt - start, DAY) < MINUTE
            val at = if (isSameTimeOfDay) start + Math.floorMod(it.takenAt, MINUTE) else start
            if (at == it.takenAt) it else allowed(it.copy(takenAt = at, takenFrom = TakenFrom.USER.stored))
        }
    }

    /** **Use the time in the photo**: the photo [id] has the time [at] again, which was read from it. */
    suspend fun useTimeInPhoto(id: String, at: Long): Unit = writing {
        photoWriter.update(id) { allowed(it.copy(takenAt = at, takenFrom = TakenFrom.PHOTO.stored)) }
    }

    /**
     * **Move to trash**: the shown photos [ids] get the time of now, and
     * nothing else changes. Their entries in albums stay. Null if none of
     * them is shown any more.
     */
    suspend fun moveToTrash(ids: Collection<String>): PhotosUndo.Trashing? = writing {
        val now = clock.nowMillis().coerceIn(0, RecordTimes.LAST_MILLIS)
        val changes = ids.toSet().filter { photos.isShown(it) }.associateWith { changeTrashed(it, now) }
        changes.ifEmpty { null }?.let(PhotosUndo::Trashing)
    }

    /** The **Undo** of what gave [undo]: what changed meanwhile, or is gone, stays as it is. */
    suspend fun undo(undo: PhotosUndo): Unit = writing {
        when (undo) {
            is PhotosUndo.Trashing -> undo.changes.forEach { (id, change) ->
                if (photos.find(id)?.takeIf { it.changeNumber == change }?.trashedAt != null) changeTrashed(id, null)
            }
            // A photo that is in the trash by now is still there, and is in its albums again when it is restored.
            is PhotosUndo.Removal -> if (isAlbum(undo.albumId)) putInto(undo.albumId, undo.photos.filter { photos.isHere(it) })
        }
    }

    /** **Restore**: takes the photos [ids] out of the trash. They are on their days and in their albums again. How many came back. */
    suspend fun restore(ids: Collection<String>): Int = writing { inTrash(ids).onEach { changeTrashed(it.id, null) }.size }

    /** What [erase] would erase now: "This erases 2 photos and 1 video, 24 MB." */
    suspend fun toErase(ids: Collection<String>): PhotosCount = database.withReadTransaction {
        inTrash(ids).fold(PhotosCount()) { sum, photo -> sum + PhotosCount.of(photo) }
    }

    /**
     * **Erase**: the photos [ids] that are still in the trash. One
     * transaction deletes and wipes their records and all their entries in
     * albums. Then the streams go, and the write-ahead file is cut. It cannot
     * be undone.
     */
    suspend fun erase(ids: Collection<String>): Unit = eraseEach { inTrash(ids) }

    /** Erases what was moved to the trash at least 30 days before [now]. What the clock put into the future stays. */
    suspend fun eraseOlder(now: Long): Unit = eraseEach { photos.trashed().filter { now - it.trashedAt >= TrashAge.MILLIS } }

    private suspend fun eraseEach(which: suspend () -> List<TrashedPhoto>) = withContext(NonCancellable) {
        val gone = writing {
            which().map { it.id }.onEach { id ->
                entries.idsOfPhoto(id).forEach { entryWriter.deleteAndWipe(it, PhotosRules::wiped) }
                photoWriter.deleteAndWipe(id, PhotosRules::wiped)
            }
        }
        if (gone.isEmpty()) return@withContext
        files.removeStreamsOf(gone)
        writeAhead.checkpointOrRetry()
    }

    /**
     * Removes every stream that no photo needs, and cuts the write-ahead
     * file. It runs at every start, before a backup and after a restore.
     * False if a stream could not be removed now, or the file not be cut.
     */
    suspend fun sweep(): Boolean = withContext(NonCancellable) {
        val areRemoved = try {
            files.removeUnneeded()
        } catch (refused: SQLException) {
            // What an earlier erase cleared can still be in the file.
            writeAhead.checkpointOrRetry()
            throw refused
        }
        writeAhead.checkpointOrRetry() && areRemoved
    }

    private suspend fun isAlbum(id: String): Boolean = albums.nameOf(id) != null

    /** Gives each photo of [ids] an entry in the album [albumId], unless it has one. How many got one. */
    private suspend fun putInto(albumId: String, ids: Collection<String>): Int {
        val there = entries.of(albumId).mapTo(HashSet()) { it.photoId }
        return ids.filterNot { it in there }.onEach { addEntry(albumId, it) }.size
    }

    private suspend fun addEntry(albumId: String, photoId: String) {
        entryWriter.create { fields, number -> allowed(AlbumPhotoEntity(fields, number, albumId, photoId)) }
    }

    /** The photos of [ids] that are in the trash. */
    private suspend fun inTrash(ids: Collection<String>): List<TrashedPhoto> = ids.toSet().let { chosen -> photos.trashed().filter { it.id in chosen } }

    /** Moves the photo [id] into the trash or out of it. Its new change number. */
    private suspend fun changeTrashed(id: String, trashedAt: Long?): Long =
        checkNotNull(photoWriter.update(id) { allowed(it.copy(trashedAt = trashedAt)) }) { "It was read in this transaction" }.changeNumber

    /** Deletes the record [id] and wipes it. False if it is deleted or not stored. */
    private suspend fun <T : Record<T>> RecordWriter<T>.deleteAndWipe(id: String, wiped: (T) -> T): Boolean {
        if (markDeleted(id) == null) return false
        wipe(id, wiped)
        return true
    }

    private suspend fun <T> writing(write: suspend () -> T): T = withContext(NonCancellable) { database.withWriteTransaction<T> { write() } }

    private companion object {
        const val MINUTE = 60_000L
        const val DAY = 24 * 60 * MINUTE

        /** [row], checked last: nothing outside the limits is ever written. The text says nothing of what it holds. */
        fun allowed(row: PhotoEntity): PhotoEntity = row.also { require(PhotosRules.isAllowed(it)) { "A photo outside its limits" } }

        fun allowed(row: AlbumEntity): AlbumEntity = row.also { require(PhotosRules.isAllowed(it)) { "An album outside its limits" } }

        fun allowed(row: AlbumPhotoEntity): AlbumPhotoEntity = row.also { require(PhotosRules.isAllowed(it)) { "An entry outside its limits" } }
    }
}
