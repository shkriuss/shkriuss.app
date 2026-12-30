package app.shkriuss.core.testing

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import app.shkriuss.core.data.SystemSqliteDriver

/**
 * The system SQLite driver, which can do something right before a read
 * transaction begins: for what comes between two reads of the app.
 *
 * Only a read transaction counts (`withReadTransaction`, deferred in
 * SQLite). After each write, Room looks in a transaction of its own, an
 * immediate one, for the tables that changed. It does so on another
 * thread, at any time, so it could take the place of the read of the test.
 */
class BeforeATransaction(private val driver: SQLiteDriver = SystemSqliteDriver()) : SQLiteDriver by driver {
    private val lock = Any()

    /**
     * Runs once, on the connection of the next read transaction, before it
     * begins. Then it is null again. That can be a read of the app itself,
     * such as the one whether sync is on after each save. So every read
     * transaction that begins meanwhile waits until this is over.
     */
    var next: ((SQLiteConnection) -> Unit)? = null

    override fun open(fileName: String): SQLiteConnection {
        val connection = driver.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement {
                if (sql.startsWith("BEGIN DEFERRED")) synchronized(lock) { next?.also { next = null }?.invoke(connection) }
                return connection.prepare(sql)
            }
        }
    }
}
