package app.shkriuss.feature.repairs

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
import app.shkriuss.core.data.BackupTake
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.RepairsDatabase
import app.shkriuss.feature.repairs.data.ThingEntity
import java.io.IOException
import kotlinx.coroutines.sync.withLock

/**
 * What Repairs says about its backups, beside its records and its photos
 * (docs/apps/repairs/spec.md, "Backup contents").
 */
class RepairsBackup(
    repository: RepairsRepository,
    turns: UndoTurns,
    camera: PhotoCamera,
    keyMove: FileKeyMove,
    look: FilesLook,
) : AppBackup {
    /** The dialogs count the entries, and the photos beside them: "It holds 120 entries and 85 photos." */
    override val countedType: String = EntryEntity.TABLE

    /**
     * Repairs stores photos. Only [FileKeyMove] ends a pending move of the
     * file keys, once every photo has its key sealed again. Then every photo
     * on the phone is read to its end and checked, which waits while Repairs
     * is locked or not on the screen.
     */
    override val files: BackupFiles = BackupFiles.Stored(moveFileKeys = { keyMove.run() }, lookAtFiles = look::run)

    /**
     * The sweep of every start, in a turn of the snackbar, so that no Undo is
     * made or written meanwhile, and the removal of the pictures that the
     * camera left, also after a sweep that could not remove everything. If
     * any of it could not be done now, no backup is made ("A write fails").
     */
    override val wipe: BackupWipe = BackupWipe.BeforeEach {
        val isSwept = turns.inTurn { openUndo -> repository.sweep(openUndo) }
        camera.removeLeftCaptures() && isSwept
    }
}

/**
 * The records and the photos of Repairs in a backup and out of one
 * (docs/apps/repairs/spec.md, "Backup contents"): three record types, named
 * after their tables, and the stream of each photo, byte for byte as it is
 * stored, under the `id` of its photo. The key of a photo is only in its
 * record, wrapped. [RepairsBackupCodec] has the bytes of the records.
 *
 * [list] is one snapshot of every record, deleted ones too, a page of
 * [RECORDS_AT_A_TIME] at a time. A photo whose entry is not on this phone,
 * which only sync can bring, stays out with its stream. The streams follow
 * that [look] lets into a backup, and the others are counted. The new photos
 * of an open form have no record, so they are not in it.
 *
 * [restore] takes the records in one write transaction. At the first thing
 * that this version cannot read it throws [UnreadableBackupException], and
 * nothing changes. Of two versions of a record the newer edit stays, and
 * with the same `updatedAt` the stored one. What follows, in this order,
 * finds the records written, and a stop at any point loses none of them:
 *
 * 1. The [reminders] of the entries whose next one is another than before.
 * 2. The streams move in, for the photos that have no good one here.
 * 3. [afterRestore], the sweep of every start, which must catch what the
 *    database refuses.
 *
 * If a photo that is still shown did not get its stream, [restore] throws
 * [FilesNotMovedInException] at its end. Restoring the same backup again
 * brings the stream.
 */
class RepairsBackupContent(
    private val database: RepairsDatabase,
    private val photoFiles: PhotoFiles,
    private val clock: Clock,
    ids: IdSource,
    private val look: FilesLook,
    private val reminders: NextOneWrites,
    private val afterRestore: suspend () -> Unit,
) : BackupContent {
    private val entries = database.entries()
    private val photos = database.photos()

    // takeFromBackup keeps the record fields that it is given: the clock and the source of IDs are never used for it.
    private val thingWriter = RecordWriter(database, database.things(), clock, ids)
    private val entryWriter = RecordWriter(database, entries, clock, ids)
    private val photoWriter = RecordWriter(database, photos, clock, ids)
    private val store = photoFiles.store

    override val dataVersion: Int = DATA_VERSION

    /** No stream is removed while it runs. A stream never changes, so each one below is the one of its record in the snapshot. */
    override suspend fun list(into: BackupSink) = photoFiles.removals.withLock {
        val shown = database.withReadTransaction {
            // In the read that gives the records: a deleted one that still has its content must not get into the backup.
            val notWiped = listOf(database.things().deletedWithContent(), entries.deletedWithContent(), photos.deletedWithContent())
            if (notWiped.any { it.isNotEmpty() }) throw NotWipedException()
            eachRecord(database.things()::changedSince) { into.record(RepairsBackupCodec.encode(it)) }
            eachRecord(entries::changedSince) { into.record(RepairsBackupCodec.encode(it)) }
            eachRecord(photos::changedSinceOfStoredEntries) { into.record(RepairsBackupCodec.encode(it)) }
            photos.ofStoredEntries()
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

    override fun checker(dataVersion: Int): BackupChecker = RepairsBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = RepairsBackupChecks(from.dataVersion)
        val sizes = reminders.following(began = clock.nowMillis()) { moved ->
            database.withWriteTransaction {
                from.forEachRecord { take(checks.take(it), moved) }
                sizesOfWhatMayMoveIn(from, checks)
            }
        }
        val notMovedIn = moveStreamsIn(from, sizes)
        afterRestore()
        if (notMovedIn.any { needsItsStream(it) }) throw FilesNotMovedInException()
    }

    /** Writes [row], unless the stored one is as new. [moved] gets the entry if its next one is another than before, or it comes back. */
    private suspend fun take(row: Record<*>, moved: MovedNextOnes) {
        when (row) {
            is ThingEntity -> thingWriter.takeFromBackup(row)
            is EntryEntity -> {
                val before = entries.find(row.record.id)?.remindsOf()
                val now = row.remindsOf()
                if (entryWriter.takeFromBackup(row) == BackupTake.TAKEN && now != before) moved[row.record.id] = now
            }
            is PhotoEntity -> photoWriter.takeFromBackup(row)
            else -> error("Repairs has only the three record types")
        }
    }

    /** The next one that this entry reminds of: a deleted one reminds of none. */
    private fun EntryEntity.remindsOf(): NextOne? = if (record.isDeleted) null else nextOneOf(nextDay, nextMinute)

    /**
     * Checks every File entry of [from], after all its records are taken.
     * Gives the size of each photo whose stream may move in, by its `id`: the
     * photo is not deleted now, and the stream is as long as its record says.
     *
     * Which version of the record won does not matter. An **Undo** writes the
     * record of a photo again, but the photo and its key never change, so the
     * stream under its `id` is always the same picture.
     */
    private suspend fun sizesOfWhatMayMoveIn(from: CheckedBackup, checks: RepairsBackupChecks): Map<String, Long> {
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
     * Moves in each stream of [from] whose photo is in [sizes] and has no
     * good one here. What cannot move, or is not reached because the streams
     * of the backup cannot be listed, stays as after a stop: the photo shows
     * "Not on this phone" or "This photo is damaged".
     *
     * Gives the `id`s of those photos, but not of one whose stream in the
     * backup is damaged too: restoring it again would bring nothing better.
     */
    private suspend fun moveStreamsIn(from: CheckedBackup, sizes: Map<String, Long>): Set<String> {
        if (sizes.isEmpty()) return emptySet()
        val damagedInBoth = mutableSetOf<String>()
        return photoFiles.removals.withLock {
            try {
                from.forEachFile { file ->
                    val size = sizes[file.id] ?: return@forEachFile
                    if (!mayReplaceWhatIsHere(file, size, damagedInBoth)) return@forEachFile
                    moveIn(file, size)
                }
            } catch (_: IOException) {
                // What was not reached is named below.
            }
            sizes.filter { (id, size) -> !store.mayBeWhole(id, size) || (look.isFoundDamaged(id) && id !in damagedInBoth) }.keys
        }
    }

    /**
     * True if the stream [file] of a photo of [size] bytes is to move in: none
     * of the right length is here, or a read found the one here damaged and
     * [file] is certainly whole. A fault of the storage that passed can have
     * made it look damaged, so it goes for nothing less. One that is damaged
     * too goes into [damagedInBoth].
     */
    private suspend fun mayReplaceWhatIsHere(file: CheckedFile, size: Long, damagedInBoth: MutableSet<String>): Boolean {
        if (!store.mayBeWhole(file.id, size)) return true
        if (store.isWhole(file.id, size) && !look.isFoundDamaged(file.id)) return false
        val isWhole = look.isWholeCopy(file.id, size, file::open)
        if (isWhole == false) damagedInBoth += file.id
        return isWhole == true
    }

    /** Moves [file] in by a rename. If that works, or a stream of the right length is there now in the place of none, what a read found before no longer counts. */
    private fun moveIn(file: CheckedFile, size: Long) {
        val wasMissing = !store.mayBeWhole(file.id, size)
        var isRenamed = false
        try {
            store.moveIn(file.id) { target ->
                file.moveTo(target)
                isRenamed = true
            }
        } catch (_: IOException) {
            // As a stop before this move: the record is there, its stream is not yet.
        }
        if (isRenamed || (wasMissing && store.isWhole(file.id, size))) look.streamMovedIn(file.id)
    }

    /**
     * True if the photo [id] is still not deleted after the sweep. A read
     * that fails counts as true: the restore did change Repairs, and a second
     * one does no harm.
     */
    private suspend fun needsItsStream(id: String): Boolean = try {
        photos.find(id)?.record?.isDeleted == false
    } catch (_: SQLException) {
        true
    }

    /** The data version, and the size of a page of records. */
    companion object {
        /** The data version that Repairs writes and reads. A new code in the table of currencies raises it (docs/apps/repairs/spec.md, "Money", point 4). */
        const val DATA_VERSION: Int = 1

        /** How many records of one table a backup reads at a time. An entry can have about 8,500 bytes. */
        const val RECORDS_AT_A_TIME: Int = 500
    }
}

/**
 * Every check that a restore makes before it writes, for a backup of the
 * data version [dataVersion]. The check of a backup makes the same ones, so
 * a restore takes every backup that the check took. Each refuses with
 * [UnreadableBackupException] (docs/apps/repairs/spec.md, "Backup contents",
 * point 2).
 */
internal class RepairsBackupChecks(dataVersion: Int) : BackupChecker {
    private val seen = listOf(ThingEntity.TABLE, EntryEntity.TABLE, PhotoEntity.TABLE).associateWith { HashSet<String>() }

    /** The entries that the photos of the backup name. */
    private val entriesOfPhotos = HashSet<String>()

    /** How long the stream of each photo is that may have one. A wiped photo has none. */
    private val streamLengths = HashMap<String, Long>()
    private val files = HashSet<String>()

    init {
        if (dataVersion != RepairsBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** The thing, the entry or the photo that [record] holds. */
    fun take(record: BackupRecord): Record<*> {
        val ofItsType = seen[record.type] ?: throw UnreadableBackupException("a record of the type ${record.type}")
        // Of two records with one ID only one would stay, although the question counted both.
        if (!ofItsType.add(record.fields.id)) throw UnreadableBackupException("a record ID is there twice")
        return RepairsBackupCodec.decode(record).also { row ->
            if (row is PhotoEntity) {
                entriesOfPhotos += row.entryId
                if (row.size > 0) streamLengths[row.record.id] = StreamLength.of(row.size)
            }
        }
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) {
        val expected = streamLengths[id] ?: throw UnreadableBackupException("a file of no photo, or of a wiped one")
        if (length != expected) throw UnreadableBackupException("a file of another length than its photo says")
        if (!files.add(id)) throw UnreadableBackupException("a file is there twice")
    }

    override fun end() {
        // No entry is ever removed, so the backup of a photo holds its entry, deleted or not.
        if (!seen.getValue(EntryEntity.TABLE).containsAll(entriesOfPhotos)) {
            throw UnreadableBackupException("a photo whose entry is not in the backup")
        }
    }
}
