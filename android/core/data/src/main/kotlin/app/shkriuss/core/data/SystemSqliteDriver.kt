package app.shkriuss.core.data

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.SupportSQLiteConnection

/**
 * Room's way to the SQLite of the Android system (ADR 0004). It does what
 * `AndroidSQLiteDriver` of `androidx.sqlite` does, with one difference:
 * that one opens a database with Android's default handler, which deletes
 * a file that SQLite finds damaged. This one deletes nothing and tells
 * [file] (ADR 0051).
 *
 * With a [file], it opens that file and no other, whatever name it is
 * given: Room has none for it ([systemSqliteDatabaseBuilder]). [file] is
 * null only for a database that no app keeps: one in memory, or one of a
 * test.
 */
class SystemSqliteDriver(private val file: DatabaseFile? = null) : SQLiteDriver {
    @Suppress("INAPPLICABLE_JVM_NAME") // As in `AndroidSQLiteDriver` (KT-31420).
    @get:JvmName("hasConnectionPool")
    override val hasConnectionPool: Boolean get() = true

    override fun open(fileName: String): SQLiteConnection {
        // Asked at each open: Android makes the folder of the databases then, if it is not there.
        val path = file?.run { context.getDatabasePath(name).path } ?: fileName
        val database = file.watched { SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.CREATE_IF_NECESSARY) { file?.foundDamaged() } }
        return SupportSQLiteConnection(SystemSqliteDatabase(database, file))
    }
}
