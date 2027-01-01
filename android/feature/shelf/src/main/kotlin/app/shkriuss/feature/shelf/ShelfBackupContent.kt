package app.shkriuss.feature.shelf

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.AppBackup
import app.shkriuss.core.backup.BackupChecker
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupFiles
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.BackupWipe
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.backup.FilesNotMovedInException
import app.shkriuss.core.backup.NotWipedException
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PlaceEntity
import app.shkriuss.feature.shelf.data.ShelfDatabase
import java.io.IOException
import kotlinx.coroutines.sync.withLock

/**
 * What Shelf says about its backups, beside its records and photos
 * (docs/apps/shelf/spec.md, "As in the other apps" and "Backup contents").
 */
class ShelfBackup(
    repository: ShelfRepository,
    turns: UndoTurns,
    camera: PhotoCamera,
    keyMove: FileKeyMove,
    look: FilesLook,
) : AppBackup {
    /** The dialogs count the items, and beside them the photos: "It holds 240 items and 310 photos." Places are not named. */
    override val countedType: String = ItemEntity.TABLE

    /**
     * Shelf stores photos, so only [FileKeyMove] ends a pending move of the
     * file keys, once every photo key is sealed again. Then every photo on
     * the phone is read to its end and checked, which waits while Shelf is
     * locked or not on the screen.
     */
    override val files: BackupFiles = BackupFiles.Stored(moveFileKeys = { keyMove.run() }, lookAtFiles = look::run)

    /**
     * The sweep of every start, in a turn of the snackbar, so that no Undo
     * is made or written meanwhile. Then the capture files go that the
     * camera left. If the database refuses the sweep, or a file or the
     * checkpoint could not be done now, no backup is made ("A write fails").
     */
    override val wipe: BackupWipe = BackupWipe.BeforeEach {
        val isSwept = turns.inTurn { openUndo -> repository.sweep(openUndo) }
        camera.removeLeftCaptures() && isSwept
    }
}

/**
 * The records and photos of Shelf in a backup and out of one
 * (docs/apps/shelf/spec.md, "Backup contents"): three record types, named
 * after their tables, and the stream of each photo, byte for byte as it is
 * stored, under the photo's `id`. [ShelfBackupCodec] has the bytes of the
 * records.
 *
 * [list] is one snapshot of every record, deleted ones too. It gives a page
 * of [RECORDS_AT_A_TIME] records before it reads the next. A photo whose
 * item is not on this phone, which only sync can bring, is left out: a
 * restore refuses a photo without its item. After the records come the
 * streams that [look] lets into a backup. The others are counted as left
 * out, and their records are in it all the same.
 *
 * [restore] takes the records in one write transaction. At the first thing
 * that this version cannot read it throws [UnreadableBackupException], and
 * nothing changes. Of two versions of a record the newer edit stays, and
 * with the same `updatedAt` the stored one. Then the streams move in for the
 * photos that have no whole one here, and last comes [afterRestore], the
 * sweep of every start, which must catch what the database refuses: the
 * records are written by then.
 */
class ShelfBackupContent(
    private val database: ShelfDatabase,
    private val photoFiles: PhotoFiles,
    clock: Clock,
    ids: IdSource,
    private val look: FilesLook,
    private val afterRestore: suspend () -> Unit,
) : BackupContent {
    private val photos = database.photos()
    private val store = photoFiles.store

    // takeFromBackup keeps the record fields that it is given: the clock and the source of IDs are never used for it.
    private val placeWriter = RecordWriter(database, database.places(), clock, ids)
    private val itemWriter = RecordWriter(database, database.items(), clock, ids)
    private val photoWriter = RecordWriter(database, photos, clock, ids)

    override val dataVersion: Int = DATA_VERSION

    /** No stream goes while this runs, so each that it gives is still the one that its record describes. */
    override suspend fun list(into: BackupSink) = photoFiles.removals.withLock {
        val shown = database.withReadTransaction {
            // In the read that gives the records: a deleted one that still has its content must not get into the backup.
            val notWiped = listOf(database.places().deletedNotWipedIds(), database.items().deletedNotWipedIds(), photos.deletedNotWipedIds())
            if (notWiped.any { it.isNotEmpty() }) throw NotWipedException()
            eachRecord(database.places()::changedSince) { into.record(ShelfBackupCodec.encode(it)) }
            eachRecord(database.items()::changedSince) { into.record(ShelfBackupCodec.encode(it)) }
            eachRecord(photos::changedSinceOfStoredItems) { into.record(ShelfBackupCodec.encode(it)) }
            photos.sizesOfStoredItems()
        }
        val whole = shown.filter { look.mayGoIntoABackup(it.id, it.size) }
        into.filesLeftOut((shown.size - whole.size).toLong())
        into.fileBytes(whole.sumOf { StreamLength.of(it.size) })
        whole.forEach { photo -> look.open(photo.id).use { into.file(photo.id, StreamLength.of(photo.size), it) } }
    }

    private suspend fun <T : Record<T>> eachRecord(changedSince: suspend (after: Long, limit: Int) -> List<T>, give: suspend (T) -> Unit) {
        var after = BEFORE_FIRST_CHANGE
        do {
            val page = changedSince(after, RECORDS_AT_A_TIME)
            page.forEach { give(it) }
            page.lastOrNull()?.let { after = it.changeNumber }
        } while (page.size == RECORDS_AT_A_TIME)
    }

    override fun checker(dataVersion: Int): BackupChecker = ShelfBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = ShelfBackupChecks(from.dataVersion)
        val sizes = database.withWriteTransaction {
            from.forEachRecord { take(checks.take(it)) }
            sizesOfPhotosWithAStream(from, checks)
        }
        val notMovedIn = moveStreamsIn(from, sizes)
        afterRestore()
        if (notMovedIn.any { needsItsStream(it) }) throw FilesNotMovedInException()
    }

    private suspend fun take(row: Record<*>) {
        when (row) {
            is PlaceEntity -> placeWriter.takeFromBackup(row)
            is ItemEntity -> itemWriter.takeFromBackup(row)
            is PhotoEntity -> photoWriter.takeFromBackup(row)
            else -> error("take gives only the three record types")
        }
    }

    /**
     * Ends the [checks], inside the transaction of the restore. Then the
     * size of each photo whose stream may move in, by `id`: the photo is not
     * deleted, and the stream is as long as its stored record says. It does
     * not matter whose record won: an Undo makes the record of a photo
     * newer, and its key and its bytes never change.
     */
    private suspend fun sizesOfPhotosWithAStream(from: CheckedBackup, checks: ShelfBackupChecks): Map<String, Long> {
        val lengths = HashMap<String, Long>()
        from.forEachFile { file ->
            checks.file(file.id, file.length)
            lengths[file.id] = file.length
        }
        checks.end()
        return buildMap {
            lengths.forEach { (id, length) ->
                val photo = photos.find(id)?.takeUnless { it.record.isDeleted }
                if (photo != null && StreamLength.of(photo.size) == length) put(id, photo.size)
            }
        }
    }

    /**
     * Moves the streams of the photos in [sizes] in, each by a rename, where
     * the phone has no whole one. Returns the photos that still need theirs:
     * restoring the same backup again brings it ("Stopped between two
     * writes", a restore).
     */
    private suspend fun moveStreamsIn(from: CheckedBackup, sizes: Map<String, Long>): Set<String> {
        if (sizes.isEmpty()) return emptySet()
        // Damaged here and in this backup too: restoring it again brings nothing better.
        val damagedInBoth = HashSet<String>()
        return photoFiles.removals.withLock {
            try {
                from.forEachFile { file -> sizes[file.id]?.let { size -> moveIn(file, size, damagedInBoth) } }
            } catch (_: IOException) {
                // What was not reached stays out, as after a stop.
            }
            sizes.filter { (id, size) -> !store.mayBeWhole(id, size) || (look.isFoundDamaged(id) && id !in damagedInBoth) }.keys
        }
    }

    private suspend fun moveIn(file: CheckedFile, size: Long, damagedInBoth: MutableSet<String>) {
        val wasMissing = !store.mayBeWhole(file.id, size)
        if (!wasMissing && !mayReplaceWhatIsHere(file, size, damagedInBoth)) return
        var isRenamed = false
        try {
            store.moveIn(file.id) { target ->
                file.moveTo(target)
                isRenamed = true
            }
        } catch (_: IOException) {
            // As a stop between the transaction and the moves.
        }
        // The stream can be in also when what follows its rename failed.
        if (isRenamed || (wasMissing && store.isWhole(file.id, size))) look.streamMovedIn(file.id)
    }

    /**
     * True if the stream here was found damaged, or cannot be looked at now,
     * and that of the backup, [file], is certainly whole. A backup can hold
     * damaged bytes, and what a read met here may have been a fault that
     * passes: so what is here goes only for a copy that was read to its end.
     */
    private suspend fun mayReplaceWhatIsHere(file: CheckedFile, size: Long, damagedInBoth: MutableSet<String>): Boolean {
        if (store.isWhole(file.id, size) && !look.isFoundDamaged(file.id)) return false
        val isWhole = look.isWholeCopy(file.id, size, file::open)
        if (isWhole == false) damagedInBoth += file.id
        return isWhole == true
    }

    /**
     * True unless the photo [id] is deleted by now, as by the sweep with its
     * item: then a second restore brings nothing. If that cannot be read it
     * is true too. The records are restored, so the end of the restore must
     * not say that nothing changed.
     */
    private suspend fun needsItsStream(id: String): Boolean = try {
        photos.find(id)?.record?.isDeleted == false
    } catch (_: SQLException) {
        true
    }

    /** The data version, and the size of a page of records. */
    companion object {
        /** The data version that Shelf writes and reads. */
        const val DATA_VERSION: Int = 1

        /** How many records of one table a backup reads at a time. An item can take about 4,900 bytes. */
        const val RECORDS_AT_A_TIME: Int = 500
    }
}

/**
 * Every check that a restore makes before it writes, for a backup of the
 * data version [dataVersion]. The check of a backup makes the same ones, so
 * a restore takes every backup that the check took.
 */
internal class ShelfBackupChecks(dataVersion: Int) : BackupChecker {
    private val seen = listOf(PlaceEntity.TABLE, ItemEntity.TABLE, PhotoEntity.TABLE).associateWith { HashSet<String>() }

    /** The items that the photos name. */
    private val itemsOfPhotos = HashSet<String>()

    /** How long the stream of each photo is that is not wiped, by its `id`. */
    private val streamLengths = HashMap<String, Long>()

    /** The photos whose stream came. */
    private val files = HashSet<String>()

    init {
        if (dataVersion != ShelfBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** The place, the item or the photo that [record] holds. */
    fun take(record: BackupRecord): Record<*> {
        val ofItsType = seen[record.type] ?: throw UnreadableBackupException("a record of the type ${record.type}")
        // Of two records with one ID only one would stay, although the question counted both.
        if (!ofItsType.add(record.fields.id)) throw UnreadableBackupException("a record ID is there twice")
        return ShelfBackupCodec.decode(record).also { row ->
            if (row is PhotoEntity) {
                itemsOfPhotos += row.itemId
                if (row.size > 0) streamLengths[record.fields.id] = StreamLength.of(row.size)
            }
        }
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) {
        val expected = streamLengths[id] ?: throw UnreadableBackupException("a file of no photo, or of a wiped one")
        if (length != expected) throw UnreadableBackupException("a file that is not as long as its photo says")
        if (!files.add(id)) throw UnreadableBackupException("a file is there twice")
    }

    override fun end() {
        // A deleted item stays as a wiped record, so the item of every photo is in the backup. An item may name a place that is not.
        if (!seen.getValue(ItemEntity.TABLE).containsAll(itemsOfPhotos)) throw UnreadableBackupException("a photo whose item is not in the backup")
    }
}
