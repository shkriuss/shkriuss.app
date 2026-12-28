package app.shkriuss.core.data

import androidx.room3.Room
import androidx.room3.RoomDatabase

/**
 * Starts the builder of the database in [file], on the system SQLite
 * (ADR 0004). Every app database is built through this.
 *
 * The driver is [SystemSqliteDriver]: the SQLite of the Android system,
 * with no native code in the app, and a damaged file stays (ADR 0051). The
 * database file is protected by Android's file-based encryption. Room
 * checks on open that a migration exists for every version step, and stops
 * if one is missing. Never call `fallbackToDestructiveMigration` on the
 * builder: it would delete records.
 *
 * The database lives in [file], not in memory: the driver opens that file,
 * whatever Room calls it. Room gets no name, because for a database with a
 * name it first makes a lock file beside it. If storage refuses that file,
 * Room throws an `IllegalStateException`, which no screen expects, and the
 * app closes. The lock would keep two processes apart, and an app of the
 * suite is one process. Without it, storage that refuses answers with an
 * `SQLException`, which every screen shows (docs/architecture/data.md,
 * "Storage that opens no file").
 */
inline fun <reified T : RoomDatabase> systemSqliteDatabaseBuilder(file: DatabaseFile): RoomDatabase.Builder<T> =
    Room.inMemoryDatabaseBuilder<T>(file.context).setDriver(SystemSqliteDriver(file))
