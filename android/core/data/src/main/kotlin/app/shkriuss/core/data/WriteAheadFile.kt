package app.shkriuss.core.data

import android.database.SQLException
import androidx.room3.RoomDatabase
import androidx.room3.useWriterConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Takes what was wiped out of the files of the database (ADR 0042, point
 * 6). If words were cleared since the last time, SQLite first writes the
 * database file anew ([rewriteIfOwed]). Then every frame of the
 * write-ahead file moves into the database file, and that file is cut to
 * zero.
 *
 * It waits for open reads as long as SQLite's busy time allows. Returns
 * false if a read stayed open, so the checkpoint could not finish. A
 * database file that could not be written anew does not count here: that
 * is tried again at the next call, and until then an old copy of what was
 * wiped can stay in it. Cutting the file does not write over its old
 * frames, which stay in the phone's storage under Android's file-based
 * encryption.
 */
suspend fun RoomDatabase.checkpoint(): Boolean {
    rewriteIfOwed()
    return useWriterConnection { connection ->
        connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { statement ->
            // One row: busy (1 if it could not finish), the frames in the file, the frames moved.
            !statement.step() || statement.getLong(0) == 0L
        }
    }
}

/**
 * The write-ahead file of an app that wipes the content of deleted
 * records. SQLite writes each change there first, so what was wiped can
 * stay in it until it is cut to zero. The app cuts it after each wipe and
 * at every start (docs/architecture/data.md, "What an app that wipes
 * needs").
 *
 * [checkpoint] cuts it once, in an app its database's
 * [RoomDatabase.checkpoint]. [background] is where a checkpoint that could
 * not finish is tried again, so that no caller waits for it. It lives as
 * long as the app. With null nothing is tried again before the next wipe
 * or start. Neither has a default, because what was deleted stays on the
 * phone until a checkpoint finishes. [wait] waits between two tries. Tests
 * pass their own.
 */
class WriteAheadFile(
    private val background: CoroutineScope?,
    private val checkpoint: suspend () -> Boolean,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
) {
    /** One checkpoint at a time: of two that write the database file anew, one could take the end of the other for its own. */
    private val turn = Mutex()

    /**
     * Cuts the file. If that cannot finish, because a read stays open past
     * SQLite's busy time, or if the database refuses it, it is tried again
     * in [background] after 1, 5 and 30 seconds, so that no caller waits;
     * then at the next wipe or start. True if it finished now.
     */
    suspend fun checkpointOrRetry(): Boolean {
        if (tryCheckpoint()) return true
        background?.launch {
            for (pause in RETRY_MILLIS) {
                wait(pause)
                if (tryCheckpoint()) break
            }
        }
        return false
    }

    /** Cuts the file, once. False if it could not finish or the database refused it: the next wipe or start tries again. */
    suspend fun tryCheckpoint(): Boolean = try {
        turn.withLock { checkpoint() }
    } catch (_: SQLException) {
        false
    }

    private companion object {
        /** The pauses before each new try of a checkpoint that could not finish. */
        val RETRY_MILLIS = listOf(1_000L, 5_000L, 30_000L)
    }
}
