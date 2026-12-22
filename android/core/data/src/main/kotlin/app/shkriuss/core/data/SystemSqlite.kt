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
 */
inline fun <reified T : RoomDatabase> systemSqliteDatabaseBuilder(file: DatabaseFile): RoomDatabase.Builder<T> =
    Room.databaseBuilder<T>(file.context, file.name).setDriver(SystemSqliteDriver(file))
