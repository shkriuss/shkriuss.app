package app.shkriuss.feature.tasks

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
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.BackupTake
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.tasks.data.TaskEntity
import app.shkriuss.feature.tasks.data.TaskListEntity
import app.shkriuss.feature.tasks.data.TasksDatabase
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.UUID

/** What Tasks says about its backups, beside its records (docs/apps/tasks/spec.md, "As in Water and Reminders" and "Backup contents"). */
object TasksBackup : AppBackup {
    /** The dialogs count the tasks. Lists are not counted. */
    override val countedType: String = TaskEntity.TABLE

    /**
     * Tasks stores no files. A later version of Tasks that does MUST
     * CHANGE THIS FIRST: until then, a pending move of the file keys deletes
     * the key that its files need (Water's spec, "Files", point 4).
     */
    override val files: BackupFiles = BackupFiles.None

    /** Tasks wipes nothing: a deleted list keeps its name, and a deleted task its title and its days. */
    override val wipe: BackupWipe = BackupWipe.None
}

/**
 * Tasks' records in a backup and out of one (docs/apps/tasks/spec.md,
 * "Backup contents"). Data version 1: two record types, `task_list` and
 * `task`, named after their tables, and no files.
 *
 * Writing lists every list and every task, deleted ones too, each once, as
 * one snapshot, but for a deleted record whose own ID is not a version 4
 * UUID, which only the restore of Tasks 1.0.0 takes
 * ([TaskRules.isLeftOut]). Reading takes them in one write transaction through
 * `RecordWriter.takeFromBackup`, and stops with
 * [UnreadableBackupException] at the first thing this version cannot
 * read. Then the transaction rolls back and nothing changes. The check of
 * a backup runs the same checks and writes nothing ([checker]).
 *
 * The phone-only entries are no part of it. After a restore, each task it
 * took counts from that moment (spec, "Backup contents", point 3): the
 * transaction runs inside [restoring], which `TasksRepository.restore`
 * is, and gives it every task it took, as it wrote it. The repository
 * does the rest without a read of the database, in the same turn of the
 * lock of the entries. A record the phone has with the same `updatedAt`,
 * or a later one, is not taken, so it stays as it is.
 */
class TasksBackupContent(
    private val database: TasksDatabase,
    clock: Clock,
    ids: IdSource,
    private val restoring: suspend (write: suspend () -> List<TaskEntity>) -> Unit = { it() },
) : BackupContent {
    // takeFromBackup keeps the record fields it is given; the clock and the ID source are never used for it.
    private val lists = RecordWriter(database, database.lists(), clock, ids)
    private val tasks = RecordWriter(database, database.tasks(), clock, ids)

    override val dataVersion: Int = DATA_VERSION

    override suspend fun list(into: BackupSink) {
        // One snapshot: every row is read in one read transaction, and only then given to the backup.
        val records = database.withReadTransaction {
            database.lists().all().filterNot { TaskRules.isLeftOut(it.record) }.map(TasksBackupCodec::encode) +
                database.tasks().all().filterNot { TaskRules.isLeftOut(it.record) }.map(TasksBackupCodec::encode)
        }
        records.forEach { into.record(it) }
        // Tasks stores no files, so it leaves none out. filesLeftOut(0) adds nothing to the count.
        into.filesLeftOut(0)
    }

    override fun checker(dataVersion: Int): BackupChecker = TasksBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = TasksBackupChecks(from.dataVersion)
        if (from.fileCount != 0L) throw UnreadableBackupException("the backup holds files")
        restoring { takeAll(from, checks) }
    }

    /** The restore's transaction, through [checks]. Returns every task it took, as it wrote it. */
    private suspend fun takeAll(from: CheckedBackup, checks: TasksBackupChecks): List<TaskEntity> {
        val taken = mutableListOf<TaskEntity>()
        database.withWriteTransaction {
            from.forEachRecord { record ->
                when (val row = checks.take(record)) {
                    is TaskListEntity -> lists.takeFromBackup(row)
                    is TaskEntity -> if (tasks.takeFromBackup(row) == BackupTake.TAKEN) taken += row
                    else -> error("take gives only the two record types")
                }
            }
            from.forEachFile { checks.file(it.id, it.length) }
            checks.end()
        }
        return taken
    }

    /** Tasks' data version. */
    companion object {
        /** The data version Tasks writes and reads. */
        const val DATA_VERSION: Int = 1
    }
}

/**
 * Every check of a restore of Tasks before it writes, for a backup with
 * the data version [dataVersion]. A restore takes each record through
 * [take], and the check of a backup uses the same checks
 * ([TasksBackupContent.checker]), so a backup the check takes, the
 * restore takes too. Each refuses with [UnreadableBackupException].
 */
internal class TasksBackupChecks(dataVersion: Int) : BackupChecker {
    private val seen = mapOf(TaskListEntity.TABLE to mutableSetOf<String>(), TaskEntity.TABLE to mutableSetOf())

    init {
        if (dataVersion != TasksBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** Checks [record] and returns the list or the task it holds, as [TasksBackupCodec] decodes it. */
    fun take(record: BackupRecord): Record<*> {
        // Tasks writes each record once. Of two with one ID in one type only one would stay, though the question counted both.
        val ofItsType = seen[record.type] ?: throw UnreadableBackupException("a record of the type ${record.type}")
        if (!ofItsType.add(record.fields.id)) throw UnreadableBackupException("a record ID is there twice")
        return when (record.type) {
            TaskListEntity.TABLE -> TasksBackupCodec.decodeList(record, cleansTexts = true)
            else -> TasksBackupCodec.decodeTask(record, cleansTexts = true)
        }
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) = throw UnreadableBackupException("the backup holds files")

    override fun end() = Unit
}

/**
 * The content of the two record types, as docs/apps/tasks/spec.md,
 * "Backup contents", fixes it. Numbers are big-endian. The four record
 * fields travel in the container.
 *
 * `task_list`, 2 + n bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 2 | n, the name's length in bytes, unsigned, 1 to 240 |
 * | 2 | n | The name, in UTF-8 |
 *
 * `task`, 40 + n bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 16 | `listId`: the 16 bytes of the list's ID, or 16 zero bytes for Inbox |
 * | 16 | 1 | `repeat`, 0 to 4 |
 * | 17 | 1 | `weekdays`, 0, or 1 to 127 for every week |
 * | 18 | 4 | `dueDay`, int32, -1 for none |
 * | 22 | 4 | `repeatFrom`, int32, -1 for none |
 * | 26 | 4 | `remindMinute`, int32, -1 for none |
 * | 30 | 8 | `doneAt`, int64, -1 for none |
 * | 38 | 2 | n, the title's length in bytes, unsigned, 1 to 800 |
 * | 40 | n | The title, in UTF-8 |
 */
object TasksBackupCodec {
    /** The length of a list's content before its name. */
    const val LIST_FIXED_LENGTH: Int = 2

    /** The length of a task's content before its title. */
    const val TASK_FIXED_LENGTH: Int = 40

    /** The most bytes a list's name takes: 60 code points of 4 bytes. */
    const val MOST_NAME_BYTES: Int = 240

    /** The most bytes a title takes: 200 code points of 4 bytes. */
    const val MOST_TITLE_BYTES: Int = 800

    /** The length of an ID in the content. */
    private const val ID_BYTES = 16

    /** What stands for "none" in a number of the content. */
    private const val NONE = -1

    /** A list as a backup record. */
    fun encode(row: TaskListEntity): BackupRecord {
        val name = row.name.toByteArray(Charsets.UTF_8)
        return BackupRecord(
            TaskListEntity.TABLE,
            row.record,
            ByteBuffer.allocate(LIST_FIXED_LENGTH + name.size).putShort(name.size.toShort()).put(name).array(),
        )
    }

    /** A task as a backup record. */
    fun encode(row: TaskEntity): BackupRecord {
        val title = row.title.toByteArray(Charsets.UTF_8)
        return BackupRecord(
            TaskEntity.TABLE,
            row.record,
            ByteBuffer.allocate(TASK_FIXED_LENGTH + title.size)
                .put(listIdBytes(row.listId))
                .put(row.repeat.toByte())
                .put(row.weekdays.toByte())
                .putInt(row.dueDay ?: NONE)
                .putInt(row.repeatFrom ?: NONE)
                .putInt(row.remindMinute ?: NONE)
                .putLong(row.doneAt ?: NONE.toLong())
                .putShort(title.size.toShort())
                .put(title)
                .array(),
        )
    }

    /**
     * The list a `task_list` record holds, with the record fields of the
     * backup and change number 0, which `takeFromBackup` replaces. Throws
     * [UnreadableBackupException] for another type, an ID that is not a
     * version 4 UUID, another length, a name outside its limits, or a
     * `createdAt`, `updatedAt` or `deletedAt` that no record can hold.
     *
     * With [cleansTexts], a name comes back without the spaces that an
     * older version may have stored at its ends (ADR 0061): a restore
     * takes it so, and sync does not.
     */
    fun decodeList(record: BackupRecord, cleansTexts: Boolean = false): TaskListEntity {
        if (record.type != TaskListEntity.TABLE) throw UnreadableBackupException("a record of the type ${record.type}")
        checkId(record)
        val bytes = record.content
        if (bytes.size < LIST_FIXED_LENGTH) throw lengthProblem(TaskListEntity.TABLE, bytes.size)
        val nameLength = ByteBuffer.wrap(bytes).short.toInt() and SHORT_MASK
        if (bytes.size != LIST_FIXED_LENGTH + nameLength) throw lengthProblem(TaskListEntity.TABLE, bytes.size)
        val name = utf8(bytes.copyOfRange(LIST_FIXED_LENGTH, bytes.size))?.let { if (cleansTexts) TextRules.NAME.ofBackup(it) else it }
        within(nameLength <= MOST_NAME_BYTES && name != null, TaskListEntity.TABLE, "name")
        val row = TaskListEntity(record.fields, NO_CHANGE_NUMBER, name = checkNotNull(name))
        within(TaskRules.isStored(row), TaskListEntity.TABLE, "name")
        within(record.fields.timesAreWithinLimits, TaskListEntity.TABLE, "createdAt, updatedAt or deletedAt")
        return row
    }

    /**
     * The task a `task` record holds, with the record fields of the backup
     * and change number 0, which `takeFromBackup` replaces. Throws
     * [UnreadableBackupException] for another type, an ID that is not a
     * version 4 UUID, another length, a title or a value outside its
     * limits, the rules that join two values included
     * (`TaskRules.isStored`), or a `createdAt`, `updatedAt` or `deletedAt`
     * that no record can hold. [cleansTexts] is as in [decodeList], for
     * the title.
     */
    fun decodeTask(record: BackupRecord, cleansTexts: Boolean = false): TaskEntity {
        if (record.type != TaskEntity.TABLE) throw UnreadableBackupException("a record of the type ${record.type}")
        checkId(record)
        val bytes = record.content
        if (bytes.size < TASK_FIXED_LENGTH) throw lengthProblem(TaskEntity.TABLE, bytes.size)
        val content = ByteBuffer.wrap(bytes)
        val listId = ByteArray(ID_BYTES).also { content.get(it) }
        val repeat = content.get().toInt() and BYTE_MASK
        val weekdays = content.get().toInt() and BYTE_MASK
        val dueDay = content.int
        val repeatFrom = content.int
        val remindMinute = content.int
        val doneAt = content.long
        val titleLength = content.short.toInt() and SHORT_MASK
        if (bytes.size != TASK_FIXED_LENGTH + titleLength) throw lengthProblem(TaskEntity.TABLE, bytes.size)
        val title = utf8(bytes.copyOfRange(TASK_FIXED_LENGTH, bytes.size))?.let { if (cleansTexts) TextRules.TITLE.ofBackup(it) else it }
        within(titleLength <= MOST_TITLE_BYTES && title != null, TaskEntity.TABLE, "title")
        // -1 is "none". Any other negative number is outside the limits, and TaskRules refuses it.
        val row = TaskEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            listId = listIdOf(listId),
            title = checkNotNull(title),
            dueDay = dueDay.takeUnless { it == NONE },
            repeat = repeat,
            weekdays = weekdays,
            repeatFrom = repeatFrom.takeUnless { it == NONE },
            remindMinute = remindMinute.takeUnless { it == NONE },
            doneAt = doneAt.takeUnless { it == NONE.toLong() },
        )
        within(TaskRules.isStored(row), TaskEntity.TABLE, "title, listId, due day, repeat, days, repeatFrom, remindMinute or doneAt")
        within(record.fields.timesAreWithinLimits, TaskEntity.TABLE, "createdAt, updatedAt or deletedAt")
        return row
    }

    /**
     * The 16 bytes of the list [listId] in a task's content: those of its
     * UUID, in the order of its 32 hex digits, as the container writes an
     * ID (docs/architecture/backup-format.md, "Record"), or 16 zero bytes
     * for Inbox. A stored `listId` is Inbox or a version 4 UUID.
     */
    private fun listIdBytes(listId: String): ByteArray {
        if (listId == INBOX) return ByteArray(ID_BYTES)
        val uuid = UUID.fromString(listId)
        return ByteBuffer.allocate(ID_BYTES).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).array()
    }

    /** The `listId` of the 16 bytes [bytes]: Inbox for 16 zero bytes, else the UUID in its 36-character form, in lower case. */
    private fun listIdOf(bytes: ByteArray): String {
        if (bytes.all { it == 0.toByte() }) return INBOX
        val buffer = ByteBuffer.wrap(bytes)
        return UUID(buffer.long, buffer.long).toString()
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
     * Refuses a record whose own ID is not a version 4 UUID. The container
     * and `takeFromBackup` take any 16 bytes, and a list with another ID
     * could never take a task.
     */
    private fun checkId(record: BackupRecord) {
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
    }

    private fun lengthProblem(type: String, size: Int): UnreadableBackupException {
        val fixed = if (type == TaskListEntity.TABLE) LIST_FIXED_LENGTH else TASK_FIXED_LENGTH
        return UnreadableBackupException("a $type record of $size bytes, not $fixed and its text")
    }

    private fun within(ok: Boolean, type: String, what: String) {
        if (!ok) throw UnreadableBackupException("a $type record whose $what is outside its limits")
    }

    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff

    /** `takeFromBackup` ignores the change number that comes with a record. */
    private const val NO_CHANGE_NUMBER = 0L
}
