package app.shkriuss.feature.meals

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
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.PhotoEntity
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.UUID
import kotlinx.coroutines.sync.withLock

/**
 * What Meals says about its backups, beside its records and its photos
 * (docs/apps/meals/spec.md, "Backup contents"). Its wipe before a backup
 * is the sweep of [repository], which waits its turn of the snackbar
 * ([turns]), and the removal of the photos that [camera] left; the move of
 * its photo keys is [keyMove]; and [look] looks at every photo.
 */
class MealsBackup(
    repository: MealsRepository,
    turns: UndoTurns,
    camera: PhotoCamera,
    keyMove: FileKeyMove,
    look: FilesLook,
) : AppBackup {
    /** The dialogs count the meals. The photos are counted beside them. */
    override val countedType: String = MealEntity.TABLE

    /**
     * Meals stores photos. Only [FileKeyMove] ends a pending move of the
     * file keys, once every photo key is sealed again (spec, "Before the
     * recovery key: the file key move"). Then every photo on the phone is
     * read to its end and checked ([FilesLook]), which waits while Meals is
     * locked or not on the screen.
     */
    override val files: BackupFiles = BackupFiles.Stored(moveFileKeys = { keyMove.run() }, lookAtFiles = look::run)

    /**
     * Before a backup, Meals wipes every deleted record that is not wiped
     * yet, removes the streams that no record needs and checkpoints the
     * write-ahead file, as at every start, and removes the capture files
     * that were left, also if a part of the sweep could not be done. If any
     * of it could not be done now, no backup is made (spec, "Backup
     * contents", point 1, and "A write fails").
     */
    override val wipe: BackupWipe = BackupWipe.BeforeEach {
        val swept = repository.sweep(turns)
        camera.removeLeftCaptures() && swept
    }
}

/**
 * Meals' records and photos in a backup and out of one
 * (docs/apps/meals/spec.md, "Backup contents"). Data version 1: two record
 * types, `meal` and `photo`, named after their tables, and the stream of
 * each photo, byte for byte as it is stored, under its photo's `id`. A
 * photo's key is only in its record, wrapped.
 *
 * Writing ([list]) is one snapshot: one read transaction gives every
 * record of both tables, deleted ones too, and the list of photos. The
 * records are read and given to the backup a page at a time
 * ([MealLimits.MEALS_AT_A_TIME], [MealLimits.PHOTOS_AT_A_TIME]), in the
 * order of their change numbers. A photo whose meal is not on this phone,
 * which only sync can bring, is left out with its stream: a restore
 * refuses a photo without its meal. The streams of the photos of that read
 * that are not deleted and are whole on the phone follow, and the rest are
 * counted as left out: a stream that is missing or of another length, and
 * one that was found damaged or could not be read
 * ([FilesLook.mayGoIntoABackup]). No stream is removed while it runs: it
 * holds `MealsRepository.streams`. The wipe of the deleted records and the
 * look through every photo come before it ([MealsBackup]). A deleted
 * record that still holds content stops it with [NotWipedException], so a
 * backup never holds deleted content. New photos of an open form have no
 * record, so they are not in it.
 *
 * Reading ([restore]) takes the records in one write transaction through
 * `RecordWriter.takeFromBackup`, and stops with [UnreadableBackupException]
 * at the first thing this version cannot read. Then the transaction rolls
 * back and nothing changes. After it, the streams move in for the photos
 * that have no whole one here, also when the stored record was newer and
 * stayed: **Undo** makes a photo's record newer, and its key and its bytes
 * never change. A stream that a read found damaged is not whole. Which ones
 * come is told to [streamsCome] in the transaction, so that a stop of the
 * app before they are in loses nothing. Each that
 * moved in is told to [look], so that damage a read found in the stream
 * before no longer counts. Then [afterRestore] runs the sweep of every
 * start: deleted records are wiped, the photos of deleted and wiped meals
 * go with their meal's time, and streams that no record needs go (spec,
 * "Backup contents", point 3). If the stream of a photo did not move in,
 * the sweep still runs, and then [restore] throws
 * [FilesNotMovedInException] if that photo is still not deleted: a photo
 * that the sweep deleted with its meal needs no stream. Those photos show
 * "Not on this phone" or "This photo is damaged" (spec, "A write fails").
 *
 * The check of a backup runs the same checks of the records and the File
 * entries as the restore, and writes nothing ([checker]).
 */
class MealsBackupContent(
    private val database: MealsDatabase,
    private val repository: MealsRepository,
    clock: Clock,
    ids: IdSource,
    private val look: FilesLook,
    private val streamsCome: suspend (fileIds: Set<String>) -> Unit = {},
    private val afterRestore: suspend () -> Unit = {},
) : BackupContent {
    // takeFromBackup keeps the record fields it is given; the clock and the ID source are never used for it.
    private val meals = RecordWriter(database, database.meals(), clock, ids)
    private val photos = RecordWriter(database, database.photos(), clock, ids)
    private val store = repository.store

    override val dataVersion: Int = DATA_VERSION

    override suspend fun list(into: BackupSink) = repository.streams.withLock {
        // One snapshot: every row is read in one read transaction. A stream never changes, and none is removed while
        // this holds the lock, so each stream below is the file its record describes.
        val shown = database.withReadTransaction {
            val unwiped = database.meals().deletedNotWipedIds().isNotEmpty() || database.photos().deletedNotWipedIds().isNotEmpty()
            if (unwiped) throw NotWipedException()
            eachRecord(database.meals()::changedSince, MealLimits.MEALS_AT_A_TIME) { into.record(MealsBackupCodec.encode(it)) }
            // A photo whose meal is not on this phone, which only sync brings, stays out: a restore refuses it.
            eachRecord(database.photos()::changedSinceWithMeal, MealLimits.PHOTOS_AT_A_TIME) { into.record(MealsBackupCodec.encode(it)) }
            database.photos().shownSizes()
        }
        val whole = shown.filter { look.mayGoIntoABackup(it.id, it.size) }
        // Not on this phone, damaged or not to be read: its record is in the backup, its stream is not (spec, "Backup contents", point 1).
        into.filesLeftOut((shown.size - whole.size).toLong())
        into.fileBytes(whole.sumOf { StreamLength.of(it.size) })
        whole.forEach { photo ->
            look.open(photo.id).use { into.file(photo.id, StreamLength.of(photo.size), it) }
        }
    }

    /**
     * Gives every record that [changedSince] reads to [action], deleted
     * ones too, in the order of their change numbers. A page of [pageSize]
     * records is given before the next is read, so only a few are in
     * memory.
     */
    private suspend fun <T : Record<T>> eachRecord(
        changedSince: suspend (afterChangeNumber: Long, limit: Int) -> List<T>,
        pageSize: Int,
        action: suspend (T) -> Unit,
    ) {
        var after = BEFORE_FIRST_CHANGE
        do {
            val page = changedSince(after, pageSize)
            page.forEach { action(it) }
            page.lastOrNull()?.let { after = it.changeNumber }
        } while (page.size == pageSize)
    }

    override fun checker(dataVersion: Int): BackupChecker = MealsBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = MealsBackupChecks(from.dataVersion)
        val notMovedIn = try {
            // The streams that will move in are named inside the transaction: whoever sees the records sees that too.
            val moveIn = database.withWriteTransaction {
                takeRecords(from, checks).also {
                    store.movingIn = needTheirStream(it)
                    streamsCome(store.movingIn)
                }
            }
            moveStreamsIn(from, moveIn)
        } finally {
            store.movingIn = emptySet()
        }
        afterRestore()
        // A photo that the sweep deleted with its meal needs no stream, and a second restore would bring none.
        if (notMovedIn.any { needsItsStream(it) }) throw FilesNotMovedInException()
    }

    /**
     * True if the photo [id] is not deleted after the sweep, so that
     * restoring the same backup again brings its stream. A read that fails
     * counts as true: the restore did change Meals, so its ending must not
     * say that nothing changed, and a second restore does no harm.
     */
    private suspend fun needsItsStream(id: String): Boolean = try {
        database.photos().find(id)?.record?.isDeleted == false
    } catch (_: SQLException) {
        true
    }

    /**
     * Takes every record of [from] and checks every File entry through
     * [checks], inside the restore's transaction. Returns the size of each
     * photo whose stream may move in, whichever record won: it is not
     * deleted after the transaction, and the stream is as long as the
     * stored record says.
     */
    private suspend fun takeRecords(from: CheckedBackup, checks: MealsBackupChecks): Map<String, Long> {
        from.forEachRecord { record ->
            when (val row = checks.take(record)) {
                is MealEntity -> meals.takeFromBackup(row)
                is PhotoEntity -> photos.takeFromBackup(row)
                else -> error("take gives only the two record types")
            }
        }
        val staged = HashMap<String, Long>()
        from.forEachFile { file ->
            checks.file(file.id, file.length)
            staged[file.id] = file.length
        }
        checks.end()
        return staged.mapNotNull { (id, length) ->
            // A photo's `id` has one key and one content for good, so the backup's stream is the photo's, also when the stored
            // record is newer: Undo writes the record again, never the photo.
            val stored = database.photos().find(id)
            val mayMove = stored != null && !stored.record.isDeleted && length == StreamLength.of(stored.size)
            if (mayMove) id to stored.size else null
        }.toMap()
    }

    /** The `id` of each photo of [moveIn] whose stream a restore replaces, or brings: it is not whole here, or was found damaged. */
    private fun needTheirStream(moveIn: Map<String, Long>): Set<String> =
        moveIn.filterNot { (id, size) -> store.isWhole(id, size) && !look.isFoundDamaged(id) }.keys

    /**
     * Moves in, by a rename, each stream of [moveIn] that is not whole on
     * the phone: none there, or one of another length, which the staged one
     * replaces, or one that a read found damaged, if the staged one is
     * whole (docs/apps/notes/spec.md, "After a restore", point 1). A rename
     * that fails, or a list of the staged streams that cannot be read,
     * leaves those photos as a stop would: they show "Not on this phone",
     * or "This photo is damaged", and restoring the same backup again
     * brings them (spec, "Stopped between two writes", a restore). Returns
     * the `id`s of the photos of [moveIn] that this is true of at the end.
     * Each stream that moved in is told to [look], also when what follows
     * its rename failed.
     */
    private suspend fun moveStreamsIn(from: CheckedBackup, moveIn: Map<String, Long>): Set<String> {
        if (moveIn.isEmpty()) return emptySet()
        // The photos whose stream in this backup is damaged like the one here: restoring it again would bring nothing better.
        val noBetter = mutableSetOf<String>()
        return repository.streams.withLock {
            try {
                from.forEachFile { file: CheckedFile ->
                    moveIn[file.id]?.let { size -> if (!moveOneIn(file, size)) noBetter += file.id }
                    store.movingIn -= file.id
                }
            } catch (_: IOException) {
                // The list of the staged streams could not be read: those it did not reach stay out, as after a stop.
            }
            moveIn.filter { (id, size) -> !store.mayBeWhole(id, size) || (look.isFoundDamaged(id) && id !in noBetter) }.keys
        }
    }

    /**
     * Moves the stream [file] of the backup in for its photo of [size]
     * bytes, if that photo needs it. False only if the one here was found
     * damaged and this one is damaged too: then the one here stays, because
     * what found it damaged may have been a fault of the storage that
     * passed, and a backup that Meals 1.0.0 made can hold damaged photos.
     * While that cannot be told, the one here stays too.
     */
    private suspend fun moveOneIn(file: CheckedFile, size: Long): Boolean {
        val isMissing = !store.mayBeWhole(file.id, size)
        if (!isMissing) {
            if (store.isWhole(file.id, size) && !look.isFoundDamaged(file.id)) return true
            // Damaged, or a look at the storage failed: what is here goes only for a copy that is certainly whole.
            val isWhole = look.isWholeCopy(file.id, size, file::open)
            if (isWhole != true) return isWhole == null
        }
        var isRenamed = false
        try {
            store.moveIn(file.id) { target ->
                file.moveTo(target)
                isRenamed = true
            }
        } catch (_: IOException) {
            // As a stop between the transaction and the moves: the record is there, its stream is not yet.
        }
        // Where none was before, a whole one now moved in, also when what followed the rename threw.
        if (isRenamed || (isMissing && store.isWhole(file.id, size))) look.streamMovedIn(file.id)
        return true
    }

    /** Meals' data version. */
    companion object {
        /** The data version Meals writes and reads. */
        const val DATA_VERSION: Int = 1
    }
}

/**
 * Every check of a restore of Meals before it writes, for a backup with
 * the data version [dataVersion]: of each record, of the records as a
 * whole, and of each File entry. A restore takes each record through
 * [take], and the check of a backup uses the same checks
 * ([MealsBackupContent.checker]), so a backup the check takes, the
 * restore takes too. Each refuses with [UnreadableBackupException]
 * (docs/apps/meals/spec.md, "Backup contents", point 2).
 */
internal class MealsBackupChecks(dataVersion: Int) : BackupChecker {
    private val mealIds = HashSet<String>()
    private val mealsOfPhotos = HashSet<String>()
    private val backupPhotos = HashMap<String, BackupPhoto>()
    private val fileEntries = HashSet<String>()
    private var recordsChecked = false

    /** What the checks know of one photo record of the backup, to check its File entry. */
    private class BackupPhoto(val size: Long, val wiped: Boolean)

    init {
        if (dataVersion != MealsBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** Checks [record] and returns the meal or the photo it holds, as [MealsBackupCodec] decodes it. */
    fun take(record: BackupRecord): Record<*> {
        // takeFromBackup does not check the form of an ID. A photo's ID names its stream on the phone.
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        return when (record.type) {
            MealEntity.TABLE -> {
                if (!mealIds.add(record.fields.id)) throw UnreadableBackupException("a meal ID is there twice")
                MealsBackupCodec.decodeMeal(record, cleansTexts = true)
            }
            PhotoEntity.TABLE -> {
                if (record.fields.id in backupPhotos) throw UnreadableBackupException("a photo ID is there twice")
                val row = MealsBackupCodec.decodePhoto(record)
                backupPhotos[record.fields.id] = BackupPhoto(row.size, MealRules.isWiped(row))
                mealsOfPhotos += row.mealId
                row
            }
            else -> throw UnreadableBackupException("a record of the type ${record.type}")
        }
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) {
        recordsAsAWhole()
        val backupPhoto = backupPhotos[id] ?: throw UnreadableBackupException("a file entry with no photo record")
        if (backupPhoto.wiped) throw UnreadableBackupException("a file entry of a wiped photo")
        if (!fileEntries.add(id)) throw UnreadableBackupException("a file entry that is there twice")
        if (length != StreamLength.of(backupPhoto.size)) throw UnreadableBackupException("a file entry of another length")
    }

    override fun end() = recordsAsAWhole()

    /** Checks the records as a whole, once: after the last record, before the first File entry. */
    private fun recordsAsAWhole() {
        if (recordsChecked) return
        recordsChecked = true
        // A meal is never purged, so every photo's meal is in the backup, deleted or not.
        if (!mealIds.containsAll(mealsOfPhotos)) throw UnreadableBackupException("a photo whose meal is not in the backup")
    }
}

/**
 * The content of the two record types, as docs/apps/meals/spec.md,
 * "Backup contents", fixes it. Numbers are big-endian. The four record
 * fields travel in the container.
 *
 * `meal`, 15 + n + m bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 1 | `kind`, `00` to `03` |
 * | 1 | 4 | `day`, int32 |
 * | 5 | 2 | `minuteOfDay`, unsigned |
 * | 7 | 4 | `photoChanges`, int32 |
 * | 11 | 2 | n, the name's length in bytes, unsigned, 0 to 400 |
 * | 13 | n | The name, in UTF-8 |
 * | 13 + n | 2 | m, the note's length in bytes, unsigned, 0 to 2,000 |
 * | 15 + n | m | The note, in UTF-8 |
 *
 * `photo`, 23 + k bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 16 | `mealId`, the 16 bytes of the ID |
 * | 16 | 1 | `position`, `00` to `03` |
 * | 17 | 4 | `size`, int32 |
 * | 21 | 2 | k, the wrapped key's length, unsigned, 0 to 1,024 |
 * | 23 | k | `wrappedKey`, exactly as in the row |
 */
object MealsBackupCodec {
    /** The bytes of a meal's content around its name and its note. */
    const val MEAL_FIXED_LENGTH: Int = 15

    /** The bytes of a photo's content around its key. */
    const val PHOTO_FIXED_LENGTH: Int = 23

    /** The most bytes a name takes: 100 code points of 4 bytes. */
    const val MOST_NAME_BYTES: Int = 4 * MealLimits.MOST_NAME

    /** The most bytes a note takes: 500 code points of 4 bytes. */
    const val MOST_NOTE_BYTES: Int = 4 * MealLimits.MOST_NOTE

    private const val ID_BYTES = 16

    /** A meal as a backup record. */
    fun encode(row: MealEntity): BackupRecord {
        val name = row.name.toByteArray(Charsets.UTF_8)
        val note = row.note.toByteArray(Charsets.UTF_8)
        return BackupRecord(
            MealEntity.TABLE,
            row.record,
            ByteBuffer.allocate(MEAL_FIXED_LENGTH + name.size + note.size)
                .put(row.kind.toByte())
                .putInt(row.day)
                .putShort(row.minuteOfDay.toShort())
                .putInt(row.photoChanges)
                .putShort(name.size.toShort())
                .put(name)
                .putShort(note.size.toShort())
                .put(note)
                .array(),
        )
    }

    /** A photo as a backup record. Its wrapped key goes in exactly as it is in the row. */
    fun encode(row: PhotoEntity): BackupRecord {
        val meal = UUID.fromString(row.mealId)
        return BackupRecord(
            PhotoEntity.TABLE,
            row.record,
            ByteBuffer.allocate(PHOTO_FIXED_LENGTH + row.wrappedKey.size)
                .putLong(meal.mostSignificantBits)
                .putLong(meal.leastSignificantBits)
                .put(row.position.toByte())
                .putInt(row.size.toInt())
                .putShort(row.wrappedKey.size.toShort())
                .put(row.wrappedKey)
                .array(),
        )
    }

    /**
     * The meal a `meal` record holds, with the record fields of the backup
     * and change number 0, which `takeFromBackup` replaces. Throws
     * [UnreadableBackupException] for another type, another length, a
     * name or note that is not UTF-8 or breaks its limits, a value outside
     * its limits, or a record time that no record can hold.
     *
     * With [cleansTexts], a name or a note comes back without the spaces that an
     * older version may have stored at its ends (ADR 0061): a restore
     * takes it so, and sync does not.
     */
    fun decodeMeal(record: BackupRecord, cleansTexts: Boolean = false): MealEntity {
        if (record.type != MealEntity.TABLE) throw UnreadableBackupException("a record of the type ${record.type}")
        val content = Reading(record.content, MealEntity.TABLE)
        val kind = content.byte()
        val day = content.int()
        val minuteOfDay = content.short()
        val photoChanges = content.int()
        val name = content.text(content.short(), MOST_NAME_BYTES, "name")
        val note = content.text(content.short(), MOST_NOTE_BYTES, "note")
        content.end()
        val row = MealEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            kind = kind,
            name = name,
            day = day,
            minuteOfDay = minuteOfDay,
            note = note,
            photoChanges = photoChanges,
        ).let { if (cleansTexts) MealRules.ofBackup(it) else it }
        if (!MealRules.isStored(row)) throw outside(MealEntity.TABLE, "kind, name, day, minuteOfDay, note or photoChanges")
        if (!record.fields.timesAreWithinLimits) throw outside(MealEntity.TABLE, "createdAt, updatedAt or deletedAt")
        return row
    }

    /**
     * The photo a `photo` record holds, with the record fields of the
     * backup and change number 0, which `takeFromBackup` replaces. Throws
     * [UnreadableBackupException] for another type, another length, a
     * value outside its limits, the wiped form included
     * (`MealRules.isStored`), or a record time that no record can hold.
     */
    fun decodePhoto(record: BackupRecord): PhotoEntity {
        if (record.type != PhotoEntity.TABLE) throw UnreadableBackupException("a record of the type ${record.type}")
        val content = Reading(record.content, PhotoEntity.TABLE)
        val meal = ByteBuffer.wrap(content.bytes(ID_BYTES))
        val mealId = UUID(meal.long, meal.long).toString()
        val position = content.byte()
        val size = content.int().toLong()
        val keyLength = content.short()
        if (keyLength > MealLimits.WRAPPED_KEY_LENGTH.last) throw outside(PhotoEntity.TABLE, "wrappedKey")
        val wrappedKey = content.bytes(keyLength)
        content.end()
        val row = PhotoEntity(record.fields, NO_CHANGE_NUMBER, mealId, position, size, wrappedKey)
        if (!MealRules.isStored(row)) throw outside(PhotoEntity.TABLE, "mealId, position, size or wrappedKey")
        if (!record.fields.timesAreWithinLimits) throw outside(PhotoEntity.TABLE, "createdAt, updatedAt or deletedAt")
        return row
    }

    /**
     * Reads the fields of one content in their order. A content that ends
     * inside a field, or goes on after the last one, has another length
     * than its fields give.
     */
    private class Reading(bytes: ByteArray, private val type: String) {
        private val buffer = ByteBuffer.wrap(bytes)

        fun byte(): Int = take(Byte.SIZE_BYTES) { buffer.get().toInt() and BYTE_MASK }

        fun short(): Int = take(Short.SIZE_BYTES) { buffer.short.toInt() and SHORT_MASK }

        fun int(): Int = take(Int.SIZE_BYTES) { buffer.int }

        fun bytes(count: Int): ByteArray = take(count) { ByteArray(count).also { buffer.get(it) } }

        /** A text of [length] bytes, at most [most], in UTF-8. One that is not UTF-8 breaks its limits. */
        fun text(length: Int, most: Int, what: String): String {
            if (length !in 0..most) throw outside(type, what)
            return decoded(bytes(length)) ?: throw outside(type, what)
        }

        /** The content must end here. */
        fun end() {
            if (buffer.hasRemaining()) throw lengthProblem()
        }

        private inline fun <T> take(count: Int, read: () -> T): T {
            if (count < 0 || buffer.remaining() < count) throw lengthProblem()
            return read()
        }

        private fun lengthProblem() = UnreadableBackupException("a $type record of ${buffer.capacity()} bytes, not the length its fields give")
    }

    /** [bytes] in UTF-8, or null if they are not UTF-8. */
    private fun decoded(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun outside(type: String, what: String) = UnreadableBackupException("a $type record whose $what is outside its limits")

    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff

    /** `takeFromBackup` ignores the change number that comes with a record. */
    private const val NO_CHANGE_NUMBER = 0L
}
