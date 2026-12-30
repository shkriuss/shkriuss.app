package app.shkriuss.feature.budget

import android.net.Uri
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.SystemSqliteDriver
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.writeBackup
import java.io.InputStream
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking

/**
 * Another phone with Budget, set up with the keys of [crypto], on a
 * database of its own and the same [clock]. Its records have other IDs
 * than those of the test's phone. Close it at the end of the test.
 */
internal class AnotherPhone(private val crypto: ShkCrypto, private val clock: TestClock) : AutoCloseable {
    private val database = memoryDatabase()

    /** The categories, entries, limits and settings of the other phone. */
    val repository = BudgetRepository(database, clock, IdSource.RandomUuid, checkpoint = { true }, defaultCurrency = { "GEL" })

    /** Adds an entry of spending in GEL, as the form does. */
    fun add(note: String, minor: Long, categoryId: String = NO_CATEGORY): Entry =
        checkNotNull(runBlocking { repository.addEntry(NewEntry(Kind.SPENDING, gel(minor), categoryId, DEC_16, note)) })

    /** Adds a category of spending, as **New category** does. */
    fun addCategory(name: String): Category = checkNotNull(runBlocking { repository.addCategory(name, Kind.SPENDING) })

    /** Writes a backup of everything it has into the document [to]. */
    fun writeBackup(to: Uri) =
        writeBackup(crypto, BudgetServices.APP_NAME, BudgetBackupContent(database, clock, IdSource.RandomUuid), clock, to)

    override fun close() = database.close()
}

/**
 * The system SQLite driver, which can do something right before a
 * transaction begins: for what comes between two reads of the app.
 */
internal class BeforeATransaction(private val driver: SQLiteDriver = SystemSqliteDriver()) : SQLiteDriver by driver {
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

/** Collects what Budget lists into a backup. */
internal class ListingSink : BackupSink {
    /** The records, in the order they were listed. */
    val records = mutableListOf<BackupRecord>()

    /** Each count of files left out that was given. */
    val leftOut = mutableListOf<Long>()

    override suspend fun record(record: BackupRecord) {
        records += record
    }

    override suspend fun file(id: String, length: Long, content: InputStream) = error("Budget lists no files")

    override fun filesLeftOut(count: Long) {
        leftOut += count
    }
}

/** A checked backup that holds [records] and, as far as its counts say, [files] files. */
internal class ListedBackup(private val records: List<BackupRecord>, private val files: Int) : CheckedBackup {
    override val dataVersion = BudgetBackupContent.DATA_VERSION
    override val madeAt = 0L
    override val recordCount = records.size.toLong()
    override val fileCount = files.toLong()

    override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

    override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = Unit
}

/** Runs the work of Budget at once, on the thread that asks for it. A test can [hold] it back until [goOn]. */
internal class HeldWork : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()

    @Volatile
    private var isHeld = false

    fun hold() {
        isHeld = true
    }

    fun goOn() {
        isHeld = false
        while (true) (waiting.poll() ?: return).run()
    }

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = isHeld

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        waiting += block
    }
}
