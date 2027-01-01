package app.shkriuss.feature.budget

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
import app.shkriuss.core.backup.NotWipedException
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.UUID

/**
 * What Budget says about its backups, beside its records
 * (docs/apps/budget/spec.md, "As in Water, Tasks and Notes" and "Backup
 * contents"). Its wipe before a backup is the sweep of [repository], in a
 * turn of [snackbars].
 */
class BudgetBackup(repository: BudgetRepository, snackbars: BudgetSnackbars) : AppBackup {
    /** The dialogs count the entries. Categories, limits and settings are not entries. */
    override val countedType: String = EntryEntity.TABLE

    /**
     * Budget stores no files. A later version of Budget that does MUST
     * CHANGE THIS FIRST: until then, a pending move of the file keys deletes
     * the key that its files need (Water's spec, "Files", point 4).
     */
    override val files: BackupFiles = BackupFiles.None

    /**
     * Before a backup, Budget wipes every deleted record that is not wiped
     * yet, as at every start, in a turn of the snackbar, so no Undo is made
     * or its write run meanwhile. Settings shows, so no **Undo** is open. If
     * the database refuses the wipe, no backup is made (spec, "A write
     * fails").
     *
     * The sweep also says whether it could cut the write-ahead file. That
     * does not stop a backup: what a backup holds is read from the records,
     * not from the files of the database.
     */
    override val wipe: BackupWipe = BackupWipe.BeforeEach {
        snackbars.inTurn { openUndo -> repository.sweep(openUndo) }
        true
    }
}

/**
 * Budget's records in a backup and out of one (docs/apps/budget/spec.md,
 * "Backup contents"). Data version 1: four record types, `category`,
 * `entry`, `month_limit` and `settings`, named after their tables, and no
 * files.
 *
 * Writing ([list]) is one snapshot: one read transaction gives every
 * record of the four tables, deleted ones too, each once. The records are
 * read and given to the backup a page at a time ([RECORDS_AT_A_TIME]), in
 * the order of their change numbers, so 100,000 entries are never in
 * memory at once. The wipe of the deleted records comes before it
 * ([BudgetBackup.wipe]). A deleted record that still holds content stops it
 * with [NotWipedException], so a backup never holds deleted content.
 *
 * Reading ([restore]) takes the records in one write transaction through
 * `RecordWriter.takeFromBackup`, and stops with [UnreadableBackupException]
 * at the first thing this version cannot read. Then the transaction rolls
 * back and nothing changes. A record the phone has with the same
 * `updatedAt`, or a later one, is not taken. After the transaction,
 * [afterRestore] runs the sweep of every start: what is deleted is wiped,
 * and the write-ahead file is checkpointed (spec, "Backup contents",
 * point 3). The check of a backup runs the same checks and writes nothing
 * ([checker]).
 */
class BudgetBackupContent(
    private val database: BudgetDatabase,
    clock: Clock,
    ids: IdSource,
    private val afterRestore: suspend () -> Unit = {},
) : BackupContent {
    // takeFromBackup keeps the record fields it is given; the clock and the ID source are never used for it.
    private val categories = RecordWriter(database, database.categories(), clock, ids)
    private val entries = RecordWriter(database, database.entries(), clock, ids)
    private val limits = RecordWriter(database, database.limits(), clock, ids)
    private val settings = RecordWriter(database, database.settings(), clock, ids)

    override val dataVersion: Int = DATA_VERSION

    override suspend fun list(into: BackupSink) {
        // One snapshot: every page is read in one read transaction, and given to the backup before the next is read.
        database.withReadTransaction {
            val unwiped = database.categories().deletedNotWipedIds().isNotEmpty() ||
                database.entries().deletedNotWipedIds().isNotEmpty() ||
                database.limits().deletedNotWipedIds().isNotEmpty()
            if (unwiped) throw NotWipedException()
            eachRecord(database.categories()::changedSince) { into.record(BudgetBackupCodec.encode(it)) }
            eachRecord(database.entries()::changedSince) { into.record(BudgetBackupCodec.encode(it)) }
            eachRecord(database.limits()::changedSince) { into.record(BudgetBackupCodec.encode(it)) }
            eachRecord(database.settings()::changedSince) { into.record(BudgetBackupCodec.encode(it)) }
        }
        // Budget stores no files, so it leaves none out. filesLeftOut(0) adds nothing to the count.
        into.filesLeftOut(0)
    }

    /**
     * Gives every record that [changedSince] reads to [action], deleted
     * ones too, in the order of their change numbers. A page of
     * [RECORDS_AT_A_TIME] records is given before the next is read.
     */
    private suspend fun <T : Record<T>> eachRecord(
        changedSince: suspend (afterChangeNumber: Long, limit: Int) -> List<T>,
        action: suspend (T) -> Unit,
    ) {
        var after = BEFORE_FIRST_CHANGE
        do {
            val page = changedSince(after, RECORDS_AT_A_TIME)
            page.forEach { action(it) }
            page.lastOrNull()?.let { after = it.changeNumber }
        } while (page.size == RECORDS_AT_A_TIME)
    }

    override fun checker(dataVersion: Int): BackupChecker = BudgetBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = BudgetBackupChecks(from.dataVersion)
        if (from.fileCount != 0L) throw UnreadableBackupException("the backup holds files")
        database.withWriteTransaction {
            from.forEachRecord { record ->
                when (val row = checks.take(record)) {
                    is CategoryEntity -> categories.takeFromBackup(row)
                    is EntryEntity -> entries.takeFromBackup(row)
                    is MonthLimitEntity -> limits.takeFromBackup(row)
                    is SettingsEntity -> settings.takeFromBackup(row)
                    else -> error("take gives only the four record types")
                }
            }
            from.forEachFile { checks.file(it.id, it.length) }
            checks.end()
        }
        afterRestore()
    }

    /** Budget's data version, and the size of a page of records while a backup is written. */
    companion object {
        /** The data version Budget writes and reads. A new code in Budget's table of currencies raises it (ADR 0048). */
        const val DATA_VERSION: Int = 1

        /** How many records of one table a backup reads at a time: about 150 KB of entries. */
        const val RECORDS_AT_A_TIME: Int = 1_000
    }
}

/**
 * Every check of a restore of Budget before it writes, for a backup with
 * the data version [dataVersion]. A restore takes each record through
 * [take], and the check of a backup uses the same checks
 * ([BudgetBackupContent.checker]), so a backup the check takes, the
 * restore takes too. Each refuses with [UnreadableBackupException].
 */
internal class BudgetBackupChecks(dataVersion: Int) : BackupChecker {
    private val seen = mapOf(
        CategoryEntity.TABLE to HashSet<String>(),
        EntryEntity.TABLE to HashSet(),
        MonthLimitEntity.TABLE to HashSet(),
        SettingsEntity.TABLE to HashSet(),
    )

    init {
        if (dataVersion != BudgetBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** Checks [record] and returns the category, entry, limit or settings record it holds, as [BudgetBackupCodec] decodes it. */
    fun take(record: BackupRecord): Record<*> {
        // Budget writes each record once. Of two with one ID in one type only one would stay, though the question counted both.
        val ofItsType = seen[record.type] ?: throw UnreadableBackupException("a record of the type ${record.type}")
        if (!ofItsType.add(record.fields.id)) throw UnreadableBackupException("a record ID is there twice")
        return BudgetBackupCodec.decode(record, cleansTexts = true)
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) = throw UnreadableBackupException("the backup holds files")

    override fun end() = Unit
}

/**
 * The content of the four record types, as docs/apps/budget/spec.md,
 * "Backup contents", fixes it. Numbers are big-endian. A code is three
 * bytes of ASCII. The four record fields travel in the container.
 *
 * `category`, 3 + n bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 1 | `kind`, `00` or `01` |
 * | 1 | 2 | n, the name's length in bytes, unsigned, 1 to 160, or 0 when wiped |
 * | 3 | n | The name, in UTF-8 |
 *
 * `entry`, 34 + n bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 16 | `categoryId`: the 16 bytes of the category's ID, or 16 zero bytes for none |
 * | 16 | 1 | `kind`, `00` or `01` |
 * | 17 | 8 | `amountMinor`, int64 |
 * | 25 | 3 | `currency`, or three zero bytes when wiped |
 * | 28 | 4 | `day`, int32 |
 * | 32 | 2 | n, the note's length in bytes, unsigned, 0 to 400 |
 * | 34 | n | The note, in UTF-8 |
 *
 * `month_limit`, 31 bytes:
 *
 * | Offset | Size | Content |
 * |---|---|---|
 * | 0 | 16 | `categoryId`, or 16 zero bytes when wiped |
 * | 16 | 4 | `fromMonth`, int32 |
 * | 20 | 8 | `amountMinor`, int64: -1 for no limit, 0 when wiped |
 * | 28 | 3 | `currency`, or three zero bytes for no limit and when wiped |
 *
 * `settings`, 3 bytes: `currency`.
 */
object BudgetBackupCodec {
    /** The length of a category's content before its name. */
    const val CATEGORY_FIXED_LENGTH: Int = 3

    /** The length of an entry's content before its note. */
    const val ENTRY_FIXED_LENGTH: Int = 34

    /** The length of a limit's content. */
    const val LIMIT_LENGTH: Int = 31

    /** The length of a settings record's content. */
    const val SETTINGS_LENGTH: Int = 3

    /** The most bytes a name takes: 40 code points of 4 bytes. */
    const val MOST_NAME_BYTES: Int = 160

    /** The most bytes a note takes: 100 code points of 4 bytes. */
    const val MOST_NOTE_BYTES: Int = 400

    /** The length of an ID in the content. */
    private const val ID_BYTES = 16

    /** The length of a code in the content. */
    private const val CODE_BYTES = 3

    /** What stands for "no limit" in the amount of a limit. */
    private const val NO_LIMIT = -1L

    /** The record of [row] in a backup: its type, its record fields and its content. */
    fun encode(row: Record<*>): BackupRecord = when (row) {
        is CategoryEntity -> BackupRecord(CategoryEntity.TABLE, row.record, content(row))
        is EntryEntity -> BackupRecord(EntryEntity.TABLE, row.record, content(row))
        is MonthLimitEntity -> BackupRecord(MonthLimitEntity.TABLE, row.record, content(row))
        is SettingsEntity -> BackupRecord(SettingsEntity.TABLE, row.record, codeBytes(row.currency))
        else -> error("Budget has only the four record types")
    }

    private fun content(row: CategoryEntity): ByteArray {
        val name = row.name.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(CATEGORY_FIXED_LENGTH + name.size)
            .put(row.kind.toByte())
            .putShort(name.size.toShort())
            .put(name)
            .array()
    }

    private fun content(row: EntryEntity): ByteArray {
        val note = row.note.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(ENTRY_FIXED_LENGTH + note.size)
            .put(idBytes(row.categoryId))
            .put(row.kind.toByte())
            .putLong(row.amountMinor)
            .put(codeBytes(row.currency))
            .putInt(row.day)
            .putShort(note.size.toShort())
            .put(note)
            .array()
    }

    private fun content(row: MonthLimitEntity): ByteArray =
        ByteBuffer.allocate(LIMIT_LENGTH)
            .put(idBytes(row.categoryId))
            .putInt(row.fromMonth)
            .putLong(row.amountMinor ?: NO_LIMIT)
            .put(codeBytes(row.currency))
            .array()

    /**
     * The category, entry, limit or settings record that [record] holds,
     * with the record fields of the backup and change number 0, which
     * `takeFromBackup` replaces. Throws [UnreadableBackupException] for
     * another type, an ID that is not a version 4 UUID, another length, a
     * name or a note that is not UTF-8, a value outside its limits
     * (`BudgetRules.mayBeTaken`, the wiped form included), or a
     * `createdAt`, `updatedAt` or `deletedAt` that no record can hold.
     *
     * With [cleansTexts], a name or a note comes back without the spaces that an
     * older version may have stored at its ends (ADR 0061): a restore
     * takes it so, and sync does not.
     */
    fun decode(record: BackupRecord, cleansTexts: Boolean = false): Record<*> {
        // takeFromBackup does not check the form of an ID, and an entry or a limit names its category by it.
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        val row = when (record.type) {
            CategoryEntity.TABLE -> decodeCategory(record).let { if (cleansTexts) BudgetRules.ofBackup(it) else it }.also {
                within(BudgetRules.mayBeTaken(it), record.type, "kind or name")
            }
            EntryEntity.TABLE -> decodeEntry(record).let { if (cleansTexts) BudgetRules.ofBackup(it) else it }.also {
                within(BudgetRules.mayBeTaken(it), record.type, "categoryId, kind, amount, currency, day or note")
            }
            MonthLimitEntity.TABLE -> decodeLimit(record).also {
                within(BudgetRules.mayBeTaken(it), record.type, "categoryId, fromMonth, amount or currency")
            }
            SettingsEntity.TABLE -> decodeSettings(record).also { within(BudgetRules.mayBeTaken(it), record.type, "currency or deletedAt") }
            else -> throw UnreadableBackupException("a record of the type ${record.type}")
        }
        within(record.fields.timesAreWithinLimits, record.type, "createdAt, updatedAt or deletedAt")
        return row
    }

    private fun decodeCategory(record: BackupRecord): CategoryEntity {
        val bytes = record.content
        if (bytes.size < CATEGORY_FIXED_LENGTH) throw lengthProblem(record.type, bytes.size)
        val content = ByteBuffer.wrap(bytes)
        val kind = content.get().toInt() and BYTE_MASK
        val nameLength = content.short.toInt() and SHORT_MASK
        if (bytes.size != CATEGORY_FIXED_LENGTH + nameLength) throw lengthProblem(record.type, bytes.size)
        within(nameLength <= MOST_NAME_BYTES, record.type, "name")
        val name = utf8(bytes.copyOfRange(CATEGORY_FIXED_LENGTH, bytes.size), record.type, "name")
        return CategoryEntity(record.fields, NO_CHANGE_NUMBER, name = name, kind = kind)
    }

    private fun decodeEntry(record: BackupRecord): EntryEntity {
        val bytes = record.content
        if (bytes.size < ENTRY_FIXED_LENGTH) throw lengthProblem(record.type, bytes.size)
        val content = ByteBuffer.wrap(bytes)
        val categoryId = idOf(ByteArray(ID_BYTES).also { content.get(it) })
        val kind = content.get().toInt() and BYTE_MASK
        val amountMinor = content.long
        val currency = codeOf(ByteArray(CODE_BYTES).also { content.get(it) })
        val day = content.int
        val noteLength = content.short.toInt() and SHORT_MASK
        if (bytes.size != ENTRY_FIXED_LENGTH + noteLength) throw lengthProblem(record.type, bytes.size)
        within(noteLength <= MOST_NOTE_BYTES, record.type, "note")
        val note = utf8(bytes.copyOfRange(ENTRY_FIXED_LENGTH, bytes.size), record.type, "note")
        return EntryEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            kind = kind,
            amountMinor = amountMinor,
            currency = currency,
            categoryId = categoryId,
            day = day,
            note = note,
        )
    }

    private fun decodeLimit(record: BackupRecord): MonthLimitEntity {
        val bytes = record.content
        if (bytes.size != LIMIT_LENGTH) throw lengthProblem(record.type, bytes.size)
        val content = ByteBuffer.wrap(bytes)
        val categoryId = idOf(ByteArray(ID_BYTES).also { content.get(it) })
        val fromMonth = content.int
        // -1 is "no limit". Any other negative amount is outside the limits, and BudgetRules refuses it.
        val amountMinor = content.long.takeUnless { it == NO_LIMIT }
        val currency = codeOf(ByteArray(CODE_BYTES).also { content.get(it) })
        return MonthLimitEntity(record.fields, NO_CHANGE_NUMBER, categoryId, fromMonth, amountMinor, currency)
    }

    private fun decodeSettings(record: BackupRecord): SettingsEntity {
        if (record.content.size != SETTINGS_LENGTH) throw lengthProblem(record.type, record.content.size)
        return SettingsEntity(record.fields, NO_CHANGE_NUMBER, codeOf(record.content))
    }

    /**
     * The 16 bytes of the category [id]: those of its UUID, in the order of
     * its 32 hex digits, as the container writes an ID
     * (docs/architecture/backup-format.md, "Record"), or 16 zero bytes for
     * `""`: no category, or a wiped record. A stored `categoryId` is `""`
     * or a version 4 UUID.
     */
    private fun idBytes(id: String): ByteArray {
        if (id == NO_CATEGORY) return ByteArray(ID_BYTES)
        val uuid = UUID.fromString(id)
        return ByteBuffer.allocate(ID_BYTES).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).array()
    }

    /** The `categoryId` of the 16 bytes [bytes]: `""` for 16 zero bytes, else the UUID in its 36-character form, in lower case. */
    private fun idOf(bytes: ByteArray): String {
        if (bytes.all { it == ZERO }) return NO_CATEGORY
        val buffer = ByteBuffer.wrap(bytes)
        return UUID(buffer.long, buffer.long).toString()
    }

    /** The three bytes of the code [code], or three zero bytes for `""`. A stored code is three letters A to Z, or `""`. */
    private fun codeBytes(code: String): ByteArray {
        if (code.isEmpty()) return ByteArray(CODE_BYTES)
        val bytes = code.toByteArray(Charsets.US_ASCII)
        check(bytes.size == CODE_BYTES) { "A code has three letters" }
        return bytes
    }

    /**
     * The code of the three bytes [bytes]: `""` for three zero bytes, else
     * one character for each byte. Any byte that is not a letter A to Z
     * gives a code that Budget's table does not have, which
     * `BudgetRules` refuses.
     */
    private fun codeOf(bytes: ByteArray): String =
        if (bytes.all { it == ZERO }) "" else String(bytes, Charsets.ISO_8859_1)

    /** [bytes] as UTF-8. Throws [UnreadableBackupException] if they are not UTF-8. */
    private fun utf8(bytes: ByteArray, type: String, what: String): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        throw UnreadableBackupException("a $type record whose $what is not UTF-8")
    }

    private fun lengthProblem(type: String, size: Int): UnreadableBackupException =
        UnreadableBackupException("a $type record of $size bytes, which is not the length of its type")

    private fun within(ok: Boolean, type: String, what: String) {
        if (!ok) throw UnreadableBackupException("a $type record whose $what is outside its limits")
    }

    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff
    private const val ZERO: Byte = 0

    /** `takeFromBackup` ignores the change number that comes with a record. */
    private const val NO_CHANGE_NUMBER = 0L
}
