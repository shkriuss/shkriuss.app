package app.shkriuss.core.testing

import android.content.Context
import android.database.SQLException
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.SystemSqliteDriver
import java.io.File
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
    return ByteArray(size) { 7 }.also(path::writeBytes)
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
    val file = DatabaseFile(context, name, clock = TestClock(atMillis))
    writeDamaged(file, size)
    check(runBlocking { file.startEmpty() }) { "Start empty was not written down" }
    // The next start of the app.
    DatabaseFile(context, name)
    check(File(context.noBackupFilesDir, "shk-damaged/$atMillis/$name").length() == size.toLong()) { "The file was not put aside" }
}

private const val SOME_PAGES = 8_192
