package app.shkriuss.feature.reminders

import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.BackupChecker
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.data.BackupTake
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Reminders' records in a backup and out of one
 * (docs/apps/reminders/spec.md, "Backup contents"). Data version 1: one
 * record type, `reminder`, and no files.
 *
 * Writing lists every reminder, deleted ones too, each once, as one
 * snapshot. Reading takes them in one write transaction through
 * `RecordWriter.takeFromBackup`, and stops with
 * [UnreadableBackupException] at the first thing this version cannot
 * read. Then the transaction rolls back and nothing changes. The check of
 * a backup runs the same checks and writes nothing ([checker]).
 *
 * The phone-only entries are no part of it. After a restore, each
 * reminder it took counts from that moment (spec, "Backup contents",
 * point 3): the transaction runs inside [restoring], which
 * `RemindersRepository.restore` is, and gives it every reminder it took,
 * as it wrote it. The repository does the rest without a read of the
 * database, in the same turn of the lock of the entries. A reminder the
 * phone has with the same `updatedAt`, or a later one, is not taken, so
 * it stays as it is.
 */
class RemindersBackupContent(
    private val database: RemindersDatabase,
    clock: Clock,
    ids: IdSource,
    private val restoring: suspend (write: suspend () -> List<ReminderEntity>) -> Unit = { it() },
) : BackupContent {
    // takeFromBackup keeps the record fields it is given; the clock and the ID source are never used for it.
    private val reminders = RecordWriter(database, database.reminders(), clock, ids)

    override val dataVersion: Int = DATA_VERSION

    override suspend fun list(into: BackupSink) {
        // One snapshot: every row is read in one read transaction, and only then given to the backup.
        val records = database.withReadTransaction { database.reminders().all().map(RemindersBackupCodec::encode) }
        records.forEach { into.record(it) }
        // Reminders stores no files, so it leaves none out. filesLeftOut(0) adds nothing to the count.
        into.filesLeftOut(0)
    }

    override fun checker(dataVersion: Int): BackupChecker = RemindersBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = RemindersBackupChecks(from.dataVersion)
        if (from.fileCount != 0L) throw UnreadableBackupException("the backup holds files")
        restoring { takeAll(from, checks) }
    }

    /** The restore's transaction, through [checks]. Returns every reminder it took, as it wrote it. */
    private suspend fun takeAll(from: CheckedBackup, checks: RemindersBackupChecks): List<ReminderEntity> {
        val taken = mutableListOf<ReminderEntity>()
        database.withWriteTransaction {
            from.forEachRecord { record ->
                val reminder = checks.take(record)
                if (reminders.takeFromBackup(reminder) == BackupTake.TAKEN) taken += reminder
            }
            from.forEachFile { checks.file(it.id, it.length) }
            checks.end()
        }
        return taken
    }

    /** Reminders' data version. */
    companion object {
        /** The data version Reminders writes and reads. */
        const val DATA_VERSION: Int = 1
    }
}

/**
 * Every check of a restore of Reminders before it writes, for a backup
 * with the data version [dataVersion]. A restore takes each record through
 * [take], and the check of a backup uses the same checks
 * ([RemindersBackupContent.checker]), so a backup the check takes, the
 * restore takes too. Each refuses with [UnreadableBackupException].
 */
internal class RemindersBackupChecks(dataVersion: Int) : BackupChecker {
    private val seen = mutableSetOf<String>()

    init {
        if (dataVersion != RemindersBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** Checks [record] and returns the reminder it holds, as [RemindersBackupCodec.decode] gives it. */
    fun take(record: BackupRecord): ReminderEntity {
        // Reminders writes each reminder once. Of two with one ID only one would stay, though the question counted both.
        if (!seen.add(record.fields.id)) throw UnreadableBackupException("a record ID is there twice")
        return RemindersBackupCodec.decode(record)
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) = throw UnreadableBackupException("the backup holds files")

    override fun end() = Unit
}

/**
 * Thrown by [RemindersBackupContent.restore], and by the check of a backup
 * through [RemindersBackupChecks], when a backup holds something this
 * version of Reminders cannot read: another record type, a record ID
 * that is not a version 4 UUID, a content of another length, a title that
 * is not UTF-8 or breaks its limits, a value or a record time outside its
 * limits, a record ID that is there twice, or a file. It is the third failure of
 * docs/architecture/backup-format.md, "The answers". The message names
 * what was wrong, never what a record holds.
 */
class UnreadableBackupException(reason: String) : Exception("Reminders cannot read this backup: $reason")

/**
 * The content of a `reminder` record, as docs/apps/reminders/spec.md fixes
 * it: 12 + n bytes, big-endian. The four record fields travel in the
 * container.
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 1 | `repeat`, 0 to 4 |
 * | 1 | 1 | `weekdays`, 0, or 1 to 127 for every week |
 * | 2 | 4 | `day`, int32 |
 * | 6 | 4 | `minuteOfDay`, int32 |
 * | 10 | 2 | n, the title's length in bytes, unsigned, 1 to 800 |
 * | 12 | n | The title, in UTF-8 |
 */
object RemindersBackupCodec {
    /** The length of the content before the title. */
    const val FIXED_LENGTH: Int = 12

    /** A reminder as a backup record. */
    fun encode(row: ReminderEntity): BackupRecord {
        val title = row.title.toByteArray(Charsets.UTF_8)
        return BackupRecord(
            ReminderEntity.TABLE,
            row.record,
            ByteBuffer.allocate(FIXED_LENGTH + title.size)
                .put(row.repeat.toByte())
                .put(row.weekdays.toByte())
                .putInt(row.day)
                .putInt(row.minuteOfDay)
                .putShort(title.size.toShort())
                .put(title)
                .array(),
        )
    }

    /**
     * The row a backup record holds, with the record fields of the backup
     * and change number 0, which `takeFromBackup` replaces. Throws
     * [UnreadableBackupException] for another type, an ID that is not a
     * version 4 UUID, another length, a title or a value outside its
     * limits, days for a repeat other than every week, or a `createdAt`,
     * `updatedAt` or `deletedAt` that no record can hold.
     */
    fun decode(record: BackupRecord): ReminderEntity {
        if (record.type != ReminderEntity.TABLE) throw UnreadableBackupException("a record of the type ${record.type}")
        if (!isId(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        val content = ByteBuffer.wrap(record.content)
        if (record.content.size < FIXED_LENGTH) throw lengthProblem(record.content.size)
        val repeat = content.get().toInt() and BYTE_MASK
        val weekdays = content.get().toInt() and BYTE_MASK
        val day = content.int
        val minute = content.int
        val titleLength = content.short.toInt() and SHORT_MASK
        if (record.content.size != FIXED_LENGTH + titleLength) throw lengthProblem(record.content.size)
        val title = utf8(record.content.copyOfRange(FIXED_LENGTH, record.content.size))
        val knownRepeat = Repeat.ofCode(repeat)
        within(knownRepeat != null, "repeat")
        within(day in ReminderLimits.DAYS, "day")
        within(minute in 0..ReminderLimits.LAST_MINUTE, "minuteOfDay")
        within(knownRepeat != null && ScheduleRules.weekdaysAllowed(knownRepeat, weekdays), "weekdays")
        within(titleLength in 1..ReminderLimits.MOST_TITLE_BYTES && title != null && TitleRules.isStored(title), "title")
        within(record.fields.timesAreWithinLimits, "createdAt, updatedAt or deletedAt")
        return ReminderEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            title = checkNotNull(title),
            day = day,
            minuteOfDay = minute,
            repeat = repeat,
            weekdays = weekdays,
        )
    }

    /** [bytes] as UTF-8, or null if they are not UTF-8. */
    private fun utf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /**
     * True if [id] is 36 characters, lower case, a version 4 UUID, as the
     * `id` of every record is (docs/architecture/data.md, "Record
     * fields"). `takeFromBackup` does not check it.
     */
    private fun isId(id: String): Boolean = UUID_V4.matches(id)

    private fun lengthProblem(size: Int) = UnreadableBackupException("a reminder record of $size bytes, not 12 and its title")

    private fun within(ok: Boolean, column: String) {
        if (!ok) throw UnreadableBackupException("a reminder record whose $column is outside its limits")
    }

    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff

    /** `takeFromBackup` ignores the change number that comes with a record. */
    private const val NO_CHANGE_NUMBER = 0L

    /** A version 4 UUID in its 36-character lower-case form, as `IdSource.RandomUuid` makes them. */
    private val UUID_V4 = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
}
