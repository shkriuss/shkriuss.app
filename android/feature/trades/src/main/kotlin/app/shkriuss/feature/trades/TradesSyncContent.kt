package app.shkriuss.feature.trades

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SyncTaken
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.NoSyncFiles
import app.shkriuss.core.sync.SyncChange
import app.shkriuss.core.sync.SyncContent
import app.shkriuss.core.sync.SyncFiles
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import app.shkriuss.feature.trades.data.TradesDatabase
import kotlin.coroutines.cancellation.CancellationException

/**
 * The records of Trades in sync (docs/apps/trades/spec.md, "What syncs"):
 * every trade, every buy and sell, and the settings, each as a backup holds
 * it ([TradesBackupCodec]).
 *
 * Trades wipes, so a deleted record goes only in its wiped form
 * ([SyncContent.wipes]). The content alone says whether it is wiped: a
 * record that is not deleted never looks so, and neither does one whose
 * **Undo** is open. So nothing here asks the snackbar.
 *
 * When a page takes a trade that is deleted and wiped, or a buy or sell of
 * one, the older buys and sells of that trade go with the trade's time, in
 * the page's transaction ([TradesRepository.deleteFillsOfWiped], ADR 0046).
 * A trade that was deleted here and whose Undo is open is not wiped, so
 * nothing goes with it yet.
 *
 * Sync makes its calls one at a time, so [take], [afterPage] and
 * [afterImport] never run together.
 */
class TradesSyncContent(
    private val database: TradesDatabase,
    private val repository: TradesRepository,
    clock: Clock,
    ids: IdSource,
) : SyncContent {
    // takeFromSync keeps the record fields that it is given: the clock and the source of IDs are never used for it.
    private val trades = RecordWriter(database, database.trades(), clock, ids)
    private val fills = RecordWriter(database, database.fills(), clock, ids)
    private val settings = RecordWriter(database, database.settings(), clock, ids)

    /** True once a page took content away here, until the write-ahead file, which still holds it, was cut. */
    @Volatile
    private var mustCut = false

    override val dataVersion: Int = TradesBackupContent.DATA_VERSION

    override val wipes: Boolean = true

    override val files: SyncFiles = NoSyncFiles

    override suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange> {
        // Each table gives its lowest change numbers. The lowest of the three lists together are the lowest of all.
        val changed: List<Record<*>> = database.trades().changedSince(afterChangeNumber, limit) +
            database.fills().changedSince(afterChangeNumber, limit) +
            database.settings().changedSince(afterChangeNumber, limit)
        return changed.sortedBy { it.changeNumber }.take(limit).map { SyncChange(it.record.id, it.changeNumber) }
    }

    override suspend fun find(id: String): SyncRecord? =
        (database.fills().find(id) ?: database.trades().find(id) ?: database.settings().find(id))?.let(::syncRecordOf)

    /** A record that came, or null where a restore would refuse it. Trades has one data version, so one of another is not valid. */
    override fun read(dataVersion: Int, entry: BackupRecord): SyncRecord? {
        if (dataVersion != TradesBackupContent.DATA_VERSION) return null
        return try {
            syncRecordOf(TradesBackupCodec.decode(entry))
        } catch (_: UnreadableBackupException) {
            null
        }
    }

    override suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        val came = TradesBackupCodec.decode(record.entry)
        val taken = when (came) {
            is TradeEntity -> trades.take(came, yields, tie)
            is FillEntity -> fills.take(came, yields, tie)
            is SettingsEntity -> settings.take(came, yields, tie)
            else -> error("decode gives only the three record types")
        }
        if (taken.answer == SyncTake.TAKEN) {
            val gone = when {
                came is TradeEntity && came.record.isDeleted -> repository.deleteFillsOfWiped(came.record.id)
                came is FillEntity && !came.record.isDeleted -> repository.deleteFillsOfWiped(came.tradeId)
                else -> 0
            }
            if (came.record.isDeleted || gone > 0) mustCut = true
        }
        return taken
    }

    private suspend fun <T : Record<T>> RecordWriter<T>.take(
        came: T,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken = takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }

    /**
     * Cuts the write-ahead file after a page that took content away, as
     * after every wipe. It never throws: what it leaves undone, the next
     * page, the next wipe or the next start does.
     */
    override suspend fun afterPage() {
        if (!mustCut) return
        try {
            mustCut = !repository.cutWriteAheadFile()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Not cut: it is still due.
        }
    }

    /** What [afterPage] left undone. Trades sets no alarm. */
    override suspend fun afterImport() = afterPage()

    private fun syncRecordOf(row: Record<*>): SyncRecord =
        SyncRecord(TradesBackupCodec.encode(row), wiped = row.record.isDeleted && isWiped(row), changeNumber = row.changeNumber)

    /** True if [row] is in its wiped form. The settings have none, because they are never deleted. */
    private fun isWiped(row: Record<*>): Boolean = when (row) {
        is TradeEntity -> row == TradesRules.wiped(row)
        is FillEntity -> row == TradesRules.wiped(row)
        else -> false
    }
}
