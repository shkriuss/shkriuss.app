package app.shkriuss.feature.trades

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
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import app.shkriuss.feature.trades.data.TradesDatabase

/**
 * What Trades says about its backups, beside its records
 * (docs/apps/trades/spec.md, "As in Water, Tasks and Budget" and "Backup
 * contents").
 */
class TradesBackup(repository: TradesRepository, snackbars: TradesSnackbars) : AppBackup {
    /** The dialogs count the trades: "It holds 420 trades." */
    override val countedType: String = TradeEntity.TABLE

    /**
     * Trades stores no files. A later version of Trades that does MUST
     * CHANGE THIS FIRST: until then, a pending move of the file keys deletes
     * the key that its files need (Water's spec, "Files", point 4).
     */
    override val files: BackupFiles = BackupFiles.None

    /**
     * The sweep of every start, in a turn of the snackbar, so that no Undo
     * is made or written meanwhile. If the database refuses it, no backup is
     * made ("A write fails").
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
 * The records of Trades in a backup and out of one
 * (docs/apps/trades/spec.md, "Backup contents"): three record types, named
 * after their tables, and no files. [TradesBackupCodec] has their bytes.
 *
 * [list] is one snapshot of every record, deleted ones too. It gives a page
 * of [RECORDS_AT_A_TIME] records before it reads the next, so 50,000 buys
 * and sells are never in memory at once.
 *
 * [restore] takes the records in one write transaction. At the first thing
 * that this version cannot read it throws [UnreadableBackupException], and
 * nothing changes. Of two versions of a record the newer edit stays, and
 * with the same `updatedAt` the stored one. Then comes [afterRestore], the
 * sweep of every start, which must catch what the database refuses: the
 * records are written by then.
 */
class TradesBackupContent(
    private val database: TradesDatabase,
    clock: Clock,
    ids: IdSource,
    private val afterRestore: suspend () -> Unit,
) : BackupContent {
    // takeFromBackup keeps the record fields that it is given: the clock and the source of IDs are never used for it.
    private val trades = RecordWriter(database, database.trades(), clock, ids)
    private val fills = RecordWriter(database, database.fills(), clock, ids)
    private val settings = RecordWriter(database, database.settings(), clock, ids)

    override val dataVersion: Int = DATA_VERSION

    override suspend fun list(into: BackupSink) {
        database.withReadTransaction {
            // In the read that gives the records: a deleted one that still has its content must not get into the backup.
            if (database.trades().deletedNotWipedIds().isNotEmpty() || database.fills().deletedNotWipedIds().isNotEmpty()) {
                throw NotWipedException()
            }
            eachRecord(database.trades()::changedSince) { into.record(TradesBackupCodec.encode(it)) }
            eachRecord(database.fills()::changedSince) { into.record(TradesBackupCodec.encode(it)) }
            eachRecord(database.settings()::changedSince) { into.record(TradesBackupCodec.encode(it)) }
        }
        into.filesLeftOut(0)
    }

    private suspend fun <T : Record<T>> eachRecord(changedSince: suspend (after: Long, limit: Int) -> List<T>, give: suspend (T) -> Unit) {
        var after = BEFORE_FIRST_CHANGE
        do {
            val page = changedSince(after, RECORDS_AT_A_TIME)
            page.forEach { give(it) }
            page.lastOrNull()?.let { after = it.changeNumber }
        } while (page.size == RECORDS_AT_A_TIME)
    }

    override fun checker(dataVersion: Int): BackupChecker = TradesBackupChecks(dataVersion)

    override suspend fun restore(from: CheckedBackup) {
        val checks = TradesBackupChecks(from.dataVersion)
        if (from.fileCount != 0L) throw holdsFiles()
        database.withWriteTransaction {
            from.forEachRecord { record ->
                when (val row = checks.take(record)) {
                    is TradeEntity -> trades.takeFromBackup(row)
                    is FillEntity -> fills.takeFromBackup(row)
                    is SettingsEntity -> settings.takeFromBackup(row)
                    else -> error("take gives only the three record types")
                }
            }
            checks.end()
        }
        afterRestore()
    }

    /** The data version, and the size of a page of records. */
    companion object {
        /** The data version that Trades writes and reads. A new code in the table of currencies raises it (spec, "Money", point 2). */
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
internal class TradesBackupChecks(dataVersion: Int) : BackupChecker {
    private val seen = listOf(TradeEntity.TABLE, FillEntity.TABLE, SettingsEntity.TABLE).associateWith { HashSet<String>() }

    init {
        if (dataVersion != TradesBackupContent.DATA_VERSION) throw UnreadableBackupException("data version $dataVersion")
    }

    /** The trade, the buy or sell, or the settings that [record] holds. */
    fun take(record: BackupRecord): Record<*> {
        val ofItsType = seen[record.type] ?: throw UnreadableBackupException("a record of the type ${record.type}")
        // Of two records with one ID only one would stay, although the question counted both.
        if (!ofItsType.add(record.fields.id)) throw UnreadableBackupException("a record ID is there twice")
        return TradesBackupCodec.decode(record)
    }

    override fun record(record: BackupRecord) {
        take(record)
    }

    override fun file(id: String, length: Long) = throw holdsFiles()

    override fun end() = Unit
}

private fun holdsFiles() = UnreadableBackupException("the backup holds files")
