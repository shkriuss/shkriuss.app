package app.shkriuss.core.testing

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import app.shkriuss.core.data.SystemSqliteDriver

/**
 * The system SQLite driver, which can do something right before a
 * transaction begins: for what comes between two reads of the app.
 */
class BeforeATransaction(private val driver: SQLiteDriver = SystemSqliteDriver()) : SQLiteDriver by driver {
    /** Runs once, on the connection of the next transaction, before it begins. Then it is null again. */
    var next: ((SQLiteConnection) -> Unit)? = null

    override fun open(fileName: String): SQLiteConnection {
        val connection = driver.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement {
                if (sql.startsWith("BEGIN")) next?.also { next = null }?.invoke(connection)
                return connection.prepare(sql)
            }
        }
    }
}
