package app.shkriuss.feature.reminders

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
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * A reminder that sync took from another phone, as it took it ([row], with
 * change number 0), and whether it counts from now on this phone
 * ([countsFromNow]): it was new here, came back after a delete, or had a
 * new date, time or repeat (docs/apps/reminders/spec.md, "Every phone
 * reminds").
 */
class SyncedReminder(val row: ReminderEntity, val countsFromNow: Boolean) {
    /** The reminder's `id`. */
    val id: String get() = row.record.id

    /**
     * True if [stored], the reminder as it is stored now, is the version
     * that came, or a newer one, with the date, time, repeat and delete it
     * came with. Its title may differ: a new title made on this phone in
     * the meantime moves no entries, so the entries must still follow, and
     * it only makes the version newer. A page that rolled back left an
     * older version, which never counts, even where its date and time are
     * the same, as after a new time and then the old time again in one
     * page.
     */
    fun isStoredAsItCame(stored: ReminderEntity?): Boolean =
        stored != null &&
            stored.record.updatedAt >= row.record.updatedAt &&
            stored.record.isDeleted == row.record.isDeleted &&
            sameTime(stored, row)

    /** Names the reminder and never shows its title. */
    override fun toString(): String = "SyncedReminder(countsFromNow $countsFromNow)"

    /** How two versions of a reminder compare. */
    companion object {
        /** True if [a] and [b] show at the same times: the same date, time, repeat and days. */
        fun sameTime(a: ReminderEntity, b: ReminderEntity): Boolean =
            a.day == b.day && a.minuteOfDay == b.minuteOfDay && a.repeat == b.repeat && a.weekdays == b.weekdays
    }
}

/**
 * Reminders' records for sync (docs/apps/reminders/spec.md, "Sync"): every
 * reminder, deleted ones too, as a backup holds it, in data version 1
 * ([RemindersBackupCodec]). Reminders stores no files and wipes nothing,
 * so it holds no record back, and the parts of [SyncContent] for streams
 * and file keys have nothing to do.
 *
 * Every write of a record that came goes through `RecordWriter.takeFromSync`.
 * The mark, the snooze and `showing` stay on this phone, so [take] keeps,
 * in memory, each reminder that the entries must follow: new here, back
 * after a delete, a new date, time or repeat, or deleted. A new title
 * alone is not kept. Once a page is written, [afterPage] gives what was
 * kept to [afterFetch], `RemindersRepository.afterSync`, which follows
 * only those still stored as they came ([SyncedReminder.isStoredAsItCame])
 * and still kept here once it holds the lock of the entries, and calls
 * back once their entries are written: then they are forgotten. After the last page, [afterImport] does the same with what
 * is left, and lets the notifications follow also when nothing is. Sync
 * makes its calls one at a time, so [take], [afterPage] and [afterImport]
 * never run together.
 */
class RemindersSyncContent(
    private val database: RemindersDatabase,
    clock: Clock,
    ids: IdSource,
    private val afterFetch: suspend (taken: List<SyncedReminder>, stillKept: (SyncedReminder) -> Boolean, written: () -> Unit) -> Unit,
) : SyncContent {
    // takeFromSync keeps the record fields it is given; the clock and the ID source are never used for it.
    private val reminders = RecordWriter(database, database.reminders(), clock, ids)

    /** What the entries must follow, by `id`, since the last [afterImport]. */
    private val taken = LinkedHashMap<String, SyncedReminder>()

    override val dataVersion: Int = RemindersBackupContent.DATA_VERSION

    override val wipes: Boolean = false

    override suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange> =
        database.reminders().changedSince(afterChangeNumber, limit).map { SyncChange(it.record.id, it.changeNumber) }

    override suspend fun find(id: String): SyncRecord? =
        database.reminders().find(id)?.let { SyncRecord(RemindersBackupCodec.encode(it), changeNumber = it.changeNumber) }

    /**
     * A record that came, read as a restore reads it, but with no text
     * cleaned: the same type, the same length and the same limits. Reminders
     * has one data version, so a record of another one is not valid.
     */
    override fun read(dataVersion: Int, entry: BackupRecord): SyncRecord? {
        if (dataVersion != RemindersBackupContent.DATA_VERSION) return null
        return try {
            SyncRecord(RemindersBackupCodec.encode(RemindersBackupCodec.decode(entry)))
        } catch (_: UnreadableBackupException) {
            null
        }
    }

    override suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        val came = RemindersBackupCodec.decode(record.entry)
        val before = database.reminders().find(came.record.id)
        val result = reminders.takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }
        if (result.answer == SyncTake.TAKEN) note(before, came)
        return result
    }

    /**
     * Keeps [came] if the entries must follow it, after [before], the
     * reminder as this phone stored it. Of several versions in one fetch,
     * the last one is kept, and it counts from now if any of them did.
     */
    private fun note(before: ReminderEntity?, came: ReminderEntity) {
        val wasLive = before != null && !before.record.isDeleted
        val isLive = !came.record.isDeleted
        val counts = isLive && (before == null || !wasLive || !SyncedReminder.sameTime(before, came))
        val goes = wasLive && !isLive
        synchronized(taken) {
            val earlier = taken[came.record.id]
            if (earlier == null && !counts && !goes) return
            taken[came.record.id] = SyncedReminder(came, countsFromNow = counts || earlier?.countsFromNow == true)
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

    /** Reminders' records have no wrapped file key. */
    override fun fileKeysOnlyOnThisPhone(): Boolean = false

    /** Reminders stores no streams. */
    override fun hasStream(fileId: String, length: Long): Boolean = false

    override fun mayHaveStream(fileId: String, length: Long): Boolean = false

    /** Never called: [hasStream] finds none. */
    override fun openStream(fileId: String): InputStream = throw IllegalStateException("Reminders stores no streams")

    /** No record of Reminders names a stream, so none is wanted: it is deleted. */
    override suspend fun moveStreamIn(fileId: String, fetched: File): Boolean {
        fetched.delete()
        return false
    }

    /** Reminders stores no streams, so there is none to remove. */
    override suspend fun removeStream(fileId: String) = Unit

    /**
     * After a page is written: the entries and the notifications follow
     * what it brought, so that no alarm runs on a new time with an old
     * mark until the last page. It never throws, as [SyncContent.afterPage]
     * asks: the page is written already. If it fails before the entries
     * are written, as when the database cannot be read now, what was kept
     * stays kept, for the next page or [afterImport]; if it fails after,
     * as when a notification cannot be taken away, the next start's
     * review and the next change let the notifications follow.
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
     * reminder is still kept is asked again inside the lock: a write of
     * the app's own between this list and the lock made this forget it.
     */
    private suspend fun follow() {
        val noted = synchronized(taken) { taken.values.toList() }
        afterFetch(
            noted,
            // Read again once the repository holds the lock of the entries: a write of the app's own may have made this forget some.
            { synced -> synchronized(taken) { taken[synced.id] === synced } },
        ) { synchronized(taken) { noted.forEach { if (taken[it.id] === it) taken.remove(it.id) } } }
    }

    /** Reminders has no file keys to seal again. */
    override suspend fun sealFileKeysAgain() = Unit

    private fun syncRecordOf(row: ReminderEntity): SyncRecord = SyncRecord(RemindersBackupCodec.encode(row), changeNumber = row.changeNumber)
}
