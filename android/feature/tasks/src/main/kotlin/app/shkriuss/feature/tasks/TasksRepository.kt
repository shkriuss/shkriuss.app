package app.shkriuss.feature.tasks

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.feature.tasks.data.TaskEntity
import app.shkriuss.feature.tasks.data.TaskListEntity
import app.shkriuss.feature.tasks.data.TasksDatabase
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

/** What a write of [TasksRepository] changed, so that the notifications can follow it. */
data class TaskChange(
    /** What happened. */
    val kind: Kind,
    /** The tasks it happened to. */
    val ids: List<String>,
) {
    /**
     * True if the change pokes the Sync app: every write of Tasks' own, a
     * restore too, but not what sync itself took (docs/apps/tasks/spec.md,
     * "Pokes").
     */
    val pokesSync: Boolean get() = kind != Kind.SYNCED

    /** The writes of docs/apps/tasks/spec.md, "Reminders of a task", the table of changes. */
    enum class Kind {
        /** A new task. It counts from the minute it was saved. */
        ADDED,

        /** A new due day, repeat, days or reminder time, perhaps with a new title or list. It counts from now, and its notification goes. */
        NEW_TIME,

        /** A new title or list only. Nothing more: a notification on screen keeps the old title. */
        NEW_TITLE_OR_LIST,

        /** Done: no alarm. Its snooze, entries and notification go. */
        DONE,

        /** A repeating task moved to its next due day. It counts from now, and its notification goes. */
        MOVED,

        /** A done task opened again. It counts from now. */
        OPENED_AGAIN,

        /** Deleted. Its notification, snooze and entries go. */
        DELETED,

        /** Brought back by Undo. It counts from now. */
        BROUGHT_BACK,

        /**
         * Taken from a backup: it counts from the moment of the restore,
         * with no snooze. Or the copy of a task under a new ID at a start,
         * which takes its old task's mark and snooze. Its notification
         * goes.
         */
        RESTORED,

        /**
         * Taken from sync, from another phone: new here, back after a
         * delete, open again, a new due day, repeat, days or reminder
         * time, done or deleted. It counts from the moment this phone took
         * it, with no snooze, or its entries are gone. Its notification
         * goes either way. Sync itself wrote it, so the Sync app is not
         * poked.
         */
        SYNCED,
    }
}

/**
 * What **Undo** acts on: the records of one snackbar, each with the change
 * number that the action's write gave it (docs/apps/tasks/spec.md, "A
 * press twice or late", Undo). A record changed since then, by an edit, a
 * tick or a restore, has another change number and stays as it is.
 */
class Undo internal constructor(internal val steps: List<UndoStep>) {
    /** How many tasks it brings back or puts back. */
    val taskCount: Int
        get() = steps.count { it !is UndoStep.BringBackList }
}

/** One record that [Undo] acts on. */
internal sealed interface UndoStep {
    /** The record's ID. */
    val id: String

    /** The change number the action's write gave it. Undo acts only while it is still this one. */
    val changeNumber: Long

    /** A deleted task comes back. */
    data class BringBackTask(override val id: String, override val changeNumber: Long) : UndoStep

    /** A deleted list comes back. */
    data class BringBackList(override val id: String, override val changeNumber: Long) : UndoStep

    /** A tick is undone: the task gets back the due day and the done time it had before. */
    data class PutBack(override val id: String, override val changeNumber: Long, val dueDay: Int?, val doneAt: Long?) : UndoStep
}

/** What a tick did (docs/apps/tasks/spec.md, "Today", point 5). */
data class Tick(
    /** The task as it is now: done, or moved to [next]. */
    val task: Task,
    /** The new due day of a repeating task, for "Next: Wed 18 Nov", or null when the task is done. */
    val next: LocalDate?,
    /** Undo in the snackbar. */
    val undo: Undo,
)

/**
 * A new due date, repeat, days or reminder time from the form. [due] is
 * what the form gives (docs/apps/tasks/spec.md, "Repeats", point 2). The
 * due date, the repeat and the days count each on its own ("The task
 * form", rule 8): a part that did not change in the form stays as it is
 * stored now, and the due day is worked out again from the parts. So a
 * new due date keeps the repeat and the days stored now, counted from
 * it, and a new repeat or new days count from the due day stored now.
 * With [reminderChanged] false the stored reminder time stays. A save
 * never puts back a due day that **Done** on the notification moved, or
 * a due date or a repeat that sync changed or removed, while the form
 * was open. A repeat or a reminder time for a task that has no due day
 * now is not written: [NoDueDateException]. Nor is a reminder that has
 * passed on the due day the save gives: [ReminderPassedException].
 */
data class DueEdit(
    /** The due day, repeat and reminder time the form gives, or null for no due date. */
    val due: Due?,
    /** True if the due date changed in the form, also when it was removed. */
    val dateChanged: Boolean,
    /** True if the repeat changed in the form. */
    val repeatChanged: Boolean,
    /** True if the days of Every week changed in the form. */
    val daysChanged: Boolean,
    /** True if **Remind me** or the time changed in the form. */
    val reminderChanged: Boolean,
) {
    /** True if the due date, the repeat or the days changed in the form. */
    val datesChanged: Boolean
        get() = dateChanged || repeatChanged || daysChanged
}

/**
 * Thrown, with nothing written, by a save of the form that chose a
 * repeat (Every day, week, month or year), or changed the reminder time
 * or **Remind me** to a reminder, but not the due date, on a task that
 * has no due day now: sync removed it while the form was open. A repeat
 * and a reminder need a due date, and a save never writes back a due
 * date that the user did not change (docs/apps/tasks/spec.md, "The task
 * form", rule 8). [forRepeat] is true when the chosen repeat asked for
 * it: the form then asks for a due date to repeat the task, else to set
 * a reminder.
 */
class NoDueDateException(val forRepeat: Boolean) : Exception("The task has no due date for a repeat or a reminder time")

/**
 * Thrown, with nothing written, by a save of the form whose reminder has
 * passed on the due day the save gives, though the form checked it on
 * the due day it showed: sync changed a part of the due date that the
 * form did not change, as to today, while the form was open. Written,
 * the reminder would never ring, so Save refuses it as the form itself
 * does ("The task form", rules 3 and 8). [due] is what the save would
 * have written, for the form to show: the form's own changes, with the
 * other parts as stored now. [stored] is the due date as stored now.
 */
class ReminderPassedException(val due: Due, val stored: Due?) : Exception("The reminder time has passed on the due day the save gives")

/** What a save of the form changes in a stored task. Each part that is null stays as it is stored now. */
data class TaskEdit(
    /** The new title, as stored. */
    val title: String? = null,
    /** The new list, or [INBOX]. */
    val listId: String? = null,
    /** A new due date, repeat, days or reminder time. */
    val due: DueEdit? = null,
)

/**
 * The lists and tasks of Tasks. Every write goes through a `RecordWriter`,
 * so it is stamped, gets a change number and never removes a row
 * (docs/architecture/data.md). Every read that shows records leaves
 * deleted ones out.
 *
 * Tasks writes to two places: the database, one transaction per action,
 * and the phone-only [book] (docs/apps/tasks/spec.md, "Stopped between
 * two writes"). The database comes first and is the truth; then the
 * entries; then [onChange], so that the notifications follow
 * (its notification goes, then `notify.sync()`). Two exceptions. An action
 * that brings a task back to a reminder, **Undo** or opening a done task
 * again, writes the entries first, for the reminder number the task will
 * have. If Tasks stops before the database write, the task does not have
 * that number, so the entries count for nothing. And the copy of records
 * at a start ([copyRecordsWithOtherIds]) writes its copies' entries before
 * its transaction ends. If Tasks stops before that end, no copy is stored,
 * so those entries count for nothing, and the old tasks keep theirs.
 *
 * "Now" is the current minute of the moment the action was asked for: the
 * caller reads the clock once, before the write. The work on the book
 * takes its turn on [turns], the one lock that the handler of an alarm
 * and a press of a button take too, and runs in [work], off the main
 * thread.
 *
 * Every write of a list calls [listsChanged], and every write of a task
 * calls [onChange], so that the Sync app is poked. The repair of records
 * at a start ([repairRecordsOutsideLimits]) calls [listsChanged]. What sync takes comes
 * in past this repository; [afterSync] lets the entries follow it.
 *
 * Once a write has begun, it runs to its end, from the database through
 * [onChange], also when its caller is cancelled. A write the database
 * refuses throws its `android.database.SQLException`, and nothing of the
 * action is written (spec, "A write fails"). A write of the book that the
 * disk refuses is not an error: the book keeps the change.
 */
class TasksRepository(
    private val database: TasksDatabase,
    clock: Clock,
    ids: IdSource,
    private val time: TasksTime,
    private val book: TaskBook,
    private val turns: Mutex = Mutex(),
    private val work: CoroutineContext = Dispatchers.IO,
    /**
     * Runs while a write of the app's own still holds [turns], right after
     * it moved the entries of the tasks it names: a new task, a new due
     * day, repeat, days or reminder time, a tick, **Done**, a cleared
     * tick, a delete, **Undo** or a restore. Sync forgets there what it
     * kept of them, before any step after a page can take the lock
     * (docs/apps/tasks/spec.md, "Every phone reminds", point 4).
     */
    private val entriesMoved: (ids: Collection<String>) -> Unit = {},
    /**
     * Runs after a write of a list that wrote no task: a new list, a new
     * name, or **Undo** that brought back only lists. It also runs once
     * after [repairRecordsOutsideLimits] repaired anything, which moves no
     * reminder.
     */
    private val listsChanged: () -> Unit = {},
    private val onChange: suspend (TaskChange) -> Unit = {},
) {
    private val lists = database.lists()
    private val tasks = database.tasks()
    private val listWriter = RecordWriter(database, lists, clock, ids)
    private val taskWriter = RecordWriter(database, tasks, clock, ids)

    /**
     * The `id`s of the tasks and lists that an action ticked or deleted
     * before [repairRecordsOutsideLimits] ended, and null from then on. The
     * repair leaves them to the next start: an **Undo** may be open for
     * them, and it acts only on the change number that the action wrote.
     * Read and written only in a turn on [turns].
     */
    private var mayHaveAnUndo: MutableSet<String>? = mutableSetOf()

    /** The lists that are not deleted, in no order, and again after each write ([reads]). */
    fun lists(): Flow<Result<List<TaskList>>> = reads { lists.live().map(::taskListOf) }

    /** The tasks that are not deleted, in no order, and again after each write ([reads]). */
    fun tasks(): Flow<Result<List<Task>>> = reads { liveTasks() }

    /**
     * The tasks and the lists that are not deleted, both in one read
     * transaction, and again after each write ([reads]). A write of both,
     * such as **Delete list**, a restore or what sync brings, is seen
     * whole: a screen never shows a task of a list that the same write
     * deleted, as if it were in Inbox, for a moment.
     */
    fun tasksAndLists(): Flow<Result<TasksAndLists>> = reads {
        database.withReadTransaction { TasksAndLists(tasks.live().map(::taskOf), lists.live().map(::taskListOf)) }
    }

    /** The failure of Room to start to watch the tables, once it happened: Tasks then cannot follow a write until it starts again ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives, read again after each write of a task or a list.
     * A read that fails gives its failure and is tried again until it
     * works ([readEach]). While a table cannot be read at all, the reads
     * start again too ([startedAgain]).
     *
     * It follows both tables, also when [read] needs only one: so Room
     * starts to watch both with the first screen, and one that opens later
     * cannot fail at that start.
     */
    private fun <T> reads(read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(TaskEntity.TABLE, TaskListEntity.TABLE)
            .readEach { read() }
            .startedAgain(cannotWatch) { tasks.tryTables() }

    /** The phone-only entries, by task `id`, as written. They change after every write, and when an alarm or a button changes them. */
    val entries: StateFlow<Map<String, TaskEntry>> = book.entries

    /** The tasks that are not deleted, as stored now, in no order. The alarms are read from them. */
    suspend fun liveTasks(): List<Task> = tasks.live().map(::taskOf)

    /** The task with [id], or null if there is none or it is deleted. */
    suspend fun findTask(id: String): Task? = tasks.find(id)?.takeUnless { it.record.isDeleted }?.let(::taskOf)

    /** The list with [id], or null if there is none or it is deleted. */
    suspend fun findList(id: String): TaskList? = lists.find(id)?.takeUnless { it.record.isDeleted }?.let(::taskListOf)

    /** Adds a list named [name], unless [TaskLimits.MOST_LISTS] are kept: then it adds none and returns null. */
    suspend fun addList(name: String): TaskList? = withContext(NonCancellable) {
        database.withWriteTransaction<TaskListEntity?> {
            if (lists.liveCount() >= TaskLimits.MOST_LISTS) {
                null
            } else {
                listWriter.create { fields, number -> stored(TaskListEntity(fields, number, name)) }
            }
        }?.let { added ->
            listsChanged()
            taskListOf(added)
        }
    }

    /** Gives the list [id] the name [name]. Nothing is written if it had it. Null if there is no such list, or it is deleted. */
    suspend fun renameList(id: String, name: String): TaskList? = withContext(NonCancellable) {
        val before = lists.find(id)
        listWriter.update(id) { stored(it.copy(name = name)) }?.let { after ->
            if (after.changeNumber != before?.changeNumber) listsChanged()
            taskListOf(after)
        }
    }

    /**
     * Adds [task], unless [TaskLimits.MOST_TASKS] are kept: then it adds
     * none and returns null. With a reminder, it counts from the current
     * minute of [now], the moment of the save. A list that was deleted in
     * that moment puts the task in Inbox ([listToWrite]).
     */
    suspend fun addTask(task: NewTask, now: ClockReading = time.reading()): Task? = withContext(NonCancellable) {
        val created = database.withWriteTransaction<TaskEntity?> {
            if (tasks.liveCount() >= TaskLimits.MOST_TASKS) {
                null
            } else {
                val listId = listToWrite(task.listId)
                taskWriter.create { fields, number ->
                    val row = TaskEntity(
                        fields,
                        number,
                        listId = listId,
                        title = task.title,
                        dueDay = null,
                        repeat = Repeat.ONCE.code,
                        weekdays = Weekdays.NONE,
                        repeatFrom = null,
                        remindMinute = null,
                        doneAt = null,
                    )
                    stored(withDue(row, task.due))
                }
            }
        } ?: return@withContext null
        countFrom(now, listOf(created))
        onChange(TaskChange(TaskChange.Kind.ADDED, listOf(created.record.id)))
        taskOf(created)
    }

    /**
     * Changes the task [id] as [edit] says, and keeps every other part as
     * it is stored now. A new due day, repeat, days or reminder time counts
     * from the current minute of [now]: the mark is now, with no snooze and
     * nothing on screen; with no reminder, its entries go. A new title or
     * list only writes no entries. Nothing is written if nothing changed.
     * Null if there is no such task, or it is deleted. A new list that was
     * deleted in that moment puts the task in Inbox ([listToWrite]); with
     * no new list, the stored `listId` stays, also one of a list that is
     * gone (spec, "Data", point 2). A reminder time for a task that has no
     * due day now, with no new due date, writes nothing and throws
     * [NoDueDateException]; one that has passed on the due day stored now,
     * by [now], writes nothing and throws [ReminderPassedException].
     */
    suspend fun changeTask(id: String, edit: TaskEdit, now: ClockReading = time.reading()): Task? = withContext(NonCancellable) {
        // The write and its entries take one turn, so a cleared tick on another screen cannot come between them.
        val written = inTurn {
            val pair = database.withWriteTransaction<Pair<TaskEntity, TaskEntity>?> {
                val before = tasks.find(id)?.takeUnless { it.record.isDeleted } ?: return@withWriteTransaction null
                val checked = edit.listId?.let { edit.copy(listId = listToWrite(it)) } ?: edit
                val after = taskWriter.update(id) { stored -> stored(edited(stored, checked, now)) } ?: return@withWriteTransaction null
                before to after
            }
            if (pair != null && !sameWhen(pair.first, pair.second)) writeCounting(now, listOf(pair.second))
            pair
        } ?: return@withContext null
        val (before, after) = written
        val kind = when {
            !sameWhen(before, after) -> TaskChange.Kind.NEW_TIME
            before.title != after.title || before.listId != after.listId -> TaskChange.Kind.NEW_TITLE_OR_LIST
            else -> return@withContext taskOf(after)
        }
        onChange(TaskChange(kind, listOf(id)))
        taskOf(after)
    }

    /**
     * A tick on the task [id], whose row showed the due day [shownDue] and
     * the repeat [shownRepeat] (docs/apps/tasks/spec.md, "A press twice or
     * late"). It counts only while the task is open with both: a repeating
     * task moves one date, a done task is done once. Null if it did not
     * count, also for a task that is deleted.
     *
     * A repeating task moves to the first date of its repeat later than
     * both its old due day and today, by the clock of [now], and counts
     * from now. With no such date up to 9999-12-31, it is done instead.
     * Any other task is done at [now] ("Repeats", point 3).
     */
    suspend fun tick(id: String, shownDue: LocalDate?, shownRepeat: Repeat, now: ClockReading = time.reading()): Tick? =
        withContext(NonCancellable) {
            val (before, after, next) = tickIf(id, now) { stored ->
                stored.dueDay == shownDue?.let(::epochDayOf) && stored.repeat == shownRepeat.code
            } ?: return@withContext null
            Tick(taskOf(after), next, Undo(listOf(UndoStep.PutBack(id, after.changeNumber, before.dueDay, before.doneAt))))
        }

    /**
     * **Done** on the notification of the task [id] that showed at
     * [shownAt], with the task's reminder number [number] when it showed
     * (docs/apps/tasks/spec.md, "The notification", points 3 and 4). It
     * counts only while it is current: [shownAt] is the task's `showing`,
     * and [number] is its reminder number now, so the task is open, has a
     * reminder, and has the same due day, repeat and time. Then it does
     * what a tick does, at [now]: a repeating task moves to its next date
     * and counts from now, any other task is done and its entries go.
     * There is no Undo. True if it counted.
     */
    suspend fun pressDone(id: String, number: Long, shownAt: Long, now: ClockReading = time.reading()): Boolean =
        withContext(NonCancellable) {
            tickIf(id, now) { stored ->
                TaskReminders.numberOf(stored) == number && book.entryOf(id, number).showingMillis == shownAt
            } != null
        }

    /**
     * A tick on the task [id], if it is open and [counts] says yes for its
     * stored row, read inside the write transaction. Returns the row
     * before, the row after and the new due day of a repeating task, or
     * null if it did not count, also for a task that is deleted.
     *
     * The write and its entries take one turn: a cleared tick on another
     * screen, which opens the task again and writes its new mark, comes
     * before both or after both, never between them. So does a press of a
     * notification's button.
     */
    private suspend fun tickIf(id: String, now: ClockReading, counts: (TaskEntity) -> Boolean): Triple<TaskEntity, TaskEntity, LocalDate?>? {
        val written = inTurn {
            val triple = database.withWriteTransaction<Triple<TaskEntity, TaskEntity, LocalDate?>?> {
                val before = tasks.find(id) ?: return@withWriteTransaction null
                if (before.record.isDeleted || before.doneAt != null || !counts(before)) return@withWriteTransaction null
                val due = taskOf(before).due
                val next = due?.repeat?.let { RepeatDates.firstAfter(it, maxOf(due.day, now.today)) }
                val after = taskWriter.update(id) { stored ->
                    if (next != null) stored.copy(dueDay = epochDayOf(next)) else stored.copy(doneAt = doneAtOf(now))
                } ?: return@withWriteTransaction null
                Triple(before, after, next)
            }
            if (triple != null) {
                mayHaveAnUndo?.add(id)
                if (triple.third != null) writeCounting(now, listOf(triple.second)) else removeEntries(listOf(id))
            }
            triple
        } ?: return null
        onChange(TaskChange(if (written.third != null) TaskChange.Kind.MOVED else TaskChange.Kind.DONE, listOf(id)))
        return written
    }

    /**
     * Opens the done task [id] again: a cleared tick, with no snackbar. It
     * writes the entries first, for the reminder number the task will
     * have, counting from [now]; then the task. Null if the task is not
     * done, deleted or not stored, or changed in that moment: a cleared
     * tick twice opens it once.
     *
     * The read, the entries and the write take their turn on [turns] as
     * one, so a second cleared tick waits for the first and then finds the
     * task open: it writes no entries, and the mark stays that of the
     * press that counted.
     */
    suspend fun reopen(id: String, now: ClockReading = time.reading()): Task? = withContext(NonCancellable) {
        val after = inTurn {
            val before = tasks.find(id)?.takeIf { !it.record.isDeleted && it.doneAt != null } ?: return@inTurn null
            writeEntries(now, listOf(before.copy(doneAt = null)))
            database.withWriteTransaction<TaskEntity?> {
                if (tasks.find(id)?.changeNumber != before.changeNumber) null else taskWriter.update(id) { it.copy(doneAt = null) }
            }?.also { entriesMoved(listOf(id)) }
        } ?: return@withContext null
        onChange(TaskChange(TaskChange.Kind.OPENED_AGAIN, listOf(id)))
        taskOf(after)
    }

    /** Marks the task [id] as deleted. The row stays, with its content. Its entries go. Null if it was deleted or not stored. */
    suspend fun deleteTask(id: String): Undo? = withContext(NonCancellable) {
        val deleted = deleteInTurn { listOfNotNull(taskWriter.markDeleted(id)) }.singleOrNull() ?: return@withContext null
        afterDelete(listOf(deleted))
        Undo(listOf(UndoStep.BringBackTask(id, deleted.changeNumber)))
    }

    /**
     * Marks the list [id] as deleted, and those of the tasks [counted]
     * that are still in it, open and done, in one transaction (the owner's
     * decision 4). [counted] are the tasks the question of **Delete list**
     * counted. A task that came into the list since, by sync, stays, and
     * shows in Inbox (docs/apps/tasks/spec.md, "A list", point 6). Their
     * entries go. Null if the list was deleted or not stored.
     */
    suspend fun deleteList(id: String, counted: Collection<String>): Undo? = withContext(NonCancellable) {
        val askedFor = counted.toSet()
        val (list, deleted) = inTurn {
            database.withWriteTransaction<Pair<TaskListEntity, List<TaskEntity>>?> {
                val list = listWriter.markDeleted(id) ?: return@withWriteTransaction null
                list to tasks.liveIn(id).filter { it.record.id in askedFor }.mapNotNull { taskWriter.markDeleted(it.record.id) }
            }?.also { (_, deleted) ->
                mayHaveAnUndo?.addAll(deleted.map { it.record.id } + id)
                if (deleted.isNotEmpty()) removeEntries(deleted.map { it.record.id })
            }
        } ?: return@withContext null
        afterDelete(deleted)
        Undo(listOf(UndoStep.BringBackList(list.record.id, list.changeNumber)) + deleted.map { UndoStep.BringBackTask(it.record.id, it.changeNumber) })
    }

    /**
     * **Delete done tasks** in the list [listId], or in Inbox for [INBOX]:
     * marks those of the tasks [ids] that are still done, and still show
     * in that list, as deleted, in one transaction. A task that sync moved
     * to another list meanwhile stays. Their entries go. Null if none of
     * them was.
     */
    suspend fun deleteDone(listId: String, ids: List<String>): Undo? = withContext(NonCancellable) {
        val deleted = deleteInTurn {
            ids.distinct().mapNotNull { id ->
                tasks.find(id)
                    ?.takeIf { !it.record.isDeleted && it.doneAt != null && listShown(it.listId) == listId }
                    ?.let { taskWriter.markDeleted(id) }
            }
        }
        if (deleted.isEmpty()) return@withContext null
        afterDelete(deleted)
        Undo(deleted.map { UndoStep.BringBackTask(it.record.id, it.changeNumber) })
    }

    /**
     * **Undo** in a snackbar. It acts only on the records of [undo], and
     * only on those whose change number is still the one the action's
     * write gave them. It writes the entries first, for the reminder
     * number each task will have, counting from [now]; then the records,
     * in one transaction. Returns the tasks it brought back or put back.
     * Undo may bring the count past the limits of the form. As in
     * [reopen], the reads, the entries and the write take their turn on
     * [turns] as one, so an Undo that does not count writes no entries.
     * If the database refuses the write, the entries go back to what they
     * were, so nothing changes (spec, "A write fails").
     */
    suspend fun undo(undo: Undo, now: ClockReading = time.reading()): List<Task> = withContext(NonCancellable) {
        val taskSteps = undo.steps.filter { it !is UndoStep.BringBackList }
        val (listsBack, done) = inTurn {
            val coming = taskSteps.mapNotNull { step ->
                tasks.find(step.id)?.takeIf { it.changeNumber == step.changeNumber }?.let { undone(it, step) }
            }
            val entriesBefore = coming.associate { it.record.id to book.storedOf(it.record.id) }
            writeEntries(now, coming)
            try {
                database.withWriteTransaction<Pair<Boolean, List<TaskEntity>>> {
                    val back = undo.steps.filterIsInstance<UndoStep.BringBackList>().count { step ->
                        lists.find(step.id)?.changeNumber == step.changeNumber && listWriter.restore(step.id) != null
                    }
                    (back > 0) to taskSteps.mapNotNull { step -> if (tasks.find(step.id)?.changeNumber == step.changeNumber) undoTask(step) else null }
                }
            } catch (refused: Exception) {
                // The records stay as they were, and so do their entries: a repeating task keeps the mark of its next date.
                book.update(entriesBefore.keys) { id, _ -> entriesBefore.getValue(id) }
                throw refused
            }.also { (_, written) -> if (written.isNotEmpty()) entriesMoved(written.map { it.record.id }) }
        }
        if (done.isNotEmpty()) onChange(TaskChange(TaskChange.Kind.BROUGHT_BACK, done.map { it.record.id })) else if (listsBack) listsChanged()
        done.map(::taskOf)
    }

    /**
     * A restore (docs/apps/tasks/spec.md, "Backup contents", point 3, and
     * "Stopped between two writes"). [write] is its transaction, which
     * writes past this repository and gives the tasks it took. Then each
     * one with a reminder counts from the current minute of [now], the
     * moment after the restore, for the reminder number it has now: its
     * snooze ends, and its notification goes. One that came back done or
     * deleted, or with no reminder, loses its entries, as a tick or a
     * delete does. The transaction and the entries take one turn on
     * [turns], so no edit, alarm, press or step after a sync page comes
     * between them and has its entries written over. Sync writes its rows
     * without [turns], so a row can come between, with no entries of its
     * own. If its reminder number is new, the entries written here count
     * for nothing, and the `AlarmSource` gives it the current minute, as
     * the step would. Then the notifications follow, also
     * when the restore took none. The tasks are as the restore wrote
     * them, so this reads nothing from the database, and a database that
     * refuses a read just after the restore cannot stop it half way. Like
     * every write here, it runs to its end once it has begun.
     */
    suspend fun restore(now: () -> ClockReading = time::reading, write: suspend () -> List<TaskEntity>) = withContext(NonCancellable) {
        val rows = inTurn {
            write().distinctBy { it.record.id }.also { rows -> writeCounting(now(), rows) }
        }
        onChange(TaskChange(TaskChange.Kind.RESTORED, rows.map { it.record.id }))
    }

    /**
     * Gives each list and task that is not deleted, and whose own ID is
     * not a version 4 UUID, a copy with a new ID, and marks the old one
     * deleted, in one transaction (docs/apps/tasks/spec.md, "Backup
     * contents", point 5). Tasks 1.0.0 did not check a record's own ID, so
     * it could take such a record from a backup that Tasks did not make.
     * No restore and no phone takes one now, so it made every backup fail
     * its check, and a save into such a list failed the limits of the
     * table. A copy has a new ID, `updatedAt` and change number, and keeps
     * all the rest, `createdAt` too ([RecordWriter.createCopy]), so it
     * keeps its place where a screen sorts by age. A record that breaks
     * a limit of this version is not copied, so that no start can fail on
     * it. No task names such a list: no version took a `listId` that is
     * not a version 4 UUID.
     *
     * Each copy takes the mark and the snooze of its old task
     * ([giveEntries]), so a reminder that is still to show, and a snooze
     * that runs, come under the new ID. That is written before the
     * transaction ends, and the old tasks' entries go only after it, so
     * that a stop between the two loses no reminder: if the transaction
     * never ends, the old tasks are as they were, with their entries, and
     * the entries written for copies that are not stored count for
     * nothing. Then the notifications follow: the old tasks' go, as
     * after a delete.
     *
     * A start runs it, and on a phone that never took such a record it
     * finds nothing and writes nothing. Returns how many records it
     * copied.
     */
    suspend fun copyRecordsWithOtherIds(now: () -> ClockReading = time::reading): Int = withContext(NonCancellable) {
        val copied = inTurn {
            database.withWriteTransaction<CopiedRecords> {
                val newLists = lists.liveWithOtherIds().filter { TaskRules.isStored(it) }.map { old ->
                    checkNotNull(listWriter.createCopy(old.record.id)).also { listWriter.markDeleted(old.record.id) }
                }
                val oldTasks = tasks.liveWithOtherIds().filter { TaskRules.isStored(it) }
                val newTasks = oldTasks.map { old ->
                    checkNotNull(taskWriter.createCopy(old.record.id)).also { taskWriter.markDeleted(old.record.id) }
                }
                CopiedRecords(newLists.size, oldTasks.map { it.record.id }, newTasks).also { giveEntries(now(), it) }
            }.also { copied -> if (copied.oldTaskIds.isNotEmpty()) removeEntries(copied.oldTaskIds) }
        }
        if (copied.oldTaskIds.isNotEmpty()) {
            onChange(TaskChange(TaskChange.Kind.DELETED, copied.oldTaskIds))
            onChange(TaskChange(TaskChange.Kind.RESTORED, copied.newTasks.map { it.record.id }))
        } else if (copied.lists > 0) {
            listsChanged()
        }
        copied.lists + copied.newTasks.size
    }

    /**
     * Repairs the lists and the tasks that an older version of Tasks
     * stored outside the limits (docs/apps/tasks/spec.md, "Backup
     * contents", points 6 and 7): with a time of a clock before 1970 or
     * past the year 9999 (ADR 0049), or with a name or title that has a
     * space at an end or is empty (ADR 0061). A time before 1970 becomes
     * 0, and a time past the year 9999 becomes now
     * (`RecordWriter.repair`); a text becomes [TaskRules.repaired]. Every
     * backup and every other phone refuse such a record. Each repaired
     * record gets a new change number, so sync sends it, and then
     * [listsChanged] pokes the Sync app. No date and no repeat changes, so
     * no reminder moves. A start runs it, before
     * [copyRecordsWithOtherIds], so that a copy takes the repaired record.
     * One that was ticked or deleted since this start, before the repair
     * came to it, is left to the next start ([mayHaveAnUndo]).
     *
     * Each record is repaired in its own write and its own turn on
     * [turns]. Throws the database's `SQLException` if one is refused: the
     * records repaired before it stay so, and the next start repairs the
     * rest. Returns how many records it repaired.
     */
    suspend fun repairRecordsOutsideLimits(): Int {
        var repaired = 0
        for (id in lists.idsOutsideLimits()) {
            if (inTurn { if (id in mayHaveAnUndo.orEmpty()) null else listWriter.repair(id, repaired = TaskRules::repaired) } != null) repaired++
        }
        for (id in tasks.idsOutsideLimits()) {
            if (inTurn { if (id in mayHaveAnUndo.orEmpty()) null else taskWriter.repair(id, repaired = TaskRules::repaired) } != null) repaired++
        }
        inTurn { mayHaveAnUndo = null }
        if (repaired > 0) listsChanged()
        return repaired
    }

    /** What [copyRecordsWithOtherIds] wrote: how many lists, and the old tasks' IDs with their copies, in the same order. */
    private class CopiedRecords(val lists: Int, val oldTaskIds: List<String>, val newTasks: List<TaskEntity>)

    /**
     * Gives each copy of [copied] the entries of its old task, in one
     * write (docs/apps/tasks/spec.md, "Reminders of a task", the table of
     * changes). A copy has the reminder number of its old task, so it
     * takes that task's mark and snooze, with nothing on screen: the old
     * task's notification is named by the old ID, and goes. A copy whose
     * old task has no mark for that number counts from the current minute
     * of [now], and one with no reminder gets no entry. The old tasks'
     * entries stay: the caller removes them once the copies are stored.
     * The caller has its turn on [turns]. Sync forgets what it kept of
     * the copies.
     *
     * A write that the disk refuses leaves the book as it was and throws
     * [SQLException], so that the transaction rolls back: no record
     * changes, the old tasks keep their entries, and the next start
     * copies again (spec, "A write fails"). Otherwise the copies would be
     * stored with entries that only the book held, lost if Tasks stopped
     * before its next write.
     */
    private fun giveEntries(now: ClockReading, copied: CopiedRecords) {
        if (copied.newTasks.isEmpty()) return
        val stored = book.entries.value
        val entries = copied.oldTaskIds.zip(copied.newTasks).associate { (oldId, copy) ->
            copy.record.id to TaskReminders.numberOf(copy)?.let { number ->
                val old = TaskBook.countingEntry(stored[oldId], number)
                TaskEntry(number, old.mark ?: now.currentMinute, old.snoozeMillis)
            }
        }
        if (!book.updateIfWritten(entries.keys) { id, _ -> entries[id] ?: TaskEntry() }) {
            throw SQLException("The phone-only file refused the entries of the copies")
        }
        entriesMoved(entries.keys)
    }

    /**
     * Runs after each page of a fetch of sync, and after its last page,
     * with the tasks that the entries must follow, [taken], as sync took
     * them (docs/apps/tasks/spec.md, "Every phone reminds"). Sync wrote
     * them past this repository. Each is followed only if it is still
     * stored as it came ([SyncedTask.isStoredAsItCame]), read while it
     * holds [turns], so that no write of the app's own, no handler and no
     * press comes between the check and the entries, and only while sync
     * still keeps it then ([stillKept]): a write of the app's own that
     * came after sync handed [taken] on, and before this took its turn,
     * made sync forget it, and its entries stay. One with a reminder
     * counts from the current minute of [now], for the reminder number it
     * has: its snooze ends, and its notification goes. One that came done
     * or deleted, or with no reminder, loses its entries, as a tick or a
     * delete does. [written] runs once the entries are written. Then the
     * notifications follow, also when sync took none. Like every write
     * here, it runs to its end once it has begun; a read of the database
     * that fails stops it before any entry is written.
     */
    suspend fun afterSync(
        taken: List<SyncedTask>,
        now: ClockReading = time.reading(),
        stillKept: (SyncedTask) -> Boolean,
        written: () -> Unit = {},
    ) =
        withContext(NonCancellable) {
            val rows = taken.distinctBy { it.id }
            val ids = inTurn {
                val still = rows.filter { stillKept(it) && it.isStoredAsItCame(tasks.find(it.id)) }.map { it.row }
                writeEntries(now, still)
                written()
                still.map { it.record.id }
            }
            onChange(TaskChange(TaskChange.Kind.SYNCED, ids))
        }

    /**
     * The list a task the form saves goes in: [listId] while it is
     * [INBOX] or a list that is not deleted, else Inbox. Called inside the
     * write transaction, so no delete of the list comes between the check
     * and the write. Only a restore, sync, or a list deleted while sync
     * brought a task into it, can make a task whose list is gone
     * (docs/apps/tasks/spec.md, "Data", point 2): a save that
     * comes just after its list was deleted, from a form opened before,
     * keeps the task, in Inbox.
     *
     * A list that Tasks 1.0.0 took with an ID that is not a version 4
     * UUID, and that is not copied yet, throws [SQLException], so the
     * save fails as a refused write does and nothing is written (spec,
     * "Backup contents", point 5): its ID breaks the limits of the
     * task's table. Once [copyRecordsWithOtherIds] has marked it deleted,
     * a save into it keeps the task, in Inbox, as for any deleted list.
     */
    private suspend fun listToWrite(listId: String): String {
        if (listId == INBOX) return listId
        val list = lists.find(listId)
        return when {
            // Not an ID at all, and no list has it: the limits of the table refuse it, and nothing is written.
            list == null && !RecordIds.allows(listId) -> listId
            list == null || list.record.isDeleted -> INBOX
            !RecordIds.allows(listId) -> throw SQLException("The list is not copied under a version 4 ID yet")
            else -> listId
        }
    }

    /**
     * The list that a task of [listId] shows in: its own while that list is
     * not deleted, else Inbox, as on the screen (`TaskOrder.listIdShown`).
     */
    private suspend fun listShown(listId: String): String =
        if (listId != INBOX && lists.find(listId)?.record?.isDeleted == false) listId else INBOX

    /** The task of [row] after [step]: back from its delete, or with the due day and done time it had before its tick. */
    private fun undone(row: TaskEntity, step: UndoStep): TaskEntity = when (step) {
        is UndoStep.BringBackTask -> row.copy(record = row.record.copy(deletedAt = null))
        is UndoStep.PutBack -> row.copy(dueDay = step.dueDay, doneAt = step.doneAt)
        is UndoStep.BringBackList -> row
    }

    private suspend fun undoTask(step: UndoStep): TaskEntity? = when (step) {
        is UndoStep.BringBackTask -> taskWriter.restore(step.id)
        is UndoStep.PutBack -> taskWriter.update(step.id) { it.copy(dueDay = step.dueDay, doneAt = step.doneAt) }
        is UndoStep.BringBackList -> null
    }

    /**
     * Runs [marking], the transaction of a delete, and removes the entries
     * of the tasks it deleted, in one turn on [turns], so that no step
     * after a page of sync comes between the delete and what sync forgets.
     * **Delete list** does the same with its own transaction.
     */
    private suspend fun deleteInTurn(marking: suspend () -> List<TaskEntity>): List<TaskEntity> = inTurn {
        database.withWriteTransaction<List<TaskEntity>> { marking() }.also { deleted ->
            mayHaveAnUndo?.addAll(deleted.map { it.record.id })
            if (deleted.isNotEmpty()) removeEntries(deleted.map { it.record.id })
        }
    }

    private suspend fun afterDelete(deleted: List<TaskEntity>) {
        onChange(TaskChange(TaskChange.Kind.DELETED, deleted.map { it.record.id }))
    }

    /**
     * Each task of [rows] counts from the current minute of [now], for the
     * reminder number its row has: that is its mark, with no snooze and
     * nothing on screen. A row with no reminder loses its entries.
     */
    private suspend fun countFrom(now: ClockReading, rows: List<TaskEntity>) {
        if (rows.isEmpty()) return
        inTurn { writeCounting(now, rows) }
    }

    /** [countFrom], for a write of the app's own that already has its turn on [turns]. Sync forgets what it kept of [rows]. */
    private fun writeCounting(now: ClockReading, rows: List<TaskEntity>) {
        if (rows.isEmpty()) return
        writeEntries(now, rows)
        entriesMoved(rows.map { it.record.id })
    }

    /** The entries of [rows] count from the current minute of [now], or go for a row with no reminder. The caller has its turn on [turns]. */
    private fun writeEntries(now: ClockReading, rows: List<TaskEntity>) {
        if (rows.isEmpty()) return
        val numbers = rows.associate { it.record.id to TaskReminders.numberOf(it) }
        book.update(numbers.keys) { id, _ -> numbers[id]?.let { TaskEntry.countingFrom(it, now.currentMinute) } ?: TaskEntry() }
    }

    /** The entries of [ids] go, in a write of the app's own that has its turn on [turns]. Sync forgets what it kept of them. */
    private fun removeEntries(ids: List<String>) {
        book.remove(ids)
        entriesMoved(ids)
    }

    /** Runs [block] in [work], in its turn on [turns]: the one lock of the book's work, the alarms and the buttons. */
    private suspend fun <T> inTurn(block: suspend () -> T): T = withContext(work) { turns.withLock { block() } }

    /** How the repository turns rows into what the screens show, and back. */
    internal companion object {
        /** A stored list row as a [TaskList]. */
        fun taskListOf(row: TaskListEntity): TaskList = TaskList(row.record.id, row.name, row.record.createdAt)

        /** A stored task row as a [Task]. Every stored row is within the limits of [TaskRules]. */
        fun taskOf(row: TaskEntity): Task = Task(
            id = row.record.id,
            listId = row.listId,
            title = row.title,
            due = row.dueDay?.let { dueDay ->
                Due(
                    day = dayOf(dueDay),
                    repeat = row.repeatFrom?.let { from ->
                        TaskRepeat(checkNotNull(Repeat.ofCode(row.repeat)) { "A stored task has a repeat this version knows" }, dayOf(from), row.weekdays)
                    },
                    remindMinute = row.remindMinute,
                )
            },
            doneAt = row.doneAt,
            createdAt = row.record.createdAt,
        )

        /** [row] with the due day, repeat, days, the day it counts from and the reminder time of [due]. */
        fun withDue(row: TaskEntity, due: Due?): TaskEntity = withDates(row, due).copy(remindMinute = due?.remindMinute)

        /** [row] with the due day, repeat, days and the day it counts from of [due]. Its reminder time stays. */
        private fun withDates(row: TaskEntity, due: Due?): TaskEntity = row.copy(
            dueDay = due?.day?.let(::epochDayOf),
            repeat = due?.repeatKind?.code ?: Repeat.ONCE.code,
            weekdays = due?.repeat?.weekdays ?: Weekdays.NONE,
            repeatFrom = due?.repeat?.from?.let(::epochDayOf),
        )

        /**
         * [stored] with what [edit] changes, and nothing more: the parts
         * that did not change in the form stay as they are stored now,
         * also after sync changed them while the form was open (spec,
         * "What syncs", point 7). The due date, the repeat and the days
         * count each on its own ([withDatesOf]). A due date removed in the
         * form takes its reminder with it. A repeat or a reminder time for
         * a task that has no due day now, with no new due date, throws
         * [NoDueDateException]: the form never writes back a due date the
         * user did not change. The reminder counts on the due day the save
         * gives: if it has passed there by [now], it throws
         * [ReminderPassedException]. The form checked it on the due day it
         * showed, which sync may have changed meanwhile.
         */
        private fun edited(stored: TaskEntity, edit: TaskEdit, now: ClockReading): TaskEntity {
            var row = stored.copy(title = edit.title ?: stored.title, listId = edit.listId ?: stored.listId)
            val due = edit.due ?: return row
            if (due.datesChanged) row = withDatesOf(row, stored, due)
            if (due.reminderChanged) row = row.copy(remindMinute = due.due?.remindMinute)
            if (row.dueDay == null && row.remindMinute != null) {
                if (!due.dateChanged) throw NoDueDateException(forRepeat = false)
                row = row.copy(remindMinute = null)
            }
            val day = row.dueDay
            val minute = row.remindMinute
            if (day != null && minute != null && FormRules.hasPassed(dayOf(day), minute, now)) {
                throw ReminderPassedException(checkNotNull(taskOf(row).due), taskOf(stored).due)
            }
            return row
        }

        /**
         * [row] with the due day, repeat, days and the day it counts from
         * that a save of [edit] gives (spec, "The task form", rule 8, and
         * "Repeats", point 2). Each of the date, the repeat and the days is
         * the form's if it changed there, else as [stored] has it now. A
         * repeat counts from the date, and the due day is its first date
         * on or after it. When the date, the repeat and the days are all
         * as the form has them, the form's due day and repeat are written
         * as it gives them. New days alone on a repeat that is no longer
         * Every week do not apply: the dates stay as stored. With no date:
         * no due date, if the form removed it; a repeat chosen in the form
         * throws [NoDueDateException] if sync removed it.
         * With no date of the repeat up to 9999-12-31, which only a due
         * date near it from a restore can give, the dates stay as stored.
         */
        private fun withDatesOf(row: TaskEntity, stored: TaskEntity, edit: DueEdit): TaskEntity {
            val form = edit.due
            val date = if (edit.dateChanged) form?.let { it.repeat?.from ?: it.day } else stored.dueDay?.let(::dayOf)
            val repeat = if (edit.repeatChanged) form?.repeatKind ?: Repeat.ONCE else checkNotNull(Repeat.ofCode(stored.repeat))
            // Only the days changed, and the repeat is no longer Every week: they do not apply, and the dates stay as stored.
            if (!edit.dateChanged && !edit.repeatChanged && repeat != Repeat.WEEKLY) return row
            if (date == null) {
                if (!edit.dateChanged && repeat != Repeat.ONCE) throw NoDueDateException(forRepeat = true)
                return withDates(row, null)
            }
            val weekdays = when {
                repeat != Repeat.WEEKLY -> Weekdays.NONE
                edit.repeatChanged || edit.daysChanged -> form?.repeat?.weekdays ?: Weekdays.NONE
                else -> stored.weekdays
            }
            // All three as the form has them: the form's own due day and repeat, as it gives them.
            if (edit.dateChanged && form != null && repeat == form.repeatKind && weekdays == (form.repeat?.weekdays ?: Weekdays.NONE)) {
                return withDates(row, form)
            }
            if (repeat == Repeat.ONCE) return withDates(row, Due(date))
            val counted = TaskRepeat(repeat, date, weekdays)
            val day = RepeatDates.firstOnOrAfter(counted, date) ?: return row
            return withDates(row, Due(day, counted))
        }

        /** True if [a] and [b] have the same due day, repeat, days, day it counts from and reminder time. */
        fun sameWhen(a: TaskEntity, b: TaskEntity): Boolean =
            a.dueDay == b.dueDay && a.repeat == b.repeat && a.weekdays == b.weekdays && a.repeatFrom == b.repeatFrom && a.remindMinute == b.remindMinute

        private fun stored(row: TaskListEntity): TaskListEntity = row.also {
            require(TaskRules.isStored(it)) { "A list name is 1 to 60 code points on one line, without spaces at either end" }
        }

        private fun stored(row: TaskEntity): TaskEntity = row.also {
            require(TaskRules.isStored(it)) { "A value of the task is outside its limits" }
        }

        /** The moment [now] as a done time, within the times a record can hold. */
        private fun doneAtOf(now: ClockReading): Long = now.millis.coerceIn(0L, RecordTimes.LAST_MILLIS)

        private fun epochDayOf(day: LocalDate): Int = Math.toIntExact(day.toEpochDay())

        private fun dayOf(epochDay: Int): LocalDate = LocalDate.ofEpochDay(epochDay.toLong())
    }
}
