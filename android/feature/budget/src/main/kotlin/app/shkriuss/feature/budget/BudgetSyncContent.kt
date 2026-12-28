package app.shkriuss.feature.budget

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SyncTaken
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.SyncChange
import app.shkriuss.core.sync.SyncContent
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * Budget's records for sync (docs/apps/budget/spec.md, "Sync"): every
 * category, entry and limit, and the settings record, deleted ones too,
 * as a backup holds them, in data version 1 ([BudgetBackupCodec]). Budget
 * wipes (ADR 0042), so a deleted record goes only in its wiped form: one
 * that is not wiped yet, because its **Undo** is open or its wipe failed,
 * waits on this phone (`SyncContent.wipes`). No record that is not
 * deleted is ever in the wiped form, so the wiped form alone says that
 * the content is gone. Budget stores no files, so the parts of
 * [SyncContent] for streams and file keys have nothing to do.
 *
 * Every write of a record that came goes through `RecordWriter.takeFromSync`
 * of its table. Budget writes no other record because of it, but for one
 * case: a limit that is older than the deletion of its category is deleted
 * and wiped with the category's time, in the same transaction (spec, "A
 * limit of a deleted category"). A deleted record that came takes the
 * place of the content stored here, which the write-ahead file still
 * holds: so after that page [afterPage] checkpoints, as after every wipe
 * ([checkpoint]). Sync makes its calls one at a time, so [take],
 * [afterPage] and [afterImport] never run together.
 */
class BudgetSyncContent(
    private val database: BudgetDatabase,
    clock: Clock,
    ids: IdSource,
    /** Moves the write-ahead file into `budget.db` and cuts it to zero. False if it could not finish now: the next wipe or start does. */
    private val checkpoint: suspend () -> Boolean,
) : SyncContent {
    // takeFromSync and deleteAndWipeAt keep the times they are given; the clock and the ID source are never used for them.
    private val categories = RecordWriter(database, database.categories(), clock, ids)
    private val entries = RecordWriter(database, database.entries(), clock, ids)
    private val limits = RecordWriter(database, database.limits(), clock, ids)
    private val settings = RecordWriter(database, database.settings(), clock, ids)

    /** True once a page took a deletion here, or deleted a limit with its category, until [afterPage] checkpointed. */
    @Volatile
    private var tidy = false

    override val dataVersion: Int = BudgetBackupContent.DATA_VERSION

    override val wipes: Boolean = true

    override suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange> {
        // Each table gives its lowest change numbers; the lowest of the four lists together are the lowest of all.
        val changed = database.entries().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) } +
            database.categories().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) } +
            database.limits().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) } +
            database.settings().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) }
        return changed.sortedBy { it.changeNumber }.take(limit)
    }

    /** The record with [id], in whichever of the four tables holds it, deleted or not. */
    override suspend fun find(id: String): SyncRecord? =
        (database.entries().find(id) ?: database.categories().find(id) ?: database.limits().find(id) ?: database.settings().find(id))
            ?.let(::syncRecordOf)

    /**
     * A record that came, read as a restore reads it
     * ([BudgetBackupCodec.decode]): the same four types, the same lengths
     * and the same limits, the wiped form of a deleted record included, an
     * ID that is a version 4 UUID, and no deleted settings record. Budget
     * has one data version, so a record of another one is not valid.
     */
    override fun read(dataVersion: Int, entry: BackupRecord): SyncRecord? {
        if (dataVersion != BudgetBackupContent.DATA_VERSION) return null
        return try {
            syncRecordOf(BudgetBackupCodec.decode(entry))
        } catch (_: UnreadableBackupException) {
            null
        }
    }

    override suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        val came = BudgetBackupCodec.decode(record.entry)
        val result = when (came) {
            is EntryEntity -> entries.take(came, yields, tie)
            is CategoryEntity -> categories.take(came, yields, tie)
            is MonthLimitEntity -> limits.take(came, yields, tie)
            is SettingsEntity -> settings.take(came, yields, tie)
            else -> error("decode gives only the four record types")
        }
        if (result.answer != SyncTake.TAKEN) return result
        val withTheirCategory = when (came) {
            is CategoryEntity -> deleteLimitsWithTheirCategory(came.record.id)
            is MonthLimitEntity -> deleteLimitsWithTheirCategory(came.categoryId)
            else -> 0
        }
        // The content it replaced is gone from the database, but the write-ahead file still holds it until the checkpoint.
        if (record.isDeleted || withTheirCategory > 0) tidy = true
        return result
    }

    /**
     * In the transaction of a page that took the category [categoryId] or
     * a limit of it: if the category is deleted and wiped, its limits that
     * are older go with its time. One whose Undo is still open here is not
     * wiped, so its limits stay until the Undo is over
     * ([BudgetRepository.wipe]). Returns how many it wrote.
     */
    private suspend fun deleteLimitsWithTheirCategory(categoryId: String): Int =
        limits.deleteWithTheirCategory(database.limits().olderThanTheirWipedCategory(categoryId))

    /** Takes [came] through `takeFromSync` of this table, with [yields] and [tie] given the records as sync sees them. */
    private suspend fun <T : Record<T>> RecordWriter<T>.take(
        came: T,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken = takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }

    /** Budget's records have no wrapped file key. */
    override fun fileKeysOnlyOnThisPhone(): Boolean = false

    /** Budget stores no streams. */
    override fun hasStream(fileId: String, length: Long): Boolean = false

    override fun mayHaveStream(fileId: String, length: Long): Boolean = false

    /** Never called: [hasStream] finds none. */
    override fun openStream(fileId: String): InputStream = throw IllegalStateException("Budget stores no streams")

    /** No record of Budget names a stream, so none is wanted: it is deleted. */
    override suspend fun moveStreamIn(fileId: String, fetched: File): Boolean {
        fetched.delete()
        return false
    }

    /** Budget stores no streams, so there is none to remove. */
    override suspend fun removeStream(fileId: String) = Unit

    /** No record of Budget names a stream. */
    override suspend fun wantsStream(fileId: String): Boolean = false

    /**
     * After a page is written: if it took a deletion here, or deleted a
     * limit with its category, the write-ahead file is checkpointed, as
     * after every wipe (spec, "Deleting and the wipe", point 5). It pokes
     * nothing. It never throws, as [SyncContent.afterPage] asks: what it
     * leaves undone, the next page, the next wipe or the next start does.
     */
    override suspend fun afterPage() {
        if (!tidy) return
        try {
            tidy = false
            if (!checkpoint()) tidy = true
        } catch (cancelled: CancellationException) {
            tidy = true
            throw cancelled
        } catch (_: Exception) {
            tidy = true
        }
    }

    /** After the last page: what [afterPage] left undone. Budget sets no alarm. */
    override suspend fun afterImport() = afterPage()

    /** Budget has no file keys to seal again. */
    override suspend fun sealFileKeysAgain() = Unit

    /** [row] as sync sees it. A deleted record exactly in its wiped form is wiped; a record that is not deleted never is. */
    private fun syncRecordOf(row: Record<*>): SyncRecord = SyncRecord(
        BudgetBackupCodec.encode(row),
        wiped = row.record.isDeleted && isWiped(row),
        changeNumber = row.changeNumber,
    )

    private companion object {
        /** True if [row] is in its wiped form. A settings record is never deleted, so it has none. */
        fun isWiped(row: Record<*>): Boolean = when (row) {
            is CategoryEntity -> row == BudgetRules.wiped(row)
            is EntryEntity -> row == BudgetRules.wiped(row)
            is MonthLimitEntity -> row == BudgetRules.wiped(row)
            else -> false
        }
    }
}
