package app.shkriuss.feature.drive

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.core.photos.files.FileNames
import app.shkriuss.core.photos.files.FileTypes
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.photos.files.TrashAge
import app.shkriuss.feature.drive.data.DriveDatabase
import app.shkriuss.feature.drive.data.FileEntity
import app.shkriuss.feature.drive.data.FolderEntity
import app.shkriuss.feature.drive.data.SizeOfFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** What the record of a picked file says, but for its key and its size ([DriveRepository.addFile]). */
class PickedRecord(
    /** The folder that was open when it was picked, or [FIRST_LEVEL]. */
    val folderId: String,
    /** Its name ([FileNames.ofPicked]). */
    val name: String,
    /** Its type ([FileTypes.ofPicked]). */
    val mimeType: String,
    /** When the original last changed, or null. */
    val modifiedAt: Long?,
)

/** What **Save** in the dialog of a name did (docs/apps/drive/spec.md, "Naming"). */
enum class NameSaved {
    /** The name is stored, or there was nothing to change. */
    DONE,

    /** "This folder already has an item with this name." */
    TAKEN,

    /** "Drive keeps 5,000 folders." */
    TOO_MANY,

    /** "Folders go 20 levels deep. Choose another place." */
    TOO_DEEP,

    /** The item, or the folder that the new one was to be in, is not shown any more. */
    IS_GONE,
}

/** What **Move here** did (docs/apps/drive/spec.md, "Moving"). */
sealed interface Moved {
    /** [items] are in the new place now: "3 items moved to Trips". Those that were there already, or went away, are not counted. */
    data class Done(val items: Int) : Moved

    /** "Folders go 20 levels deep. Choose another place." Nothing moved. */
    data object TooDeep : Moved

    /** "Could not change your files. Try again.": the place went away, or is in what was to move. Nothing moved. */
    data object PlaceIsGone : Moved
}

/** What **Restore** did: "Restored to Trips". */
data class Restored(
    /** How many items came back. */
    val items: Int,
    /** The name of the folder that all of them are in, empty for the first level, or null if they are in several. */
    val place: String?,
)

/**
 * The folders and the records of the files. Every write goes through a
 * `RecordWriter` (docs/architecture/data.md) and never holds a value
 * outside the limits ([DriveRules]). Each action is one transaction
 * (docs/apps/drive/spec.md, "Stopped between two writes"), and looks there
 * at what is stored by then: a press can come late.
 *
 * Nothing deletes a record without wiping it in the same transaction ("The
 * trash", point 6).
 *
 * A write that began runs to its end, also when its caller is cancelled.
 * One that the database refuses throws an `android.database.SQLException`,
 * and nothing of the action is written.
 */
class DriveRepository(
    private val database: DriveDatabase,
    private val clock: Clock,
    ids: IdSource,
    /** The streams of the files. */
    store: StreamStore,
    /** Where a checkpoint that could not finish is tried again, so that no caller waits. None: it waits for the next erase or start. */
    background: CoroutineScope? = null,
    checkpoint: suspend () -> Boolean = { database.checkpoint() },
    wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val folders = database.folders()
    private val fileRows = database.files()
    private val folderWriter = RecordWriter(database, folders, clock, ids)
    private val fileWriter = RecordWriter(database, fileRows, clock, ids)
    private val writeAhead = WriteAheadFile(background, checkpoint, wait)

    /** The streams and the keys of the files, for `core/photos`, and the file that is being added. */
    val files: DriveFiles = DriveFiles(database, fileWriter, store, writeAhead)

    /** Set once Room failed to start to watch the tables: no read could follow a write from then on ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives, and again after each write. A read that fails
     * gives its failure and is tried again until it works.
     */
    private fun <T> reads(read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(FolderEntity.TABLE, FileEntity.TABLE)
            .readEach { database.withReadTransaction { read() } }
            .startedAgain(cannotWatch) { folders.tryTables() }

    /** What the folder [id] shows, or the [FIRST_LEVEL] ([reads]). Null once it is not shown any more: then it closes. */
    fun folder(id: String): Flow<Result<OpenFolder?>> = reads {
        val tree = foldersNow()
        if (!tree.isShown(id)) return@reads null
        val counts = FileCounts(tree, fileRows.totalsByFolder())
        OpenFolder(
            path = tree.pathOf(id),
            folders = tree.shownInside(id).map { FolderInside(it, tree.shownInside(it.id).size + counts.shownIn(it.id)) },
            files = headsOf(id).filter { it.trashedAt == null },
        )
    }

    /** The file [id] and where it shows ([reads]). Null once it is not shown any more: then its view closes. */
    fun file(id: String): Flow<Result<ShownFile?>> = reads {
        val tree = foldersNow()
        fileRows.head(id)?.takeIf { it.trashedAt == null }?.let { ShownFile(it, tree.placeIn(it.folderId)) }?.takeIf { tree.isShown(it.place) }
    }

    /** Every item, for a search and the details of one ([reads]). */
    fun everyItem(): Flow<Result<EveryItem>> = reads { EveryItem(foldersNow(), fileRows.heads()) }

    /** What was moved to the trash itself, in no order ([reads]). */
    fun trash(): Flow<Result<List<TrashedItem>>> = reads {
        val tree = foldersNow()
        val counts = FileCounts(tree, fileRows.totalsByFolder())
        tree.all.mapNotNull { folder ->
            folder.trashedAt?.let { TrashedItem(folder.id, folder.name, it, mimeType = null, counts.allIn(folder.id)) }
        } + fileRows.trashedHeads().mapNotNull { file ->
            file.trashedAt?.let { TrashedItem(file.id, file.name, it, file.mimeType, FileTotals(1, file.size)) }
        }
    }

    /** How many files are shown and in the trash, and their bytes ([reads]). */
    fun totals(): Flow<Result<DriveTotals>> = reads { FileCounts(foldersNow(), fileRows.totalsByFolder()).driveTotals() }

    /** True if Drive holds as many files as it takes: nothing more is added. */
    suspend fun isFull(): Boolean = fileRows.liveCount() >= DriveLimits.MOST_FILES

    /**
     * Writes the record of [file], whose stream is stored ("Adding files",
     * point 7). If the folder it was picked in is in the trash by now, or
     * gone, it comes to the first level. A taken name gets a number. False,
     * and nothing written, if [isFull] by now: the caller drops the file.
     */
    suspend fun addFile(file: NewFile, picked: PickedRecord): Boolean {
        val isAdded = writing {
            if (isFull()) return@writing false
            val tree = foldersNow()
            val place = if (tree.isShown(picked.folderId)) picked.folderId else FIRST_LEVEL
            val name = DriveNames.free(picked.name, isFile = true, taken = takenNames(tree, place))
            fileWriter.create(file.id) { fields, number ->
                allowed(
                    FileEntity(
                        fields,
                        number,
                        folderId = place,
                        name = name,
                        mimeType = picked.mimeType,
                        size = file.size,
                        modifiedAt = picked.modifiedAt,
                        trashedAt = null,
                        wrappedKey = file.wrappedKey,
                    ),
                )
            }
            true
        }
        if (isAdded) files.recordWritten(file)
        return isAdded
    }

    /**
     * Flushes the database to storage, with a checkpoint. Until then a
     * write is only in the write-ahead file, so a power loss could take the
     * record of an added file, and the next start would remove its stream.
     * False if it could not finish now.
     */
    suspend fun flush(): Boolean = writeAhead.tryCheckpoint()

    /** **Save** in "New folder": a folder [name] in the folder [place], or on the [FIRST_LEVEL]. */
    suspend fun addFolder(place: String, name: String): NameSaved = writing {
        val tree = foldersNow()
        when {
            !tree.isShown(place) -> NameSaved.IS_GONE
            NameText.keyOf(name) in takenNames(tree, place) -> NameSaved.TAKEN
            folders.liveCount() >= DriveLimits.MOST_FOLDERS -> NameSaved.TOO_MANY
            tree.levelOf(place) >= DriveLimits.MOST_LEVELS -> NameSaved.TOO_DEEP
            else -> {
                folderWriter.create { fields, number -> allowed(FolderEntity(fields, number, parentId = place, name = name, trashedAt = null)) }
                NameSaved.DONE
            }
        }
    }

    /** **Save** in "Rename" of the shown item [id]. A name that did not change writes nothing. */
    suspend fun rename(id: String, name: String): NameSaved = writing {
        val tree = foldersNow()
        val item = shownItem(id, tree) ?: return@writing NameSaved.IS_GONE
        // Another item can have this very name, from a restore, and only the capitals of its own can change.
        val others = namesIn(tree, item.place).map(NameText::keyOf) - NameText.keyOf(item.name)
        when {
            name == item.name -> NameSaved.DONE
            NameText.keyOf(name) in others -> NameSaved.TAKEN
            else -> NameSaved.DONE.also { change(item, name = name) }
        }
    }

    /**
     * **Move here**: the shown items [ids] into the folder [target], or to
     * the [FIRST_LEVEL], all or none. A taken name gets a number. Nothing
     * else changes its place ([keepTops]).
     */
    suspend fun move(ids: Collection<String>, target: String): Moved = writing {
        val tree = foldersNow()
        val items = ids.mapNotNull { shownItem(it, tree) }.filter { it.place != target }
        val moving = items.filter { it.isFolder }.map { it.id }.toSet()
        when {
            !tree.isShown(target) || tree.pathOf(target).any { it.id in moving } -> Moved.PlaceIsGone
            moving.any { tree.levelOf(target) + tree.levelsOf(it, without = moving) > DriveLimits.MOST_LEVELS } -> Moved.TooDeep
            else -> {
                val taken = takenNames(tree, target).toMutableSet()
                items.forEach { change(it, place = target, name = freeName(it, taken)) }
                keepTops(tree, moving)
                Moved.Done(items.size)
            }
        }
    }

    /**
     * **Move to trash**: the shown items [ids] get the time of now, and
     * nothing else changes. Of an item and a folder above it, only the
     * folder gets the time. Null if none of them is shown any more.
     */
    suspend fun moveToTrash(ids: Collection<String>): TrashUndo? = writing {
        val tree = foldersNow()
        val items = ids.mapNotNull { shownItem(it, tree) }
        val chosen = items.map { it.id }.toSet()
        val now = clock.nowMillis().coerceIn(0, RecordTimes.LAST_MILLIS)
        val outer = items.filter { item -> tree.pathOf(item.place).none { it.id in chosen } }
        outer.associate { it.id to change(it, trashedAt = now) }.ifEmpty { null }?.let(::TrashUndo)
    }

    /** **Undo** of [moveToTrash]: takes each item out again whose change number is still the one it got there. A name that was taken meanwhile gets a number. */
    suspend fun undo(undo: TrashUndo): Unit = writing {
        val tree = foldersNow()
        val taken = TakenNames(tree)
        undo.changes.forEach { (id, change) ->
            val item = trashedItem(id, tree)?.takeIf { it.changeNumber == change } ?: return@forEach
            change(item, trashedAt = null, name = freeName(item, taken.of(item.place)))
        }
    }

    /**
     * **Restore**: takes the items [ids] out of the trash, each with all
     * that is in it ("Trash", point 5). One whose folder is in the trash or
     * gone comes to the first level. Nothing else changes its place
     * ([keepTops]). Null if none of them is there any more.
     */
    suspend fun restore(ids: Collection<String>): Restored? = writing {
        val tree = foldersNow()
        val taken = TakenNames(tree)
        val items = ids.mapNotNull { trashedItem(it, tree) }
        val restored = items.map { it.id }.toSet()
        // A folder that is restored with them shows again, whatever is above it: if that does not show, it comes to the first level.
        fun showsAgain(place: String) = tree.pathOf(place).takeLastWhile { it.id !in restored }.all { it.trashedAt == null }
        val places = items.map { item ->
            val place = if (showsAgain(item.place)) item.place else FIRST_LEVEL
            change(item, place = place.takeIf { it == FIRST_LEVEL }, trashedAt = null, name = freeName(item, taken.of(place)))
            place
        }
        if (items.isEmpty()) return@writing null
        keepTops(tree, items.filterIndexed { at, _ -> places[at] == FIRST_LEVEL }.map { it.id })
        Restored(items.size, places.distinct().singleOrNull()?.let { tree[it]?.name.orEmpty() })
    }

    /** The files that [erase] would erase now: "This erases 214 files, 3.2 GB." */
    suspend fun filesToErase(ids: Set<String>): FileTotals = database.withReadTransaction {
        filesIn(erased(foldersNow()) { id, _ -> id in ids }).let { all -> FileTotals(all.size, all.sumOf { it.size }) }
    }

    /**
     * **Erase**: the items [ids] that are still in the trash, with
     * everything that is in them now, also what was moved there by itself.
     * One transaction deletes and wipes the records. Then the streams go,
     * and the write-ahead file is cut. It cannot be undone.
     */
    suspend fun erase(ids: Set<String>): Unit = eraseEach { id, _ -> id in ids }

    /** Erases what was moved to the trash at least 30 days before [time]. What the clock put into the future stays. */
    suspend fun eraseOlder(time: Long): Unit = eraseEach { _, trashedAt -> time - trashedAt >= TrashAge.MILLIS }

    private suspend fun eraseEach(which: (id: String, trashedAt: Long) -> Boolean) = withContext(NonCancellable) {
        val gone = writing {
            val items = erased(foldersNow(), which)
            val files = filesIn(items).map { it.id }
            files.forEach { fileWriter.markDeleted(it)?.also { _ -> fileWriter.wipe(it, DriveRules::wiped) } }
            items.folders.forEach { folderWriter.markDeleted(it)?.also { _ -> folderWriter.wipe(it, DriveRules::wiped) } }
            files.takeIf { it.isNotEmpty() || items.folders.isNotEmpty() }
        } ?: return@withContext
        files.removeStreamsOf(gone)
        writeAhead.checkpointOrRetry()
    }

    /** What is to be erased: whole folders, and single files. */
    private class Erased(val folders: Set<String>, val files: List<SizeOfFile>)

    private suspend fun erased(tree: Folders, which: (id: String, trashedAt: Long) -> Boolean) = Erased(
        tree.all.filter { folder -> folder.trashedAt?.let { which(folder.id, it) } == true }.flatMap { tree.withAllIn(it.id) }.map { it.id }.toSet(),
        fileRows.trashedHeads().filter { file -> file.trashedAt?.let { which(file.id, it) } == true }.map { SizeOfFile(it.id, it.size) },
    )

    private suspend fun filesIn(items: Erased): Set<SizeOfFile> = items.folders.flatMapTo(items.files.toMutableSet()) { fileRows.sizesIn(it) }

    /**
     * Removes every stream that no file needs, and cuts the write-ahead
     * file ("The trash", point 7). It runs at every start, before a backup
     * and after a restore. False if a stream could not be removed now, or
     * the file not be cut.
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

    private suspend fun foldersNow() = Folders(folders.live())

    private suspend fun headsOf(place: String) = if (place == FIRST_LEVEL) fileRows.headsOnFirstLevel() else fileRows.headsIn(place)

    /** The names of the items in [place] that were not moved to the trash themselves. */
    private suspend fun namesIn(tree: Folders, place: String): List<String> =
        tree.shownInside(place).map { it.name } +
            if (place == FIRST_LEVEL) fileRows.namesOnFirstLevel() else fileRows.namesIn(place)

    private suspend fun takenNames(tree: Folders, place: String): Set<String> = namesIn(tree, place).mapTo(HashSet(), NameText::keyOf)

    /** The taken names of each place, read once for all items that come there in one action. */
    private inner class TakenNames(private val tree: Folders) {
        private val inEach = mutableMapOf<String, MutableSet<String>>()

        suspend fun of(place: String): MutableSet<String> = inEach.getOrPut(place) { takenNames(tree, place).toMutableSet() }
    }

    /** The name that [item] gets in a place whose names are [taken], which then holds it too. */
    private fun freeName(item: StoredItem, taken: MutableSet<String>): String =
        DriveNames.free(item.name, isFile = !item.isFolder, taken).also { taken += NameText.keyOf(it) }

    /** A file or a folder, as it is stored now. */
    private class StoredItem(val id: String, val changeNumber: Long, val isFolder: Boolean, val name: String, val place: String, val trashedAt: Long?)

    private suspend fun storedItem(id: String, tree: Folders): StoredItem? = if (tree[id] != null) {
        folders.find(id)?.let { StoredItem(id, it.changeNumber, isFolder = true, it.name, tree.placeOf(id), it.trashedAt) }
    } else {
        fileRows.find(id)?.takeIf { it.record.deletedAt == null }?.let {
            StoredItem(id, it.changeNumber, isFolder = false, it.name, tree.placeIn(it.folderId), it.trashedAt)
        }
    }

    private suspend fun shownItem(id: String, tree: Folders) = storedItem(id, tree)?.takeIf { it.trashedAt == null && tree.isShown(it.place) }

    /** The item [id], if it was moved to the trash itself. */
    private suspend fun trashedItem(id: String, tree: Folders) = storedItem(id, tree)?.takeIf { it.trashedAt != null }

    /**
     * Writes what changes of [item]: its [name], the [place] it names, or
     * when it was [trashedAt]. With no [place] it goes on naming the one it
     * names, also one that is not there. Its new change number.
     */
    private suspend fun change(item: StoredItem, name: String = item.name, place: String? = null, trashedAt: Long? = item.trashedAt): Long {
        val written = if (item.isFolder) {
            folderWriter.update(item.id) { allowed(it.copy(name = name, parentId = place ?: it.parentId, trashedAt = trashedAt)) }
        } else {
            fileWriter.update(item.id) { allowed(it.copy(name = name, folderId = place ?: it.folderId, trashedAt = trashedAt)) }
        }
        return checkNotNull(written) { "It was read in this transaction" }.changeNumber
    }

    /**
     * Writes the first level into the top of each ring that one of the
     * folders [moved] left ("Where an item shows", point 5). Else it would
     * move into one of them with everything in it, also into the trash,
     * though nobody asked for it. [tree] is from before the move.
     */
    private suspend fun keepTops(tree: Folders, moved: Collection<String>) {
        moved.mapNotNull { tree.topOfRing(it)?.id }.distinct().filter { it !in moved }.forEach { top ->
            storedItem(top, tree)?.let { change(it, place = FIRST_LEVEL) }
        }
    }

    private suspend fun <T> writing(write: suspend () -> T): T = withContext(NonCancellable) { database.withWriteTransaction<T> { write() } }

    private companion object {
        /** [row], checked last: nothing outside the limits is ever written. The text says nothing of what it holds. */
        fun allowed(row: FolderEntity): FolderEntity = row.also { require(DriveRules.isAllowed(it)) { "A folder outside its limits" } }

        fun allowed(row: FileEntity): FileEntity = row.also { require(DriveRules.isAllowed(it)) { "A file outside its limits" } }
    }
}
