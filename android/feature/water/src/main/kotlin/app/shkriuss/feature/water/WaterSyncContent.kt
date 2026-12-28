package app.shkriuss.feature.water

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SyncTaken
import app.shkriuss.core.sync.SyncChange
import app.shkriuss.core.sync.SyncContent
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.feature.water.data.GoalEntity
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.data.SettingsEntity
import app.shkriuss.feature.water.data.WaterDatabase
import java.io.File
import java.io.InputStream

/**
 * Water's records for sync (docs/apps/water/spec.md, "Sync"): drinks,
 * goals and the settings record, each as a backup holds it, in data
 * version 1 ([WaterBackupCodec]). Water stores no files and wipes nothing,
 * so it holds no record back, and the parts of [SyncContent] for streams
 * and file keys have nothing to do.
 *
 * Every write of a record that came goes through `RecordWriter.takeFromSync`
 * of its table. After the last page of a fetch, [afterFetch] lets the
 * reminders follow the data, as after a restore.
 */
class WaterSyncContent(
    private val database: WaterDatabase,
    clock: Clock,
    ids: IdSource,
    private val afterFetch: suspend () -> Unit,
) : SyncContent {
    // takeFromSync keeps the record fields it is given; the clock and the ID source are never used for it.
    private val drinks = RecordWriter(database, database.intake(), clock, ids)
    private val goals = RecordWriter(database, database.goals(), clock, ids)
    private val settings = RecordWriter(database, database.settings(), clock, ids)

    override val dataVersion: Int = WaterBackupContent.DATA_VERSION

    override val wipes: Boolean = false

    override suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange> {
        // Each table gives its lowest change numbers; the lowest of the three lists together are the lowest of all.
        val changed = database.intake().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) } +
            database.goals().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) } +
            database.settings().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) }
        return changed.sortedBy { it.changeNumber }.take(limit)
    }

    override suspend fun find(id: String): SyncRecord? =
        database.intake().find(id)?.let { recordOf(WaterBackupCodec.encode(it), it.changeNumber) }
            ?: database.goals().find(id)?.let { recordOf(WaterBackupCodec.encode(it), it.changeNumber) }
            ?: database.settings().find(id)?.let { recordOf(WaterBackupCodec.encode(it), it.changeNumber) }

    /**
     * A record that came, read as a restore reads it: the same types, the
     * same lengths and the same limits. Water has one data version, so a
     * record of another one is not valid.
     */
    override fun read(dataVersion: Int, entry: BackupRecord): SyncRecord? {
        if (dataVersion != WaterBackupContent.DATA_VERSION) return null
        return try {
            recordOf(encodeAgain(WaterBackupCodec.decode(entry)), 0)
        } catch (_: UnreadableBackupException) {
            null
        }
    }

    override suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken =
        when (val row = WaterBackupCodec.decode(record.entry)) {
            is IntakeEntity -> drinks.takeFromSync(row, { yields(syncRecordOf(it)) }) { stored, came -> tie(syncRecordOf(stored), syncRecordOf(came)) }
            is GoalEntity -> goals.takeFromSync(row, { yields(syncRecordOf(it)) }) { stored, came -> tie(syncRecordOf(stored), syncRecordOf(came)) }
            is SettingsEntity -> settings.takeFromSync(row, { yields(syncRecordOf(it)) }) { stored, came -> tie(syncRecordOf(stored), syncRecordOf(came)) }
            else -> error("decode gives only the three record types")
        }

    /** Water's records have no wrapped file key. */
    override fun fileKeysOnlyOnThisPhone(): Boolean = false

    /** Water stores no streams. */
    override fun hasStream(fileId: String, length: Long): Boolean = false

    override fun mayHaveStream(fileId: String, length: Long): Boolean = false

    /** Never called: [hasStream] finds none. */
    override fun openStream(fileId: String): InputStream = throw IllegalStateException("Water stores no streams")

    /** No record of Water names a stream, so none is wanted: it is deleted. */
    override suspend fun moveStreamIn(fileId: String, fetched: File): Boolean {
        fetched.delete()
        return false
    }

    /** Water stores no streams, so there is none to remove. */
    override suspend fun removeStream(fileId: String) = Unit

    override suspend fun afterImport() = afterFetch()

    /** Water has no file keys to seal again. */
    override suspend fun sealFileKeysAgain() = Unit

    private fun syncRecordOf(row: Record<*>): SyncRecord = recordOf(encodeAgain(row), row.changeNumber)

    private fun recordOf(entry: BackupRecord, changeNumber: Long) = SyncRecord(entry, changeNumber = changeNumber)

    /** The backup record of one of the three rows. */
    private fun encodeAgain(row: Record<*>): BackupRecord = when (row) {
        is IntakeEntity -> WaterBackupCodec.encode(row)
        is GoalEntity -> WaterBackupCodec.encode(row)
        is SettingsEntity -> WaterBackupCodec.encode(row)
        else -> error("Water has three record types")
    }
}
