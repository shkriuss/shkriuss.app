package app.shkriuss.feature.calendar

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SyncTaken
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.oweRewrite
import app.shkriuss.core.sync.NoSyncFiles
import app.shkriuss.core.sync.SyncChange
import app.shkriuss.core.sync.SyncContent
import app.shkriuss.core.sync.SyncFiles
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.feature.calendar.data.CalendarDatabase
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import app.shkriuss.feature.calendar.data.SettingsEntity
import kotlin.coroutines.cancellation.CancellationException

/**
 * Calendar's records for sync (docs/apps/calendar/spec.md, "Sync"): every
 * calendar, event, single date and settings record, deleted ones too, as a
 * backup holds them, in data version 1 ([CalendarBackupCodec]). Calendar
 * wipes (ADR 0042), so a deleted record goes only in its wiped form: one
 * that is not wiped yet, because its **Undo** is open or its wipe failed,
 * waits on this phone (`SyncContent.wipes`). A cancelled date is not a
 * deleted record: it goes at once. No record that is not deleted is ever in
 * the wiped form, so the wiped form alone says that the content is gone.
 * Calendar stores no files ([files]).
 *
 * Every write of a record that came goes through `RecordWriter.takeFromSync`
 * of its table. What must follow it is done once its page is written, in
 * [afterPage]:
 *
 * 1. The reminders ([ReminderFollower.followingAPage]). [take] keeps, in
 *    memory, each item that came with something new to remind of.
 * 2. A changed date that lost to one that came is deleted and wiped
 *    ([deleteLost]).
 * 3. The write-ahead file still holds the words that a deleted record or a
 *    cancelled date took the place of, so it is checkpointed
 *    ([checkpoint]).
 *
 * Sync makes its calls one at a time, so [take], [afterPage] and
 * [afterImport] never run together.
 */
class CalendarSyncContent(
    private val database: CalendarDatabase,
    private val clock: Clock,
    ids: IdSource,
    private val reminders: ReminderFollower,
    /** Deletes the changed dates that lost, but for one that an open **Undo** is about ([CalendarRepository.deleteLost]). */
    private val deleteLost: suspend () -> Unit,
    /** Moves the write-ahead file into `calendar.db` and cuts it to zero. False if it could not finish now: the next wipe or start does. */
    private val checkpoint: suspend () -> Boolean,
) : SyncContent {
    // takeFromSync keeps the record fields it is given; the clock and the ID source are never used for it.
    private val calendars = RecordWriter(database, database.calendars(), clock, ids)
    private val events = RecordWriter(database, database.events(), clock, ids)
    private val occurrences = RecordWriter(database, database.occurrences(), clock, ids)
    private val settings = RecordWriter(database, database.settings(), clock, ids)

    /** The items that came and count from now, by `id`, until the reminders followed them. */
    private val reminding = LinkedHashMap<String, ItemFromSync>()

    /** True once a page took an event or a single date, until the reminders followed it. */
    @Volatile
    private var isToRemind = false

    /** True once a page took a single date, until [deleteLost] ran. */
    @Volatile
    private var mayHaveLost = false

    /** True once a page took words away here, until [checkpoint] finished. */
    @Volatile
    private var isToTidy = false

    override val dataVersion: Int = CalendarBackupContent.DATA_VERSION

    override val wipes: Boolean = true

    override val files: SyncFiles = NoSyncFiles

    override suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange> {
        // Each table gives its lowest change numbers; the lowest of the four lists together are the lowest of all.
        val changed = database.events().changedSince(afterChangeNumber, limit) +
            database.occurrences().changedSince(afterChangeNumber, limit) +
            database.calendars().changedSince(afterChangeNumber, limit) +
            database.settings().changedSince(afterChangeNumber, limit)
        return changed.map { SyncChange(it.record.id, it.changeNumber) }.sortedBy { it.changeNumber }.take(limit)
    }

    /** The record with [id], in whichever of the four tables holds it, deleted or not. */
    override suspend fun find(id: String): SyncRecord? {
        val row: Record<*>? = database.events().find(id) ?: database.occurrences().find(id) ?: database.calendars().find(id) ?: database.settings().find(id)
        return row?.let(::syncRecordOf)
    }

    /**
     * A record that came, read as a restore reads it, but with no text cleaned
     * ([CalendarBackupCodec.decode]): the same four types and the same limits,
     * the wiped form of a deleted record included. Calendar has one data
     * version, so a record of another one is not valid.
     */
    override fun read(dataVersion: Int, entry: BackupRecord): SyncRecord? {
        if (dataVersion != CalendarBackupContent.DATA_VERSION) return null
        return try {
            syncRecordOf(CalendarBackupCodec.decode(entry))
        } catch (_: UnreadableBackupException) {
            null
        }
    }

    override suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        val result = when (val came = CalendarBackupCodec.decode(record.entry)) {
            is EventEntity -> takeEvent(came, yields, tie)
            is OccurrenceEntity -> takeDate(came, yields, tie)
            is CalendarEntity -> calendars.take(came, yields, tie)
            is SettingsEntity -> settings.take(came, yields, tie)
            else -> error("decode gives only the four record types")
        }
        // The content it replaced is gone from the database, but the write-ahead file still holds it until the checkpoint.
        if (result.answer == SyncTake.TAKEN && record.isDeleted) isToTidy = true
        return result
    }

    private suspend fun takeEvent(
        came: EventEntity,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        val before = database.events().find(came.record.id)?.let(::remindingOf)
        val result = events.take(came, yields, tie)
        if (result.answer == SyncTake.TAKEN) {
            isToRemind = true
            keep(listOfNotNull(before), listOfNotNull(remindingOf(came)))
        }
        return result
    }

    private suspend fun takeDate(
        came: OccurrenceEntity,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken {
        val stored = database.occurrences().find(came.record.id)
        // A wiped record is about no date, and there can be thousands of them.
        val dates = listOfNotNull(stored, came).filterNot { it.record.isDeleted }.map { it.eventId to it.originalDay }.distinct()
        val before = dates.mapNotNull { (eventId, day) -> remindingOn(eventId, day) }
        val result = occurrences.take(came, yields, tie)
        if (result.answer == SyncTake.TAKEN) {
            isToRemind = true
            mayHaveLost = true
            keep(before, dates.mapNotNull { (eventId, day) -> remindingOn(eventId, day) })
            if (came.cancelled == 1 && stored?.cancelled == 0) {
                // A date that was changed here and cancelled later elsewhere loses its words. That is no deletion, so nothing else notes it.
                database.oweRewrite()
                isToTidy = true
            }
        }
        return result
    }

    /** Takes [came] through `takeFromSync` of this table, with [yields] and [tie] given the records as sync sees them. */
    private suspend fun <T : Record<T>> RecordWriter<T>.take(
        came: T,
        yields: (stored: SyncRecord) -> Boolean,
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken = takeFromSync(came, { yields(syncRecordOf(it)) }) { stored, other -> tie(syncRecordOf(stored), syncRecordOf(other)) }

    /**
     * Keeps each of [after], what reminds now, that is not in [before]: it is
     * new here, came back, has another timing or other reminders, or counts
     * now in place of another record. Of several versions in one fetch the
     * last one counts, if any of them was kept.
     */
    private fun keep(before: List<ItemFromSync>, after: List<ItemFromSync>) {
        for (item in after) {
            if (before.none { it.id == item.id && it.timingKey == item.timingKey }) reminding[item.id] = item
        }
    }

    /** [row] as an item that reminds, or null if it is deleted or has no reminder. */
    private fun remindingOf(row: EventEntity): ItemFromSync? =
        if (row.record.isDeleted || row.remind1 == null) null else itemOf(row, row.toItem())

    /** What reminds of the occurrence of the event [eventId] on [day] by itself: its record that counts, if that is a changed one with a reminder. */
    private suspend fun remindingOn(eventId: String, day: Int): ItemFromSync? =
        CalendarRules.theOneThatCounts(database.occurrences().allOf(eventId, day))
            ?.takeIf { it.cancelled == 0 && it.remind1 != null }
            ?.let { itemOf(it, it.toItem(eventCalendarId = null)) }

    private fun itemOf(row: Record<*>, item: Item) = ItemFromSync(item.id, item.timingKey, row.record.updatedAt, takenAt = clock.nowMillis())

    /**
     * After a page is written: the reminders follow what came, so that no
     * alarm runs on a new timing with an old snooze until the last page, and
     * what the page left to delete and to tidy is done. It never throws, as
     * [SyncContent.afterPage] asks: what fails stays noted for the next page
     * and [afterImport]. If Calendar stops first, the next start does it: its
     * sweep, and the reminders, which count only for the timing key they were
     * written for.
     */
    override suspend fun afterPage() {
        trying { if (isToRemind) remind() }
        tidyUp()
    }

    /**
     * After the last page of a fetch: what [afterPage] left undone, and the
     * alarms are set again, also when nothing came. If the database cannot be
     * read now, what was kept stays kept, and sync calls this again.
     */
    override suspend fun afterImport() {
        tidyUp()
        remind()
    }

    /** The items that are kept are forgotten once the reminders followed them. What fails after that follows at the next change or start. */
    private suspend fun remind() {
        reminders.followingAPage(reminding.values.toList())
        reminding.clear()
        isToRemind = false
    }

    private suspend fun tidyUp() {
        trying {
            if (mayHaveLost) deleteLost()
            mayHaveLost = false
        }
        trying { if (isToTidy) isToTidy = !checkpoint() }
    }

    private suspend fun trying(work: suspend () -> Unit) {
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // It stays noted, for the next page or the step after the last one.
        }
    }

    /** [row] as sync sees it. A deleted record exactly in its wiped form is wiped; a record that is not deleted never is. */
    private fun syncRecordOf(row: Record<*>): SyncRecord = SyncRecord(
        CalendarBackupCodec.encode(row),
        wiped = row.record.isDeleted && isWiped(row),
        changeNumber = row.changeNumber,
    )

    private companion object {
        /** True if [row] is in its wiped form. A settings record is never deleted, so it has none. */
        fun isWiped(row: Record<*>): Boolean = when (row) {
            is CalendarEntity -> row == CalendarRules.wiped(row)
            is EventEntity -> row == CalendarRules.wiped(row)
            is OccurrenceEntity -> row == CalendarRules.wiped(row)
            else -> false
        }
    }
}
