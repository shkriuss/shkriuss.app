package app.shkriuss.core.data

import android.database.SQLException
import androidx.room3.PooledConnection
import androidx.room3.RoomDatabase
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import java.io.File

/**
 * Notes, in the transaction that clears words of a record, that the
 * database file has to be written anew (ADR 0042, point 6). The next
 * [checkpoint] does it, also after a stop of the app.
 *
 * [SecureDelete] writes over the bytes that a write clears. But as rows
 * grow and move, SQLite can leave an old copy of a row in the unused part
 * of a page, and nothing writes over that. Only a file written anew holds
 * no such copy.
 *
 * [RecordWriter] calls this by itself for a wipe, and for a deletion that
 * replaces a stored record. An app calls it when it clears words with
 * another write, as Calendar does when it cancels one date of an event.
 */
suspend fun RoomDatabase.oweRewrite() = useWriterConnection { it.oweRewrite() }

/** [RoomDatabase.oweRewrite], on the connection of a write transaction. */
internal suspend fun PooledConnection.oweRewrite() = setRewriteState(OWED)

/**
 * Lets SQLite write the whole database file anew with `VACUUM`, if a wipe
 * since the last time asks for it ([oweRewrite]), or if that was never
 * done, as in a file from an older version. The new pages go through the
 * write-ahead file in one transaction, so the caller cuts that file next.
 *
 * It changes no record, and it never throws for the database. A `VACUUM`
 * that fails, or that the app does not outlive, leaves the file as it was.
 * It is tried again at the next [checkpoint]: after the next wipe, or at
 * the next start.
 *
 * It does not begin:
 * - on a file of more than [MOST_REWRITTEN_BYTES]: Android's SQLite holds
 *   the new file in memory until it is whole;
 * - with less free storage than twice the file ([freeBytes]): the
 *   write-ahead file grows by as much as the file, and the phone must not
 *   be full meanwhile;
 * - on a file in which SQLite finds anything wrong. `VACUUM` writes only
 *   what it can still reach, and it would be the one to find the damage:
 *   the app would close a file whose records it can still show;
 * - once [MOST_TRIES] in a row ended with the app: an app must not end at
 *   each of its starts. The next wipe asks again.
 */
internal suspend fun RoomDatabase.rewriteIfOwed(
    freeBytes: (File) -> Long = File::getUsableSpace,
    mostBytes: Long = MOST_REWRITTEN_BYTES,
    vacuum: suspend (PooledConnection) -> Unit = { it.executeSQL("VACUUM") },
) {
    try {
        val state = useWriterConnection { it.number(STATE_SQL) }
        // Any other number is none of ours: nothing is known of such a file.
        val tries = if (state in OWED..MOST_TRIES) state else OWED
        if (state == REWRITTEN || tries == MOST_TRIES || !mayBeRewritten(freeBytes, mostBytes)) return
        val began = tries + 1
        useWriterConnection { it.setRewriteState(began) }
        val isDone = try {
            useWriterConnection { vacuum(it) }
            true
        } catch (_: SQLException) {
            false
        }
        endTry(began, if (isDone) REWRITTEN else tries)
    } catch (_: SQLException) {
        // Nothing is lost, and the file still says what is owed.
    }
}

/**
 * Notes [state] as the end of the try [began]: only one that the app did
 * not outlive stays counted. A wipe since it began asks for one more,
 * because its words can be in the new file, and that stays.
 */
private suspend fun RoomDatabase.endTry(began: Long, state: Long) = withWriteTransaction {
    if (number(STATE_SQL) == began) setRewriteState(state)
}

private suspend fun RoomDatabase.mayBeRewritten(freeBytes: (File) -> Long, mostBytes: Long): Boolean = useWriterConnection { connection ->
    val path = connection.usePrepared("PRAGMA database_list") { if (it.step()) it.getText(2) else "" }
    val bytes = connection.number("PRAGMA page_count") * connection.number("PRAGMA page_size")
    // A database in memory has no path, and nothing to clear.
    path.isNotEmpty() && bytes <= mostBytes && freeBytes(File(path)) >= 2 * bytes &&
        connection.usePrepared("PRAGMA integrity_check(1)") { it.step() && it.getText(0) == "ok" }
}

/** SQLite leaves `application_id` to the app: a number in the first page of the file, written in the caller's transaction. */
private suspend fun PooledConnection.setRewriteState(state: Long) = executeSQL("$STATE_SQL = $state")

private suspend fun PooledConnection.number(sql: String): Long = usePrepared(sql) { if (it.step()) it.getLong(0) else 0 }

/** Reads the state of the file: [OWED], up to [MOST_TRIES], or [REWRITTEN]. */
internal const val STATE_SQL = "PRAGMA application_id"

/** The largest file that is written anew. It takes as much memory, and a second or a few, in which other writes of the app wait. */
internal const val MOST_REWRITTEN_BYTES = 100_000_000L

/** The state of a file that has to be written anew, and that of a new file. Up to [MOST_TRIES]: how often that began, and the app ended. */
internal const val OWED = 0L

/** How many tries in a row may end with the app. */
internal const val MOST_TRIES = 3L

/** The state of a file from which no words were cleared since it was written anew. */
internal const val REWRITTEN = 100L
