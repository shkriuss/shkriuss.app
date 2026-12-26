package app.shkriuss.core.testing

import android.content.Context
import android.database.SQLException
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.Remains
import app.shkriuss.core.data.SystemSqliteDriver
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking

/**
 * Writes a damaged file where the database file of [file] belongs, as a
 * fault of the phone's storage leaves it: SQLite does not know its first
 * bytes. Returns the bytes, so that a test can see that they stay.
 * [size] is the size of the file.
 */
fun writeDamaged(file: DatabaseFile, size: Int = SOME_PAGES): ByteArray {
    val path = file.context.getDatabasePath(file.name)
    checkNotNull(path.parentFile).mkdirs()
    return damagedBytes(size).also(path::writeBytes)
}

/**
 * Damages the database file of [file] and lets SQLite find it, as a read
 * by the app does. For a test of the screens, whose records are in a
 * database in memory: from here on its app shows the question about the
 * damaged file.
 */
fun findDamaged(file: DatabaseFile) {
    writeDamaged(file)
    try {
        SystemSqliteDriver(file).open(file.context.getDatabasePath(file.name).path).close()
    } catch (_: SQLException) {
        // Found as the file was opened.
    }
    check(file.isDamaged.value) { "SQLite did not find the damage" }
}

/**
 * Puts a damaged file of [size] bytes aside at [atMillis], as **Start
 * empty** and the next start of the app do. [name] is the file name of
 * the app's database. Settings then shows the section "Damaged file".
 */
fun putDamagedAside(context: Context, name: String, atMillis: Long, size: Int = SOME_PAGES) {
    val file = DatabaseFile(context, name, folders = emptyList(), clock = TestClock(atMillis))
    writeDamaged(file, size)
    check(runBlocking { file.startEmpty() }) { "Start empty was not written down" }
    // The next start of the app.
    DatabaseFile(context, name, folders = emptyList())
    check(File(context.noBackupFilesDir, "shk-damaged/$atMillis/$name").length() == size.toLong()) { "The file was not put aside" }
}

/**
 * Leaves one file of [size] bytes in [folder], in the no-backup files
 * folder, and no database file, as a fault of the phone's storage can.
 * An app whose records name the files of [folder] then finds its database
 * file lost at its next start. Call it before the app makes its
 * [DatabaseFile]. Returns the file.
 */
fun loseDatabase(context: Context, folder: String, size: Int = SOME_PAGES): File {
    val left = File(context.noBackupFilesDir, "$folder/${UUID.randomUUID()}")
    checkNotNull(left.parentFile).mkdirs()
    return left.apply { writeBytes(damagedBytes(size)) }
}

/** As [putDamagedAside], for a database file that is lost: one file of [size] bytes in [folder] goes aside. */
fun putLostAside(context: Context, name: String, folder: String, atMillis: Long, size: Int = SOME_PAGES) {
    loseDatabase(context, folder, size)
    val file = DatabaseFile(context, name, listOf(folder), TestClock(atMillis))
    check(file.remains == Remains.FILES) { "The file does not count as lost" }
    check(runBlocking { file.startEmpty() }) { "Start empty was not written down" }
    // The next start of the app.
    DatabaseFile(context, name, listOf(folder))
    check(File(context.noBackupFilesDir, "shk-damaged/$atMillis/$folder").list()?.size == 1) { "The folder was not put aside" }
}

/**
 * Leaves the write-ahead file of the database [name], of [size] bytes, and
 * no database file, as a fault of the phone's storage can. The app then
 * finds its database file lost at its next start. Call it before the app
 * makes its [DatabaseFile]. Returns the write-ahead file.
 */
fun loseAllButChanges(context: Context, name: String, size: Int = SOME_PAGES): File {
    val left = File("${context.getDatabasePath(name).path}-wal")
    checkNotNull(left.parentFile).mkdirs()
    return left.apply { writeBytes(damagedBytes(size)) }
}

/** As [putDamagedAside], for a database file that is lost: its write-ahead file of [size] bytes goes aside. */
fun putChangesAside(context: Context, name: String, atMillis: Long, size: Int = SOME_PAGES) {
    loseAllButChanges(context, name, size)
    val file = DatabaseFile(context, name, folders = emptyList(), clock = TestClock(atMillis))
    check(file.remains == Remains.CHANGES) { "The file does not count as lost" }
    check(runBlocking { file.startEmpty() }) { "Start empty was not written down" }
    // The next start of the app.
    DatabaseFile(context, name, folders = emptyList())
    check(File(context.noBackupFilesDir, "shk-damaged/$atMillis/$name-wal").length() == size.toLong()) { "The write-ahead file was not put aside" }
}

/**
 * Leaves nothing of the database [name] that an earlier start of the app
 * had, as a fault of the phone's storage can. The app then finds its
 * database file lost at its next start. Call it before the app makes its
 * [DatabaseFile].
 */
fun loseEverything(context: Context, name: String) {
    writeDamaged(DatabaseFile(context, name, folders = emptyList()))
    // A start with a file, which notes that there is one.
    DatabaseFile(context, name, folders = emptyList())
    check(context.deleteDatabase(name)) { "The database file is still there" }
}

/**
 * Deletes the database [name] and what the app knows of it, so that the
 * next start is as the first one. For a test that opens the app's own
 * file: without this, the next test finds that file lost.
 */
fun forgetDatabase(context: Context, name: String) {
    context.deleteDatabase(name)
    File(context.noBackupFilesDir, "shk-had-$name").delete()
}

/** What the functions of this file write as a damaged file, or as what is left of a lost one. [DamagedFileCheck] looks for it. */
internal fun damagedBytes(size: Int = SOME_PAGES): ByteArray = ByteArray(size) { 7 }

private const val SOME_PAGES = 8_192
