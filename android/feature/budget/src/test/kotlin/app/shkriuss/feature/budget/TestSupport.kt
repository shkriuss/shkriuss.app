package app.shkriuss.feature.budget

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.CategoryDao
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryDao
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitDao
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SecureDelete
import app.shkriuss.feature.budget.data.SettingsDao
import app.shkriuss.feature.budget.data.SettingsEntity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** The context of the Robolectric app. */
internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

/** The time of the spec's examples: Wednesday 16 December 2026 at 09:30, in UTC. */
internal val THE_TIME: LocalDateTime = LocalDateTime.of(2026, 12, 16, 9, 30)

/** Wednesday 16 December 2026. */
internal val DEC_16: LocalDate = THE_TIME.toLocalDate()

/** December 2026, month 683, this month at [THE_TIME]. */
internal const val DECEMBER: Int = 683

/** [time] in UTC, in milliseconds since 1970. */
internal fun millisOf(time: LocalDateTime): Long = time.toInstant(ZoneOffset.UTC).toEpochMilli()

/** A clock at [time], in UTC. */
internal fun clockAt(time: LocalDateTime = THE_TIME): TestClock = TestClock(millisOf(time))

/** Moves [this] clock to [time], in UTC. */
internal fun TestClock.setTo(time: LocalDateTime) {
    nowMillis = millisOf(time)
}

/** The decimal marks of an English phone: a full stop for decimals, a comma for grouping. */
internal val ENGLISH_MARKS: DecimalMarks = DecimalMarks(decimal = '.', grouping = ',')

/** [minor] tetri of Georgian lari. */
internal fun gel(minor: Long): Money = Money(minor, "GEL")

/** [minor] cents of US dollars. */
internal fun usd(minor: Long): Money = Money(minor, "USD")

/** A Budget database in memory, on the system SQLite driver, with `secure_delete` on. Close it at the end of the test. */
internal fun memoryDatabase(): BudgetDatabase = inMemoryTestDatabaseBuilder<BudgetDatabase>(context).addCallback(SecureDelete).build()

/** Every category, deleted ones too. A test holds few. */
internal suspend fun CategoryDao.every(): List<CategoryEntity> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/** Every entry, deleted ones too. A test holds few. */
internal suspend fun EntryDao.every(): List<EntryEntity> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/** Every limit, deleted ones too. A test holds few. */
internal suspend fun MonthLimitDao.every(): List<MonthLimitEntity> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/** Every settings record. A test holds few. */
internal suspend fun SettingsDao.every(): List<SettingsEntity> = changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE)

/**
 * Makes every write to [table] that SQLite would do fail from now on, as
 * when the disk is full: a trigger aborts each insert and update. Room
 * throws an `android.database.SQLException`, and the transaction rolls
 * back.
 */
internal fun BudgetDatabase.refuseWritesTo(table: String) = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL("CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
        connection.executeSQL("CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/** Lets SQLite write to [table] again. */
internal fun BudgetDatabase.acceptWritesTo(table: String) = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL("DROP TRIGGER refuse_insert_$table")
        connection.executeSQL("DROP TRIGGER refuse_update_$table")
    }
}

/**
 * Fills the table with 100,000 entries that are not deleted, the most
 * Budget keeps, in one statement: adding them one by one would take
 * minutes. They take the next 100,000 change numbers, so a later write
 * gets one of its own.
 */
internal fun BudgetDatabase.keep100000Entries() = runBlocking {
    useWriterConnection { connection ->
        connection.executeSQL(
            "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 100000) " +
                "INSERT INTO entry (changeNumber, kind, amountMinor, currency, categoryId, day, note, id, createdAt, updatedAt, deletedAt) " +
                "SELECT (SELECT IFNULL(MAX(lastNumber), 0) FROM change_counter) + x, 0, 100, 'GEL', '', 20803, '', " +
                "printf('00000000-0000-4000-8000-%012x', x + 1000), 1, 1, NULL FROM n",
        )
        connection.executeSQL(
            "INSERT INTO change_counter (id, lastNumber) VALUES (1, 100000) ON CONFLICT (id) DO UPDATE SET lastNumber = lastNumber + 100000",
        )
    }
}

/**
 * Makes every read of [table] fail from now on, as when the database
 * cannot be read: the table is gone. Room throws an
 * `android.database.SQLException`.
 */
internal fun BudgetDatabase.refuseReadsOf(table: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("DROP TABLE $table") }
}

/**
 * Makes every read of the shown rows of [table] fail until
 * [acceptReadsOfShown], as when the database cannot be read for a moment:
 * the column `deletedAt` has another name. The table stays, so Room can
 * still watch it for writes.
 */
internal fun BudgetDatabase.refuseReadsOfShown(table: String) = rename("$table RENAME COLUMN deletedAt TO gone")

/** Ends [refuseReadsOfShown]. No read starts by it: the next write starts one. */
internal fun BudgetDatabase.acceptReadsOfShown(table: String) = rename("$table RENAME COLUMN gone TO deletedAt")

/** Runs `ALTER TABLE` with [change], a new name for a table or a column. No read starts by it. */
internal fun BudgetDatabase.rename(change: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE $change") }
}

/**
 * Runs [start] while Room can read every table but cannot begin to watch
 * one: its own table of what was written has another name meanwhile.
 */
internal fun <T> BudgetDatabase.whileRoomCannotStartToWatch(start: () -> T): T {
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
internal fun BudgetDatabase.writeTo(table: String) = runBlocking {
    withWriteTransaction { executeSQL("UPDATE $table SET id = id") }
}

/** Waits up to five seconds for a state that [condition] accepts, and returns it. */
internal fun <T> StateFlow<T>.await(condition: (T) -> Boolean): T = runBlocking {
    withTimeout(5_000) { first(condition) }
}

/** Checks for a second, or for [millis], that [condition] stays true: for what must not happen, such as a write that runs on another thread. */
internal fun stays(millis: Long = 1_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + millis
    while (System.currentTimeMillis() < end) {
        check(condition()) { "Changed while it had to stay as it was" }
        Thread.sleep(5)
    }
}

/** Waits up to five seconds until [condition] is true: for a write that runs on another thread. */
internal fun eventually(condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 5_000
    while (!condition()) {
        check(System.currentTimeMillis() < end) { "Did not happen within five seconds" }
        Thread.sleep(5)
    }
}
