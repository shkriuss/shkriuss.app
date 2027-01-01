package app.shkriuss.feature.tasks

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SyncTaken
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.SyncChange
import app.shkriuss.core.sync.SyncContent
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.feature.tasks.data.TaskEntity
import app.shkriuss.feature.tasks.data.TaskListEntity
import app.shkriuss.feature.tasks.data.TasksDatabase
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * A task that sync took from another phone, as it took it ([row], with
 * change number 0), whose entries must follow it: it was new here, came
 * back after a delete, is open again, has a new due day, repeat, days or
 * reminder time, or came done or deleted (docs/apps/tasks/spec.md, "Every
 * phone reminds").
 */
class SyncedTask(val row: TaskEntity) {
    /** The task's `id`. */
    val id: String get() = row.record.id

    /**
     * True if [stored], the task as it is stored now, is the version that
     * came, or a newer one, with the due day, repeat, days, reminder time,
     * done and delete it came with. Its title and list may differ: a new
     * title or list made on this phone in the meantime moves no entries,
     * so the entries must still follow, and it only makes the version
     * newer. A page that rolled back left an older version, which never
     * counts, even where its due day and time are the same, as after a new
     * time and then the old time again in one page.
     */
    fun isStoredAsItCame(stored: TaskEntity?): Boolean =
        stored != null &&
            stored.record.updatedAt >= row.record.updatedAt &&
            sameReminder(stored, row)

    /** Names the task and never shows its title. */
    override fun toString(): String = "SyncedTask"

    /** How two versions of a task compare. */
    companion object {
        /**
         * True if [a] and [b] remind alike: both deleted or both not, both
         * done or both open, and the same due day, repeat, days, day the
         * repeat counts from and reminder time.
         */
        fun sameReminder(a: TaskEntity, b: TaskEntity): Boolean =
            a.record.isDeleted == b.record.isDeleted &&
                (a.doneAt == null) == (b.doneAt == null) &&
                TasksRepository.sameWhen(a, b)
    }
}

/**
 * Tasks' records for sync (docs/apps/tasks/spec.md, "Sync"): every list
 * and every task, deleted ones too, as a backup holds them, in data
 * version 1 ([TasksBackupCodec]). Tasks stores no files and wipes
 * nothing, so it holds no record back, and the parts of [SyncContent] for
 * streams and file keys have nothing to do.
 *
 * Every write of a record that came goes through `RecordWriter.takeFromSync`
 * of its table. The mark, the snooze and `showing` stay on this phone, so
 * [take] keeps, in memory, each task that the entries must follow: new
 * here, back after a delete, open again, a new due day, repeat, days or
 * reminder time, done or deleted. A new title or list alone is not kept,
 * and a list never is: a list has no entries. Once a page is written,
 * [afterPage] gives what was kept to [afterFetch],
 * `TasksRepository.afterSync`, which follows only those still stored as
 * they came ([SyncedTask.isStoredAsItCame]) and still kept here once it
 * holds the lock of the entries, and calls back once their entries are
 * written: then they are forgotten. After the last page,
 * [afterImport] does the same with what is left, and lets the
 * notifications follow also when nothing is. Sync makes its calls one at
 * a time, so [take], [afterPage] and [afterImport] never run together.
 */
class TasksSyncContent(
    private val database: TasksDatabase,
    clock: Clock,
    ids: IdSource,
    private val afterFetch: suspend (taken: List<SyncedTask>, stillKept: (SyncedTask) -> Boolean, written: () -> Unit) -> Unit,
) : SyncContent {
    // takeFromSync keeps the record fields it is given; the clock and the ID source are never used for it.
    private val lists = RecordWriter(database, database.lists(), clock, ids)
    private val tasks = RecordWriter(database, database.tasks(), clock, ids)

    /** What the entries must follow, by `id`, since the last [afterImport]. */
    private val taken = LinkedHashMap<String, SyncedTask>()

    override val dataVersion: Int = TasksBackupContent.DATA_VERSION

    override val wipes: Boolean = false

    override suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange> {
        // Each table gives its lowest change numbers; the lowest of the two lists together are the lowest of both.
        val changed = database.lists().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) } +
            database.tasks().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) }
        return changed.sortedBy { it.changeNumber }.take(limit)
    }

    /**
     * The record with [id], deleted or not. A deleted record whose own ID
     * is not a version 4 UUID counts as not stored ([TaskRules.isLeftOut]):
     * no phone can take it, so it never goes into a batch. Its change
     * still counts in [changesSince], and sync drops it from **To send**
     * when it finds no record.
     */
    override suspend fun find(id: String): SyncRecord? =
        database.tasks().find(id)?.takeUnless { TaskRules.isLeftOut(it.record) }?.let(::syncRecordOf)
            ?: database.lists().find(id)?.takeUnless { TaskRules.isLeftOut(it.record) }?.let(::syncRecordOf)

    /**
     * A record that came, read as a restore reads it, but with no text
     * cleaned: the same types, the same lengths and the same limits. Tasks
     * has one data version, so a record of another one is not valid.
     */
    override fun read(dataVersion: Int, entry: BackupRecord): SyncRecord? {
        if (dataVersion != TasksBackupContent.DATA_VERSION) return null
        return try {
            when (entry.type) {
                TaskListEntity.TABLE -> SyncRecord(TasksBackupCodec.encode(TasksBackupCodec.decodeList(entry)))
                else -> SyncRecord(TasksBackupCodec.encode(TasksBackupCodec.decodeTask(entry)))
            }
        } catch (_: UnreadableBackupException) {
            null
        }
    }

    override suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        if (record.entry.type == TaskListEntity.TABLE) {
            val came = TasksBackupCodec.decodeList(record.entry)
            return lists.takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }
        }
        val came = TasksBackupCodec.decodeTask(record.entry)
        val before = database.tasks().find(came.record.id)
        val result = tasks.takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }
        if (result.answer == SyncTake.TAKEN) note(before, came)
        return result
    }

    /**
     * Keeps [came] if the entries must follow it, after [before], the task
     * as this phone stored it. Of several versions in one fetch, the last
     * one is kept if any of them was.
     */
    private fun note(before: TaskEntity?, came: TaskEntity) {
        val follows = if (before == null) !came.record.isDeleted else !SyncedTask.sameReminder(before, came)
        synchronized(taken) {
            if (!follows && came.record.id !in taken) return
            taken[came.record.id] = SyncedTask(came)
        }
    }

    /**
     * Forgets what was kept for [ids]: a write of the app's own moved
     * their entries since, while it held the lock of the entries, so the
     * step after a page must not follow them, even where the stored
     * version looks as it came again, as after a new time and the old one
     * back, or a delete and **Undo**.
     */
    fun forget(ids: Collection<String>) {
        synchronized(taken) { ids.forEach { taken.remove(it) } }
    }

    /** Tasks' records have no wrapped file key. */
    override fun fileKeysOnlyOnThisPhone(): Boolean = false

    /** Tasks stores no streams. */
    override fun hasStream(fileId: String, length: Long): Boolean = false

    override fun mayHaveStream(fileId: String, length: Long): Boolean = false

    /** Never called: [hasStream] finds none. */
    override fun openStream(fileId: String): InputStream = throw IllegalStateException("Tasks stores no streams")

    /** No record of Tasks names a stream, so none is wanted: it is deleted. */
    override suspend fun moveStreamIn(fileId: String, fetched: File): Boolean {
        fetched.delete()
        return false
    }

    /** Tasks stores no streams, so there is none to remove. */
    override suspend fun removeStream(fileId: String) = Unit

    /**
     * After a page is written: the entries and the notifications follow
     * what it brought, so that no alarm runs on a new reminder with an
     * old snooze until the last page. It never throws, as
     * [SyncContent.afterPage] asks: the page is written already. If it
     * fails before the entries are written, as when the database cannot be
     * read now, what was kept stays kept, for the next page or
     * [afterImport]; if it fails after, as when a notification cannot be
     * taken away, the next start's review and the next change let the
     * notifications follow.
     */
    override suspend fun afterPage() {
        if (synchronized(taken) { taken.isEmpty() }) return
        try {
            follow()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Kept, or already written: the next page or the step after the last page does what is left.
        }
    }

    /**
     * After the last page of a fetch: the entries and the notifications
     * follow what came and is left, as after a restore, and the alarms are
     * set again also when nothing is left. If the database cannot be read
     * now, what was kept stays kept, and sync calls this again.
     */
    override suspend fun afterImport() = follow()

    /**
     * Gives [afterFetch] all that was kept, and forgets it once
     * [afterFetch] says that the entries are written: a failure before,
     * as a database that cannot be read, keeps it for the next try, and a
     * failure after, of what lets the notifications follow, never writes
     * the entries again later, over a snooze set in between. Whether a
     * task is still kept is asked again inside the lock: a write of the
     * app's own between this list and the lock made this forget it.
     */
    private suspend fun follow() {
        val noted = synchronized(taken) { taken.values.toList() }
        afterFetch(
            noted,
            // Read again once the repository holds the lock of the entries: a write of the app's own may have made this forget some.
            { synced -> synchronized(taken) { taken[synced.id] === synced } },
        ) { synchronized(taken) { noted.forEach { if (taken[it.id] === it) taken.remove(it.id) } } }
    }

    /** Tasks has no file keys to seal again. */
    override suspend fun sealFileKeysAgain() = Unit

    private fun syncRecordOf(row: TaskEntity): SyncRecord = SyncRecord(TasksBackupCodec.encode(row), changeNumber = row.changeNumber)

    private fun syncRecordOf(row: TaskListEntity): SyncRecord = SyncRecord(TasksBackupCodec.encode(row), changeNumber = row.changeNumber)
}
