package app.shkriuss.feature.tasks

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.tasks.data.TasksDatabase
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** **Delete list** as its question asks it on the screen: the list, and every task it shows now, open and done. */
internal suspend fun TasksRepository.deleteListWithItsTasks(id: String): Undo? =
    deleteList(id, liveTasks().filter { it.listId == id }.map { it.id })

/** The zone of the spec's examples: Tbilisi, UTC+4, with no summer time. */
internal val TBILISI: ZoneId = ZoneId.of("Asia/Tbilisi")

/** A zone with summer time: Berlin. */
internal val BERLIN: ZoneId = ZoneId.of("Europe/Berlin")

/** The zone of the tests of the database and the screens. Local time and UTC are the same, so a test reads the clock as it is written. */
internal val UTC: ZoneId = ZoneOffset.UTC

/** The Monday of the spec's examples: 16 November 2026. */
internal val MONDAY: LocalDate = LocalDate.of(2026, 11, 16)

/** [MONDAY] plus [days]. */
internal fun day(days: Long): LocalDate = MONDAY.plusDays(days)

/** [MONDAY] at [hour]:[minute]:[second]. */
internal fun monday(hour: Int, minute: Int = 0, second: Int = 0): LocalDateTime = MONDAY.atTime(hour, minute, second)

/** What the clock shows at the local time [local] in [zone]. */
internal fun readingAt(local: LocalDateTime, zone: ZoneId = UTC): ClockReading = ClockReading(local.atZone(zone).toInstant().toEpochMilli(), zone)

/** A clock that shows [time] in [UTC]. */
internal fun clockAt(time: LocalDateTime): TestClock = TestClock(time.toInstant(ZoneOffset.UTC).toEpochMilli())

/** Moves [clock] to [time] in [UTC]. */
internal fun TestClock.setTo(time: LocalDateTime) {
    nowMillis = time.toInstant(ZoneOffset.UTC).toEpochMilli()
}

/** A repeat of [kind] from [from], with [days] for Every week. */
internal fun repeat(kind: Repeat, from: LocalDate, vararg days: DayOfWeek): TaskRepeat = TaskRepeat(kind, from, Weekdays.of(*days))

/**
 * A [DueEdit] of [due] in which the due date, the repeat and the days all
 * changed in the form if [datesChanged], or none of them, and the
 * reminder if [reminderChanged].
 */
internal fun dueEditOf(due: Due?, datesChanged: Boolean, reminderChanged: Boolean): DueEdit =
    DueEdit(due, dateChanged = datesChanged, repeatChanged = datesChanged, daysChanged = datesChanged, reminderChanged = reminderChanged)

/** "Rent": every month from Sat 31 Oct 2026. */
internal val RENT: TaskRepeat = repeat(Repeat.MONTHLY, LocalDate.of(2026, 10, 31))

/** "Pills": every day from Mon 16 Nov 2026. */
internal val PILLS: TaskRepeat = repeat(Repeat.DAILY, MONDAY)

/** "Gym": every Mon, Wed and Fri, from Mon 16 Nov 2026. */
internal val GYM: TaskRepeat = repeat(Repeat.WEEKLY, MONDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)

/** The context of the Robolectric app. */
internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

/** A Tasks database in memory, on the system SQLite driver. Close it at the end of the test. */
internal fun memoryDatabase(): TasksDatabase = inMemoryTestDatabaseBuilder<TasksDatabase>(context).build()

/** A book in a preferences file of its own, empty at the start. */
internal fun emptyBook(name: String = TaskBook.FILE): TaskBook =
    TaskBook(context.getSharedPreferences(name, Context.MODE_PRIVATE).also { check(it.edit().clear().commit()) })

/**
 * [inner], with [afterCommit] run right after each commit of an editor: the
 * write is in the file by then. A test takes a step between two writes
 * there, or throws, as when the app stops at that moment.
 */
internal class HookedPreferences(private val inner: SharedPreferences, private val afterCommit: () -> Unit) : SharedPreferences by inner {
    override fun edit(): SharedPreferences.Editor = HookedEditor(inner.edit(), afterCommit)
}

/** [inner], with [afterCommit] run right after [commit]. */
private class HookedEditor(private val inner: SharedPreferences.Editor, private val afterCommit: () -> Unit) : SharedPreferences.Editor by inner {
    override fun commit(): Boolean = inner.commit().also { afterCommit() }
}

/**
 * Makes every write to [table] that SQLite would do fail from now on, as
 * when the disk is full: a trigger aborts each insert and update. Room
 * throws an `android.database.SQLException`, and the transaction rolls
 * back.
 */
internal fun TasksDatabase.refuseWritesTo(table: String) = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL("CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
        connection.executeSQL("CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/** Lets SQLite write to [table] again. */
internal fun TasksDatabase.acceptWritesTo(table: String) = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL("DROP TRIGGER refuse_insert_$table")
        connection.executeSQL("DROP TRIGGER refuse_update_$table")
    }
}

/**
 * Makes every read of [table] fail from now on, as when the database
 * cannot be read: the table is gone. Room throws an
 * `android.database.SQLException`.
 */
internal fun TasksDatabase.refuseReadsOf(table: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("DROP TABLE $table") }
}

/**
 * Makes every read of the shown rows of [table] fail until
 * [acceptReadsOfShown], as when the database cannot be read for a moment:
 * the column `deletedAt` has another name. The table stays, so Room can
 * still watch it for writes.
 */
internal fun TasksDatabase.refuseReadsOfShown(table: String) = rename("$table RENAME COLUMN deletedAt TO gone")

/** Ends [refuseReadsOfShown]. No read starts by it: the next write starts one. */
internal fun TasksDatabase.acceptReadsOfShown(table: String) = rename("$table RENAME COLUMN gone TO deletedAt")

/** Runs `ALTER TABLE` with [change], a new name for a table or a column. No read starts by it. */
internal fun TasksDatabase.rename(change: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE $change") }
}

/**
 * Runs [start] while Room can read every table but cannot begin to watch
 * one: its own table of what was written has another name meanwhile.
 */
internal fun <T> TasksDatabase.whileRoomCannotStartToWatch(start: () -> T): T {
    rename("room_table_modification_log RENAME TO room_log_away")
    return start().also { rename("room_log_away RENAME TO room_table_modification_log") }
}

/**
 * The ViewModels of one test. [end] stops them before their database
 * closes. The app never closes its database, but here a screen that cannot
 * read would go on trying in a closed one, and its error would fail a
 * later test.
 */
internal class StartedModels {
    private val models = mutableListOf<ViewModel>()

    /** [model], to stop at [end]. */
    fun <T : ViewModel> started(model: T): T = model.also { models += it }

    /** Stops what every model started here does, and waits up to a second until all of it ended. */
    fun end() {
        val jobs = models.map { it.viewModelScope.coroutineContext.job }
        jobs.forEach { it.cancel() }
        runBlocking { withTimeoutOrNull(1_000) { jobs.joinAll() } }
    }
}

/** A write to [table] that leaves its rows as they are: what follows the table reads again. The table holds a row at least. */
internal fun TasksDatabase.writeTo(table: String) = runBlocking {
    withWriteTransaction { executeSQL("UPDATE $table SET id = id") }
}

/**
 * Marks the list [listId] as deleted and leaves its tasks as they are, as
 * a restore that brings a newer deleted list does: its tasks are then in
 * a list that is gone, and show in Inbox (spec, "Data", point 2).
 */
internal fun TasksDatabase.deleteOnlyTheList(listId: String, clock: TestClock) = runBlocking {
    checkNotNull(RecordWriter(this@deleteOnlyTheList, lists(), clock, TestIdSource()).markDeleted(listId))
}

/** Waits up to five seconds for a state that [condition] accepts, and returns it. */
internal fun <T> StateFlow<T>.await(condition: (T) -> Boolean): T = runBlocking {
    withTimeout(5_000) { first(condition) }
}

/** Checks for a second, or for [millis], that [condition] stays true: for what must not happen, such as a lookup that runs on another thread. */
internal fun stays(millis: Long = 1_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + millis
    while (System.currentTimeMillis() < end) {
        check(condition()) { "Changed while it had to stay as it was" }
        Thread.sleep(5)
    }
}
