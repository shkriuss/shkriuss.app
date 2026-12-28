package app.shkriuss.feature.water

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
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.water.data.GoalEntity
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.data.SettingsEntity
import app.shkriuss.feature.water.data.WaterDatabase
import java.nio.ByteBuffer

/** What Water says about its backups, beside its records (docs/apps/water/spec.md, "Backup and restore screens" and "Files"). */
object WaterBackup : AppBackup {
    /** The dialogs count the drinks. Goals and settings are not drinks. */
    override val countedType: String = IntakeEntity.TABLE

    /**
     * Water stores no files. A later version of Water that does MUST CHANGE
     * THIS FIRST: until then, a pending move of the file keys deletes the
     * key that its files need (spec, "Files", point 4).
     */
    override val files: BackupFiles = BackupFiles.None

    /** Water wipes nothing: a deleted drink keeps its amount and its time. */
    override val wipe: BackupWipe = BackupWipe.None
}

/**
 * Water's records in a backup and out of one (docs/apps/water/spec.md,
 * "Backup contents"). Data version 1: three record types, no files.
 *
 * Writing lists every record of the three tables, deleted ones too, each
 * once, as one snapshot. Reading takes them in one write transaction
 * through `RecordWriter.takeFromBackup`, and stops with
 * [UnreadableBackupException] at the first thing this version cannot
 * read. Then the transaction rolls back and nothing changes. The check of
 * a backup runs the same checks and writes nothing ([checker]).
 *
 * After a restore that wrote its records, [afterRestore] runs, still
 * inside [restore]: the reminders follow the restored data, and Water
 * pokes the Sync app, which sends them (spec, "After a restore").
 */
class WaterBackupContent(
    private val database: WaterDatabase,
    clock: Clock,
    ids: IdSource,
    private val afterRestore: suspend () -> Unit = {},
) : BackupContent {
    // takeFromBackup keeps the record fields it is given; the clock and the ID source are never used for it.
    private val drinks = RecordWriter(database, database.intake(), clock, ids)
    private val goals = RecordWriter(database, database.goals(), clock, ids)
    private val settings = RecordWriter(database, database.settings(), clock, ids)

    override val dataVersion: Int = DATA_VERSION

    override suspend fun list(into: BackupSink) {
        // One snapshot: every row is read in one read transaction, and only then given to the backup.
        val records = database.withReadTransaction {
            database.intake().all().map(WaterBackupCodec::encode) +
                database.goals().all().map(WaterBackupCodec::encode) +
                database.settings().all().map(WaterBackupCodec::encode)
        }
        records.forEach { into.record(it) }
        // Water stores no files, so it leaves none out. filesLeftOut(0) adds nothing to the count.
        into.filesLeftOut(0)
    }

    override fun checker(dataVersion: Int): BackupChecker = WaterBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = WaterBackupChecks(from.dataVersion)
        if (from.fileCount != 0L) throw UnreadableBackupException("the backup holds files")
        database.withWriteTransaction {
            from.forEachRecord { record ->
                when (val decoded = checks.take(record)) {
                    is IntakeEntity -> drinks.takeFromBackup(decoded)
                    is GoalEntity -> goals.takeFromBackup(decoded)
                    is SettingsEntity -> settings.takeFromBackup(decoded)
                    else -> error("decode gives only the three record types")
                }
            }
            from.forEachFile { checks.file(it.id, it.length) }
            checks.end()
        }
        afterRestore()
    }

    /** Water's data version. */
    companion object {
        /** The data version Water writes and reads. */
        const val DATA_VERSION: Int = 1
    }
}

/**
 * Every check of a restore of Water before it writes, for a backup with
 * the data version [dataVersion]. A restore takes each record through
 * [take], and the check of a backup uses the same checks
 * ([WaterBackupContent.checker]), so a backup the check takes, the
 * restore takes too. Each refuses with [UnreadableBackupException].
 */
internal class WaterBackupChecks(dataVersion: Int) : BackupChecker {
    private val seen = mutableSetOf<Pair<String, String>>()

    init {
        if (dataVersion != WaterBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** Checks [record] and returns the row it holds, as [WaterBackupCodec.decode] gives it. */
    fun take(record: BackupRecord): Record<*> {
        // Water writes each record once. Of two with one ID only one would stay, though the question counted both.
        if (!seen.add(record.type to record.fields.id)) throw UnreadableBackupException("a record ID is there twice")
        return WaterBackupCodec.decode(record)
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) = throw UnreadableBackupException("the backup holds files")

    override fun end() = Unit
}

/**
 * The content of each record type, as docs/apps/water/spec.md fixes it.
 * The four record fields travel in the container. Every number is
 * big-endian, an int32 is a signed 32-bit number, and a flag or a unit is
 * one byte.
 */
object WaterBackupCodec {
    /** Length of the content of `intake`: amount, day, minute. */
    const val INTAKE_LENGTH: Int = 12

    /** Length of the content of `goal`: amount, first day. */
    const val GOAL_LENGTH: Int = 8

    /** Length of the content of `settings`. */
    const val SETTINGS_LENGTH: Int = 26

    /** A drink as a backup record. */
    fun encode(row: IntakeEntity): BackupRecord = BackupRecord(
        IntakeEntity.TABLE,
        row.record,
        ByteBuffer.allocate(INTAKE_LENGTH).putInt(row.amountMl).putInt(row.day).putInt(row.minuteOfDay).array(),
    )

    /** A goal as a backup record. */
    fun encode(row: GoalEntity): BackupRecord = BackupRecord(
        GoalEntity.TABLE,
        row.record,
        ByteBuffer.allocate(GOAL_LENGTH).putInt(row.amountMl).putInt(row.fromDay).array(),
    )

    /** A settings record as a backup record. */
    fun encode(row: SettingsEntity): BackupRecord = BackupRecord(
        SettingsEntity.TABLE,
        row.record,
        ByteBuffer.allocate(SETTINGS_LENGTH)
            .put(row.unit.toByte())
            .putInt(row.cup1Ml)
            .putInt(row.cup2Ml)
            .putInt(row.cup3Ml)
            .put(if (row.remindersOn) 1 else 0)
            .putInt(row.intervalMinutes)
            .putInt(row.fromMinute)
            .putInt(row.untilMinute)
            .array(),
    )

    /**
     * The row a backup record holds, with the record fields of the backup
     * and change number 0, which `takeFromBackup` replaces. Throws
     * [UnreadableBackupException] for another type, another length, a
     * value outside its limits, a `createdAt`, `updatedAt` or `deletedAt`
     * that no record can hold, or an ID that is not a version 4 UUID.
     */
    fun decode(record: BackupRecord): Record<*> {
        val row = when (record.type) {
            IntakeEntity.TABLE -> decodeIntake(record.fields, contentOf(record, INTAKE_LENGTH))
            GoalEntity.TABLE -> decodeGoal(record.fields, contentOf(record, GOAL_LENGTH))
            SettingsEntity.TABLE -> decodeSettings(record.fields, contentOf(record, SETTINGS_LENGTH))
            else -> throw UnreadableBackupException("a record of the type ${record.type}")
        }
        within(record.fields.timesAreWithinLimits, record.type, "createdAt, updatedAt or deletedAt")
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        return row
    }

    private fun contentOf(record: BackupRecord, length: Int): ByteBuffer {
        if (record.content.size != length) {
            throw UnreadableBackupException("a ${record.type} record of ${record.content.size} bytes, not $length")
        }
        return ByteBuffer.wrap(record.content)
    }

    private fun decodeIntake(fields: RecordFields, content: ByteBuffer): IntakeEntity {
        val amount = content.int
        val day = content.int
        val minute = content.int
        within(amount in Amounts.DRINK_ML, "intake", "amountMl")
        within(day in WATER_DAYS, "intake", "day")
        within(minute in 0..SettingsRules.LAST_MINUTE, "intake", "minuteOfDay")
        return IntakeEntity(fields, NO_CHANGE_NUMBER, amountMl = amount, day = day, minuteOfDay = minute)
    }

    private fun decodeGoal(fields: RecordFields, content: ByteBuffer): GoalEntity {
        val amount = content.int
        val fromDay = content.int
        within(amount in Amounts.GOAL_ML, "goal", "amountMl")
        within(fromDay in WATER_DAYS, "goal", "fromDay")
        return GoalEntity(fields, NO_CHANGE_NUMBER, amountMl = amount, fromDay = fromDay)
    }

    private fun decodeSettings(fields: RecordFields, content: ByteBuffer): SettingsEntity {
        val unit = content.get().toInt()
        val cups = List(3) { content.int }
        val reminders = content.get().toInt()
        val interval = content.int
        val from = content.int
        val until = content.int
        within(WaterUnit.ofCode(unit) != null, "settings", "unit")
        cups.forEachIndexed { index, cup -> within(cup in Amounts.DRINK_ML, "settings", "cup${index + 1}Ml") }
        within(reminders == 0 || reminders == 1, "settings", "remindersOn")
        within(interval in SettingsRules.INTERVALS, "settings", "intervalMinutes")
        within(from in 0..SettingsRules.LATEST_FROM, "settings", "fromMinute")
        within(SettingsRules.hoursAllowed(from, until), "settings", "untilMinute")
        return SettingsEntity(
            fields, NO_CHANGE_NUMBER,
            unit = unit, cup1Ml = cups[0], cup2Ml = cups[1], cup3Ml = cups[2],
            remindersOn = reminders == 1, intervalMinutes = interval, fromMinute = from, untilMinute = until,
        )
    }

    private fun within(ok: Boolean, type: String, column: String) {
        if (!ok) throw UnreadableBackupException("a $type record whose $column is outside its limits")
    }

    /** `takeFromBackup` ignores the change number that comes with a record. */
    private const val NO_CHANGE_NUMBER = 0L
}
