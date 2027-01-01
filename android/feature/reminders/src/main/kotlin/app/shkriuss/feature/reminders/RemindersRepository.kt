package app.shkriuss.feature.reminders

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a write of [RemindersRepository] changed, so that the notifications can follow it. */
data class ReminderChange(
    /** What happened. */
    val kind: Kind,
    /** The reminders it happened to. */
    val ids: List<String>,
) {
    /**
     * True if the change pokes the Sync app: every write of Reminders' own,
     * a restore too, but not what sync itself took
     * (docs/apps/reminders/spec.md, "Pokes").
     */
    val pokesSync: Boolean get() = kind != Kind.SYNCED

    /** The writes of docs/apps/reminders/spec.md, "The rule", the table of changes. */
    enum class Kind {
        /** A new reminder. It counts from the minute it was saved. */
        ADDED,

        /** A new date, time or repeat, perhaps with a new title. It counts from now: no snooze, and its notification goes. */
        NEW_TIME,

        /** A new title only. Nothing more: a notification on screen keeps the old title. */
        NEW_TITLE,

        /** Deleted. Its notification, snooze and entries go. */
        DELETED,

        /** Brought back by Undo. It counts from now. */
        BROUGHT_BACK,

        /** Taken from a backup. It counts from the moment of the restore: no snooze, and its notification goes. */
        RESTORED,

        /**
         * Taken from sync, from another phone: new here, back after a
         * delete, a new date, time or repeat, or deleted. It counts from
         * the moment this phone took it, with no snooze, or it is gone. Its
         * notification goes either way. Sync itself wrote it, so the Sync
         * app is not poked.
         */
        SYNCED,
    }
}

/**
 * The reminders of Reminders. Every write goes through one `RecordWriter`,
 * so it is stamped, gets a change number and never removes a row
 * (docs/architecture/data.md). Every read that shows records leaves
 * deleted ones out.
 *
 * After each write, it does the work the write asks of the phone-only
 * [book] (docs/apps/reminders/spec.md, "The mark" and "The rule"): a new
 * reminder, a new date, time or repeat, and Undo count from the current
 * minute, with no snooze and nothing on screen; a delete removes the
 * entries. The current minute is that of the moment the write was asked
 * for: the clock is read once, before the write. So a save that ends in
 * the next minute never makes the mark the very time it saved. That work
 * takes its turn on [turns], the one lock that the handler of an alarm
 * and a press of a button take too, and runs in [work], off the main
 * thread. Then it calls [onChange], so that the notifications follow
 * (`RemindersAlarms.afterChange`).
 *
 * Once a write has begun, it runs to its end, from the database through
 * [onChange], also when its caller is cancelled: a screen that goes away
 * in the middle of a save must not leave a stored reminder with no mark,
 * no alarm, or the notification of its old time. A stop of the process
 * between the database write and the entry is not covered: the reminder
 * then counts from when Reminders next sees it (spec, "The mark", point
 * 2).
 */
class RemindersRepository(
    private val database: RemindersDatabase,
    clock: Clock,
    ids: IdSource,
    private val time: RemindersTime,
    private val book: ReminderBook,
    private val turns: Mutex = Mutex(),
    private val work: CoroutineContext = Dispatchers.IO,
    /**
     * Runs while a write of the app's own still holds [turns], right after
     * it moved the entries of the reminders it names: a new reminder, a
     * new date, time or repeat, a delete, **Undo**, **Delete all** or a
     * restore. Sync forgets there what it kept of them, before any step
     * after a page can take the lock (docs/apps/reminders/spec.md, "Every
     * phone reminds", point 4).
     */
    private val entriesMoved: (ids: Collection<String>) -> Unit = {},
    private val onChange: suspend (ReminderChange) -> Unit = {},
) {
    private val reminders = database.reminders()
    private val writer = RecordWriter(database, reminders, clock, ids)

    /** The failure of Room to start to watch the table, once it happened: Reminders then cannot follow a write until it starts again ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * The reminders that are not deleted, in no order, and again after each
     * write. A read that fails gives its failure and is tried again until
     * it works ([readEach]). While the table cannot be read at all, the
     * reads start again too ([startedAgain]).
     */
    fun reminders(): Flow<Result<List<Reminder>>> =
        database.invalidationTracker.createFlow(ReminderEntity.TABLE)
            .readEach { live() }
            .startedAgain(cannotWatch) { reminders.tryTables() }

    /** The phone-only entries, by reminder `id`. They change after every write, and when an alarm or a button changes them. */
    val entries: StateFlow<Map<String, ReminderEntry>> = book.entries

    /** The reminders that are not deleted, as stored now, in no order. The alarms are read from them. */
    suspend fun live(): List<Reminder> = reminders.live().map(::reminderOf)

    /** The reminder with [id], or null if there is none or it is deleted. */
    suspend fun find(id: String): Reminder? = reminders.find(id)?.takeUnless { it.record.isDeleted }?.let(::reminderOf)

    /**
     * Adds a reminder with [title] and [schedule], unless
     * [ReminderLimits.MOST_REMINDERS] are kept: then it adds none and
     * returns null. Its mark is the current minute of [now], the moment of
     * the save, so a daily 09:00 saved at 09:30 starts tomorrow.
     */
    suspend fun add(title: String, schedule: Schedule, now: ClockReading = time.reading()): Reminder? =
        withContext(NonCancellable) { addWhole(title, schedule, now) }

    private suspend fun addWhole(title: String, schedule: Schedule, now: ClockReading): Reminder? {
        requireStored(title, schedule)
        val created: ReminderEntity? = database.withWriteTransaction {
            if (reminders.liveCount() >= ReminderLimits.MOST_REMINDERS) {
                null
            } else {
                writer.create { fields, number -> entityOf(fields, number, title, schedule) }
            }
        }
        val stored = created ?: return null
        val added = listOf(stored.record.id)
        countFrom(now, added)
        onChange(ReminderChange(ReminderChange.Kind.ADDED, added))
        return reminderOf(stored)
    }

    /**
     * Gives the reminder with [id] the [title] and the [schedule]. With a
     * new schedule, it counts from the current minute of [now], the moment
     * of the save: no snooze, nothing on screen. With a new title only,
     * nothing more changes. Nothing is written if both are as they were.
     * Null if there is no such reminder, or it is deleted.
     */
    suspend fun change(id: String, title: String, schedule: Schedule, now: ClockReading = time.reading()): Reminder? =
        withContext(NonCancellable) { changeWhole(id, title, schedule, now) }

    /**
     * Gives the reminder with [id] the [schedule], and keeps its title as
     * it is stored now. A form whose title is unchanged saves with this, so
     * it never puts back a title that another form changed while it was
     * open. Otherwise as [change].
     */
    suspend fun changeSchedule(id: String, schedule: Schedule, now: ClockReading = time.reading()): Reminder? =
        withContext(NonCancellable) { changeWhole(id, title = null, schedule, now) }

    /** [change], or [changeSchedule] with a [title] of null: the stored title stays. */
    private suspend fun changeWhole(id: String, title: String?, schedule: Schedule, now: ClockReading): Reminder? {
        requireStored(title, schedule)
        val written: Pair<ReminderEntity, ReminderEntity>? = database.withWriteTransaction {
            val before = reminders.find(id)?.takeUnless { it.record.isDeleted }
            val after = before?.let {
                writer.update(id) { stored -> entityOf(stored.record, stored.changeNumber, title ?: stored.title, schedule) }
            }
            if (before == null || after == null) null else before to after
        }
        val (before, after) = written ?: return null
        val kind = when {
            scheduleOf(before) != schedule -> ReminderChange.Kind.NEW_TIME
            before.title != after.title -> ReminderChange.Kind.NEW_TITLE
            else -> return reminderOf(after)
        }
        if (kind == ReminderChange.Kind.NEW_TIME) countFrom(now, listOf(id))
        onChange(ReminderChange(kind, listOf(id)))
        return reminderOf(after)
    }

    /**
     * Gives the reminder with [id] the [title], and keeps its schedule as
     * it is stored now. A form whose date, time and repeat are unchanged
     * saves with this, so it never puts back a schedule that another form
     * changed while it was open. Nothing more changes: a notification on
     * screen keeps the old title. Nothing is written if the title is as it
     * was. Null if there is no such reminder, or it is deleted.
     */
    suspend fun changeTitle(id: String, title: String): Reminder? = withContext(NonCancellable) { changeTitleWhole(id, title) }

    private suspend fun changeTitleWhole(id: String, title: String): Reminder? {
        require(TitleRules.isStored(title)) { "A title is 1 to 200 code points on one line, without spaces at either end" }
        val written: Pair<ReminderEntity, ReminderEntity>? = database.withWriteTransaction {
            val before = reminders.find(id)?.takeUnless { it.record.isDeleted }
            val after = before?.let { writer.update(id) { stored -> stored.copy(title = title) } }
            if (before == null || after == null) null else before to after
        }
        val (before, after) = written ?: return null
        if (before.title != title) onChange(ReminderChange(ReminderChange.Kind.NEW_TITLE, listOf(id)))
        return reminderOf(after)
    }

    /**
     * Marks the reminders [ids] as deleted, in one write. The rows stay,
     * with their content. Their entries go. Returns those that were
     * deleted now: not one that was already deleted or never stored.
     */
    suspend fun delete(ids: List<String>): List<Reminder> = withContext(NonCancellable) { deleteWhole(ids) }

    private suspend fun deleteWhole(ids: List<String>): List<Reminder> {
        val deleted = database.withWriteTransaction { ids.distinct().mapNotNull { writer.markDeleted(it) } }
        if (deleted.isEmpty()) return emptyList()
        val deletedIds = deleted.map { it.record.id }
        withContext(work) {
            turns.withLock {
                book.remove(deletedIds)
                entriesMoved(deletedIds)
            }
        }
        onChange(ReminderChange(ReminderChange.Kind.DELETED, deletedIds))
        return deleted.map(::reminderOf)
    }

    /**
     * Deletes those of the reminders [ids] that are past now, as **Delete
     * all** does: the rule gives them no alarm, with this phone's entries.
     * One that is upcoming again by now stays, for example after **Snooze
     * 10 min** on its notification while the question was open. The check
     * and the write take their turn on [turns], as a press of a button
     * does, so no press comes between them. Returns those that were
     * deleted now.
     */
    suspend fun deletePast(ids: List<String>): List<Reminder> = withContext(NonCancellable) { deletePastWhole(ids.toSet()) }

    private suspend fun deletePastWhole(ids: Set<String>): List<Reminder> {
        val deleted = withContext(work) {
            turns.withLock {
                val now = time.reading()
                val entries = book.entries.value
                // Read and written in one transaction: a save from another form cannot come between them.
                val marked = database.withWriteTransaction {
                    reminders.live()
                        .filter { it.record.id in ids && ReminderLists.alarmOf(reminderOf(it), entries[it.record.id], now) == null }
                        .mapNotNull { writer.markDeleted(it.record.id) }
                }
                book.remove(marked.map { it.record.id })
                entriesMoved(marked.map { it.record.id })
                marked
            }
        }
        if (deleted.isEmpty()) return emptyList()
        onChange(ReminderChange(ReminderChange.Kind.DELETED, deleted.map { it.record.id }))
        return deleted.map(::reminderOf)
    }

    /**
     * Brings back the deleted reminders [ids], as Undo does, in one
     * write. Each counts from the current minute of [now], the moment of
     * Undo. Returns those that came back. Undo may bring the count over
     * the limit of the form.
     */
    suspend fun bringBack(ids: List<String>, now: ClockReading = time.reading()): List<Reminder> =
        withContext(NonCancellable) { bringBackWhole(ids, now) }

    private suspend fun bringBackWhole(ids: List<String>, now: ClockReading): List<Reminder> {
        val back = database.withWriteTransaction { ids.distinct().mapNotNull { writer.restore(it) } }
        if (back.isEmpty()) return emptyList()
        val backIds = back.map { it.record.id }
        countFrom(now, backIds)
        onChange(ReminderChange(ReminderChange.Kind.BROUGHT_BACK, backIds))
        return back.map(::reminderOf)
    }

    /**
     * A restore (docs/apps/reminders/spec.md, "Backup contents", point 3).
     * [write] is its transaction, which writes past this repository and
     * gives the reminders it took, as it wrote them. Then each one that is
     * not deleted counts from the current minute of [now], the moment
     * after the restore: its snooze ends, and its notification goes. One
     * that came back deleted loses its entries, as a delete does. The
     * transaction and the entries take one turn on [turns], so no alarm,
     * press, step after a sync page or save of a new time that comes as
     * the restore ends has its entries written over. Sync writes its rows
     * without [turns], so a row can come between. If the restore took that
     * reminder, its entries make sync forget the row, and they stand: they
     * count from the moment after the restore, about when the step after
     * the page would count from. One that sync deleted keeps the restore's
     * mark only until the `AlarmSource` next runs, which drops it. Then the
     * notifications follow, also when the restore took none. The reminders are as the
     * restore wrote them, so this reads nothing from the database, and a
     * database that refuses a read just after the restore cannot stop it
     * half way. Like every write here, it runs to its end once it has
     * begun.
     */
    suspend fun restore(now: () -> ClockReading = time::reading, write: suspend () -> List<ReminderEntity>) =
        withContext(NonCancellable) { restoreWhole(now, write) }

    private suspend fun restoreWhole(now: () -> ClockReading, write: suspend () -> List<ReminderEntity>) {
        val ids = withContext(work) {
            turns.withLock {
                val taken = write().distinctBy { it.record.id }
                val ids = taken.map { it.record.id }
                if (taken.isNotEmpty()) {
                    val live = taken.filterNot { it.record.isDeleted }.mapTo(HashSet()) { it.record.id }
                    val mark = now().currentMinute
                    book.update(ids) { id, _ -> if (id in live) ReminderEntry(mark = mark) else ReminderEntry() }
                    entriesMoved(ids)
                }
                ids
            }
        }
        onChange(ReminderChange(ReminderChange.Kind.RESTORED, ids))
    }

    /**
     * Repairs the reminders that an older version of Reminders stored
     * outside the limits (docs/apps/reminders/spec.md, "Backup contents",
     * points 5 and 6): with a time of a clock before 1970 or past the year
     * 9999 (ADR 0049), or with a title that has a space at an end or is
     * empty (ADR 0061). A time before 1970 becomes 0, and a time past the
     * year 9999 becomes now (`RecordWriter.repair`); a title becomes
     * [TitleRules.repaired]. Every backup and every other phone refuse
     * such a record. Each repaired
     * record gets a new change number, so sync sends it. No date, time or
     * repeat changes, so no entry and no notification moves. A start runs
     * it, and pokes the Sync app if it repaired any.
     *
     * Each record is repaired in its own write. Throws the database's
     * `SQLException` if one is refused: the records repaired before it stay
     * so, and the next start repairs the rest. Returns how many records it
     * repaired.
     */
    suspend fun repairRecordsOutsideLimits(): Int {
        var repaired = 0
        for (id in reminders.idsOutsideLimits()) {
            if (writer.repair(id) { it.copy(title = TitleRules.repaired(it.title)) } != null) repaired++
        }
        return repaired
    }

    /**
     * Runs after each page of a fetch of sync, and after its last page,
     * with the reminders that the entries must follow, [taken], as sync
     * took them (docs/apps/reminders/spec.md, "Every phone reminds"). Sync
     * wrote them past this repository. Each is followed only if it is
     * still stored as it came ([SyncedReminder.isStoredAsItCame]), read
     * while it holds [turns], so that no write of the app's own, no
     * handler and no press comes between the check and the entries, and
     * only while sync still keeps it then ([stillKept]): a write of the
     * app's own that came after sync handed [taken] on, and before this
     * took its turn, made sync forget it, and its entries stay. One
     * that counts from now gets the current minute of [now] as its mark:
     * its snooze ends, and its notification goes. One that came deleted
     * loses its entries, as a delete does. [written] runs once the entries
     * are written. Then the notifications follow, also when sync took none.
     * Like every write here, it runs to its end once it has begun; a read
     * of the database that fails stops it before any entry is written.
     */
    suspend fun afterSync(
        taken: List<SyncedReminder>,
        now: ClockReading = time.reading(),
        stillKept: (SyncedReminder) -> Boolean,
        written: () -> Unit = {},
    ) = withContext(NonCancellable) { afterSyncWhole(taken.distinctBy { it.id }, now, stillKept, written) }

    private suspend fun afterSyncWhole(
        taken: List<SyncedReminder>,
        now: ClockReading,
        stillKept: (SyncedReminder) -> Boolean,
        written: () -> Unit,
    ) {
        val ids = withContext(work) {
            turns.withLock {
                val still = taken.filter { stillKept(it) && it.isStoredAsItCame(reminders.find(it.id)) }
                val counting = still.filter { !it.row.record.isDeleted && it.countsFromNow }.mapTo(HashSet()) { it.id }
                val ids = still.filter { it.id in counting || it.row.record.isDeleted }.map { it.id }
                if (ids.isNotEmpty()) {
                    book.update(ids) { id, _ -> if (id in counting) ReminderEntry(mark = now.currentMinute) else ReminderEntry() }
                }
                written()
                ids
            }
        }
        onChange(ReminderChange(ReminderChange.Kind.SYNCED, ids))
    }

    /** The reminders [ids] count from the current minute of [now]: that is their mark, with no snooze and nothing on screen. */
    private suspend fun countFrom(now: ClockReading, ids: List<String>) = withContext(work) {
        turns.withLock {
            book.update(ids) { _, _ -> ReminderEntry(mark = now.currentMinute) }
            entriesMoved(ids)
        }
    }

    private fun requireStored(title: String?, schedule: Schedule) {
        require(title == null || TitleRules.isStored(title)) {
            "A title is 1 to 200 code points on one line, without spaces at either end"
        }
        require(ScheduleRules.isValid(schedule)) { "A date, a time or the days of the week are outside their limits" }
    }

    private fun entityOf(fields: RecordFields, number: Long, title: String, schedule: Schedule) = ReminderEntity(
        fields,
        number,
        title = title,
        day = Math.toIntExact(schedule.date.toEpochDay()),
        minuteOfDay = schedule.minuteOfDay,
        repeat = schedule.repeat.code,
        weekdays = schedule.weekdays,
    )

    /** How the screens see a row. */
    internal companion object {
        /** The schedule of a stored row. */
        fun scheduleOf(row: ReminderEntity): Schedule = Schedule(
            repeat = checkNotNull(Repeat.ofCode(row.repeat)) { "A stored reminder has a repeat this version knows" },
            date = LocalDate.ofEpochDay(row.day.toLong()),
            minuteOfDay = row.minuteOfDay,
            weekdays = row.weekdays,
        )

        /** A stored row as a [Reminder]. */
        fun reminderOf(row: ReminderEntity): Reminder = Reminder(row.record.id, row.title, scheduleOf(row), row.record.createdAt)
    }
}
