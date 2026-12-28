package app.shkriuss.core.data

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * Turns SQLite's `secure_delete` on when the database opens, so that the
 * bytes a write clears are written over in the database file. An app that
 * wipes the content of deleted records adds it to the builder of its
 * database (ADR 0042, point 6). Nothing adds it by itself: an app that
 * wipes says so in its own code (docs/architecture/data.md, "What an app
 * that wipes needs").
 *
 * On the system SQLite every write runs on the one connection that the
 * pragma reaches, so every page a write frees or changes is written over.
 * The tests of each app that wipes check it on that connection.
 *
 * It does not reach an old copy that SQLite leaves in the unused part of a
 * page when it moves rows. [checkpoint] takes those out ([oweRewrite]).
 */
object SecureDelete : RoomDatabase.Callback() {
    override suspend fun onOpen(connection: SQLiteConnection) {
        connection.execSQL("PRAGMA secure_delete = ON")
    }
}
