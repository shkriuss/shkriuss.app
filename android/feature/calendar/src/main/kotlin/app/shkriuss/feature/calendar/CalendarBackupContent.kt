package app.shkriuss.feature.calendar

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
import app.shkriuss.core.data.BackupTake
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.oweRewrite
import app.shkriuss.feature.calendar.data.CalendarDatabase
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import app.shkriuss.feature.calendar.data.SettingsEntity

/**
 * What Calendar says about its backups, beside its records
 * (docs/apps/calendar/spec.md, "As in the other apps" and "Backup
 * contents").
 */
class CalendarBackup(repository: CalendarRepository, snackbars: CalendarSnackbars) : AppBackup {
    /** The dialogs count the events: "It holds 420 events." */
    override val countedType: String = EventEntity.TABLE

    /**
     * Calendar stores no files. A later version of Calendar that does MUST
     * CHANGE THIS FIRST: until then, a pending move of the file keys deletes
     * the key that its files need (Water's spec, "Files", point 4).
     */
    override val files: BackupFiles = BackupFiles.None

    /**
     * The sweep of every start, in a turn of the snackbar, so that no Undo
     * is made or written meanwhile. If the database refuses it, no backup is
     * made (spec, "A write fails").
     *
     * A write-ahead file that could not be cut does not stop a backup: what
     * a backup holds is read from the records, not from the files of the
     * database.
     */
    override val wipe: BackupWipe = BackupWipe.BeforeEach {
        snackbars.inTurn { openUndo -> repository.sweep(openUndo) }
        true
    }
}

/**
 * The records of Calendar in a backup and out of one
 * (docs/apps/calendar/spec.md, "Backup contents"): four record types, named
 * after their tables, and no files. [CalendarBackupCodec] has their bytes.
 *
 * [list] is one snapshot of every record, deleted ones too. It gives a page
 * of [RECORDS_AT_A_TIME] records before it reads the next, so 20,000 events
 * are never in memory at once.
 *
 * [restore] takes the records in one write transaction. At the first thing
 * that this version cannot read it throws [UnreadableBackupException], and
 * nothing changes. Of two versions of a record the newer edit stays, and
 * with the same `updatedAt` the stored one.
 *
 * The transaction runs inside [restoring], which does what follows a
 * restore. It gives the timing key ([Item.timingKey]) of each event and
 * changed occurrence it took that has a reminder, by `id`: those remind
 * from now on. What follows must catch what the database refuses, since the
 * records are written by then.
 */
class CalendarBackupContent(
    private val database: CalendarDatabase,
    clock: Clock,
    ids: IdSource,
    private val restoring: suspend (write: suspend () -> Map<String, String>) -> Unit,
) : BackupContent {
    // takeFromBackup keeps the record fields that it is given: the clock and the source of IDs are never used for it.
    private val calendars = RecordWriter(database, database.calendars(), clock, ids)
    private val events = RecordWriter(database, database.events(), clock, ids)
    private val occurrences = RecordWriter(database, database.occurrences(), clock, ids)
    private val settings = RecordWriter(database, database.settings(), clock, ids)

    override val dataVersion: Int = DATA_VERSION

    override suspend fun list(into: BackupSink) {
        database.withReadTransaction {
            // In the read that gives the records: a deleted one that still has its content must not get into the backup.
            if (isAnythingNotWiped()) throw NotWipedException()
            eachRecord(database.calendars()::changedSince) { into.record(CalendarBackupCodec.encode(it)) }
            eachRecord(database.events()::changedSince) { into.record(CalendarBackupCodec.encode(it)) }
            eachRecord(database.occurrences()::changedSince) { into.record(CalendarBackupCodec.encode(it)) }
            eachRecord(database.settings()::changedSince) { into.record(CalendarBackupCodec.encode(it)) }
        }
        into.filesLeftOut(0)
    }

    private suspend fun isAnythingNotWiped(): Boolean = database.calendars().deletedNotWipedIds().isNotEmpty() ||
        database.events().deletedNotWipedIds().isNotEmpty() ||
        database.occurrences().deletedNotWipedIds().isNotEmpty()

    private suspend fun <T : Record<T>> eachRecord(changedSince: suspend (after: Long, limit: Int) -> List<T>, give: suspend (T) -> Unit) {
        var after = BEFORE_FIRST_CHANGE
        do {
            val page = changedSince(after, RECORDS_AT_A_TIME)
            page.forEach { give(it) }
            page.lastOrNull()?.let { after = it.changeNumber }
        } while (page.size == RECORDS_AT_A_TIME)
    }

    override fun checker(dataVersion: Int): BackupChecker = CalendarBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = CalendarBackupChecks(from.dataVersion)
        if (from.fileCount != 0L) throw holdsFiles()
        restoring { takeAll(from, checks) }
    }

    /** The restore's transaction, through [checks]. It gives the timing key of each item with a reminder that it took, by `id`. */
    private suspend fun takeAll(from: CheckedBackup, checks: CalendarBackupChecks): Map<String, String> {
        val reminding = HashMap<String, String>()
        database.withWriteTransaction {
            from.forEachRecord { record ->
                when (val row = checks.take(record)) {
                    is CalendarEntity -> calendars.takeFromBackup(row)
                    is EventEntity ->
                        if (events.takeFromBackup(row) == BackupTake.TAKEN && !row.record.isDeleted && row.remind1 != null) {
                            reminding[row.record.id] = row.toItem().timingKey
                        }
                    is OccurrenceEntity ->
                        if (take(row) && !row.record.isDeleted && row.remind1 != null) {
                            reminding[row.record.id] = row.toItem(eventCalendarId = null).timingKey
                        }
                    is SettingsEntity -> settings.takeFromBackup(row)
                    else -> error("take gives only the four record types")
                }
            }
            checks.end()
        }
        return reminding
    }

    /** Takes one single date. True if it is stored now. */
    private suspend fun take(row: OccurrenceEntity): Boolean {
        val before = if (row.cancelled == 1) database.occurrences().find(row.record.id) else null
        val isTaken = occurrences.takeFromBackup(row) == BackupTake.TAKEN
        // A date that was changed here and cancelled later elsewhere loses its words. That is no deletion, so nothing else notes it.
        if (isTaken && before?.cancelled == 0) database.oweRewrite()
        return isTaken
    }

    /** The data version, and the size of a page of records. */
    companion object {
        /** The data version that Calendar writes and reads. */
        const val DATA_VERSION: Int = 1

        /** How many records of one table a backup reads at a time. */
        const val RECORDS_AT_A_TIME: Int = 1_000
    }
}

/**
 * Every check that a restore makes before it writes, for a backup of the
 * data version [dataVersion]. The check of a backup makes the same ones, so
 * a restore takes every backup that the check took.
 */
internal class CalendarBackupChecks(dataVersion: Int) : BackupChecker {
    private val seen =
        listOf(CalendarEntity.TABLE, EventEntity.TABLE, OccurrenceEntity.TABLE, SettingsEntity.TABLE).associateWith { HashSet<String>() }

    init {
        if (dataVersion != CalendarBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** The calendar, the event, the single date or the settings that [record] holds. */
    fun take(record: BackupRecord): Record<*> {
        val ofItsType = seen[record.type] ?: throw UnreadableBackupException("a record of the type ${record.type}")
        // Of two records with one ID only one would stay, although the question counted both.
        if (!ofItsType.add(record.fields.id)) throw UnreadableBackupException("a record ID is there twice")
        return CalendarBackupCodec.decode(record)
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) = throw holdsFiles()

    override fun end() = Unit
}

private fun holdsFiles() = UnreadableBackupException("the backup holds files")
