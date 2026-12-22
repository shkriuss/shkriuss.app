package app.shkriuss.core.testing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room3.RoomDatabase
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Makes every read of the shown rows of [table] fail until
 * [acceptReadsOfShown], as when the database cannot be read for a moment:
 * the column `deletedAt` has another name. The table stays, so Room can
 * still watch it for writes.
 */
fun RoomDatabase.refuseReadsOfShown(table: String) = rename("$table RENAME COLUMN deletedAt TO gone")

/** Ends [refuseReadsOfShown]. No read starts by it: the next write starts one. */
fun RoomDatabase.acceptReadsOfShown(table: String) = rename("$table RENAME COLUMN gone TO deletedAt")

/** Runs `ALTER TABLE` with [change], a new name for a table or a column. No read starts by it. */
fun RoomDatabase.rename(change: String) = runBlocking {
    useWriterConnection { connection -> connection.executeSQL("ALTER TABLE $change") }
}

/** A write to [table] that leaves its rows as they are: what follows the table reads again. The table holds a row at least. */
fun RoomDatabase.writeTo(table: String) = runBlocking {
    withWriteTransaction { executeSQL("UPDATE $table SET id = id") }
}

/**
 * Runs [start] while Room can read every table but cannot begin to watch
 * one: its own table of what was written has another name meanwhile.
 */
fun <T> RoomDatabase.whileRoomCannotStartToWatch(start: () -> T): T {
    rename("room_table_modification_log RENAME TO room_log_away")
    return start().also { rename("room_log_away RENAME TO room_table_modification_log") }
}

/**
 * The ViewModels of one test. [end] stops them before their database
 * closes. The app never closes its database, but here a screen that cannot
 * read would go on trying in a closed one, and its error would fail a
 * later test.
 */
class StartedModels {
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
