package app.shkriuss.core.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteProgram
import android.database.sqlite.SQLiteStatement
import android.database.sqlite.SQLiteTransactionListener
import android.os.CancellationSignal
import android.util.Pair
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteProgram
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SupportSQLiteStatement
import java.util.Locale

/**
 * Runs [block], a step on the database of this file. It fails at once
 * while the file counts as damaged, and tells the file when SQLite finds
 * the damage now. Android tells its own handler of most finds, but not of
 * one while it prepares a statement or begins or ends a transaction.
 */
internal inline fun <T> DatabaseFile?.watched(block: () -> T): T {
    this?.refuseIfDamaged()
    return try {
        block()
    } catch (corrupt: SQLiteDatabaseCorruptException) {
        this?.foundDamaged()
        throw corrupt
    }
}

/**
 * Android's [SQLiteDatabase] as the interface that `androidx.sqlite`'s
 * public connection takes. The library has the same class, but keeps it to
 * itself, and opens it only with the handler that deletes a damaged file.
 *
 * It passes on what that connection calls, and refuses the rest: Room
 * calls none of it, and it would need code that nothing runs.
 */
internal class SystemSqliteDatabase(private val database: SQLiteDatabase, private val file: DatabaseFile?) : SupportSQLiteDatabase {
    override fun compileStatement(sql: String): SupportSQLiteStatement = file.watched { Statement(database.compileStatement(sql), file) }

    override fun query(query: SupportSQLiteQuery): Cursor = file.watched {
        database.rawQueryWithFactory(
            { _, driver, table, program ->
                query.bindTo(Program(program))
                SQLiteCursor(driver, table, program)
            },
            query.sql,
            emptyArray(),
            "",
        )
    }

    override fun execSQL(sql: String) = file.watched { database.execSQL(sql) }

    override fun beginTransaction() = file.watched { database.beginTransaction() }

    override fun beginTransactionNonExclusive() = file.watched { database.beginTransactionNonExclusive() }

    override fun beginTransactionReadOnly() = file.watched { database.beginTransactionReadOnly() }

    /**
     * Refused once the file is damaged. The transaction then ends here, which
     * takes back what it wrote: `androidx.sqlite` calls this and
     * [endTransaction] as one step, so after a refusal nobody calls that one,
     * and the file would stay locked until the process of the app ends.
     */
    override fun setTransactionSuccessful() = try {
        file.watched { database.setTransactionSuccessful() }
    } catch (corrupt: SQLiteDatabaseCorruptException) {
        database.endTransaction()
        throw corrupt
    }

    /**
     * Never refused: a transaction has to end, also on a damaged file. The
     * end is where SQLite writes, so it can be the first step that finds
     * the damage, and Android tells no handler of that.
     */
    override fun endTransaction() {
        try {
            database.endTransaction()
        } catch (corrupt: SQLiteDatabaseCorruptException) {
            file?.foundDamaged()
            throw corrupt
        }
        file?.remember()
    }

    override fun inTransaction(): Boolean = database.inTransaction()

    override fun enableWriteAheadLogging(): Boolean = file.watched { database.enableWriteAheadLogging() }

    override fun disableWriteAheadLogging() = file.watched { database.disableWriteAheadLogging() }

    override val isWriteAheadLoggingEnabled: Boolean get() = database.isWriteAheadLoggingEnabled

    override val isDbLockedByCurrentThread: Boolean get() = database.isDbLockedByCurrentThread

    override val isOpen: Boolean get() = database.isOpen

    override val isReadOnly: Boolean get() = database.isReadOnly

    override val path: String? get() = database.path

    override val maximumSize: Long get() = database.maximumSize

    override var pageSize: Long
        get() = database.pageSize
        set(_) = notUsed()

    override var version: Int
        get() = database.version
        set(_) = notUsed()

    override val attachedDbs: List<Pair<String, String>>? get() = notUsed()

    override val isDatabaseIntegrityOk: Boolean get() = notUsed()

    override fun close() = database.close()

    override fun execSQL(sql: String, bindArgs: Array<out Any?>) = notUsed()

    override fun query(query: String): Cursor = notUsed()

    override fun query(query: String, bindArgs: Array<out Any?>): Cursor = notUsed()

    override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor = notUsed()

    override fun insert(table: String, conflictAlgorithm: Int, values: ContentValues): Long = notUsed()

    override fun delete(table: String, whereClause: String?, whereArgs: Array<out Any?>?): Int = notUsed()

    override fun update(table: String, conflictAlgorithm: Int, values: ContentValues, whereClause: String?, whereArgs: Array<out Any?>?): Int = notUsed()

    override fun beginTransactionWithListener(transactionListener: SQLiteTransactionListener) = notUsed()

    override fun beginTransactionWithListenerNonExclusive(transactionListener: SQLiteTransactionListener) = notUsed()

    override fun yieldIfContendedSafely(): Boolean = notUsed()

    override fun yieldIfContendedSafely(sleepAfterYieldDelayMillis: Long): Boolean = notUsed()

    override fun setMaximumSize(numBytes: Long): Long = notUsed()

    override fun needUpgrade(newVersion: Int): Boolean = notUsed()

    override fun setLocale(locale: Locale) = notUsed()

    override fun setMaxSqlCacheSize(cacheSize: Int) = notUsed()

    override fun setForeignKeyConstraintsEnabled(enabled: Boolean) = notUsed()

    private fun notUsed(): Nothing = throw UnsupportedOperationException("Room does not call this")

    /** The values of a statement or a query. */
    private open class Program(private val program: SQLiteProgram) : SupportSQLiteProgram {
        override fun bindNull(index: Int) = program.bindNull(index)

        override fun bindLong(index: Int, value: Long) = program.bindLong(index, value)

        override fun bindDouble(index: Int, value: Double) = program.bindDouble(index, value)

        override fun bindString(index: Int, value: String) = program.bindString(index, boundText(value))

        override fun bindBlob(index: Int, value: ByteArray) = program.bindBlob(index, value)

        override fun clearBindings() = program.clearBindings()

        override fun close() = program.close()
    }

    /** A statement that gives no rows. */
    private class Statement(private val statement: SQLiteStatement, private val file: DatabaseFile?) : Program(statement), SupportSQLiteStatement {
        override fun execute() = file.watched { statement.execute() }

        override fun executeUpdateDelete(): Int = file.watched { statement.executeUpdateDelete() }

        override fun executeInsert(): Long = file.watched { statement.executeInsert() }

        override fun simpleQueryForLong(): Long = file.watched { statement.simpleQueryForLong() }

        override fun simpleQueryForString(): String? = file.watched { statement.simpleQueryForString() }
    }
}
