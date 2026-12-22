package app.shkriuss.core.data

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import java.io.File
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** A damaged database file that **Start empty** put aside, with what belongs to it. */
data class SetAsideFile(
    /** When it was put aside, in milliseconds since 1970. No two have the same. */
    val atMillis: Long,
    /** The size of all that was put aside, in bytes. */
    val bytes: Long,
    /**
     * True if the database file was empty or gone ([DatabaseFile.isLost]).
     * Then the files that its records named were put aside, and the
     * write-ahead file, which can hold the latest records, if one was left.
     */
    val lost: Boolean,
)

/**
 * The database file of an app, which is never deleted because it is
 * damaged. Android's own way to open a database deletes a file that
 * SQLite finds damaged, and the app then starts with no records and says
 * nothing (docs/architecture/data.md, "A damaged file").
 *
 * [systemSqliteDatabaseBuilder] opens the file through this. Once SQLite
 * finds damage, [isDamaged] is true, also after a restart of the app, and
 * the file is neither read nor written any more: every read and write of
 * the app fails, as when the database cannot be read. The app then shows
 * nothing but the question of `core/security`, with two answers:
 *
 * - [tryAgain] checks the file once more.
 * - [startEmpty] asks to put the file aside. The next start of the app
 *   does it, before anything opens the database. [setAside] gives what was
 *   put aside, until the user deletes it ([delete]).
 *
 * After both, the app has to start again: what it runs has met the damage.
 *
 * An app class makes one, before its database. [folders] are the folders
 * of files that the records name, in the no-backup files folder. They go
 * aside with the database: with an empty one, the app would delete those
 * files as files that no record needs. For the same reason a database file
 * that is empty or gone while they hold a file counts as damaged
 * ([isLost]).
 */
class DatabaseFile(
    /** The app. */
    val context: Context,
    /** The file name, in the app's database folder. */
    val name: String,
    private val folders: List<String> = emptyList(),
    private val clock: Clock = Clock.System,
    private val work: CoroutineContext = Dispatchers.IO,
) {
    private val file: File = context.getDatabasePath(name)

    /** Holds [mark], and one folder for each file that was put aside, named by its time. */
    private val folder = File(context.noBackupFilesDir, FOLDER)

    /** An empty file, there while the database file counts as damaged. */
    private val mark = File(folder, MARK)

    init {
        // Before the database is opened, and before the app looks at its files. A few renames on one file system.
        finishStartEmpty()
        // The mark of a file that is gone would call the next one damaged.
        if (!file.exists()) mark.delete()
    }

    /**
     * True if, as the app started, the file was empty or gone while
     * [folders] still held a file. SQLite takes that for a new database and
     * finds no damage, but no app makes such files before it opened its
     * database.
     */
    val isLost: Boolean = wanted() == null && holdsNothing() && folders.any { File(context.noBackupFilesDir, it).walk().any(File::isFile) }

    /** Also while a move did not end: no new database may start beside what is left of the old one. */
    private val damaged = MutableStateFlow(isLost || wanted() != null || (mark.exists() && file.exists()))

    /** True once SQLite found the file damaged, or if it [isLost], until the app started again after [tryAgain] or [startEmpty]. */
    val isDamaged: StateFlow<Boolean> = damaged.asStateFlow()

    /**
     * Checks the whole file, and reads only. True if SQLite finds nothing
     * wrong with it now, as after a read of the phone's storage that failed
     * once: then the app may start again, and opens as usual.
     */
    suspend fun tryAgain(): Boolean = withContext(work) {
        // A move that could not begin is called off: it would put aside a file that is fine.
        (isFine() && wanted()?.delete() != false).also { fine -> if (fine) mark.delete() }
    }

    /**
     * Asks to put the damaged file aside at the next start of the app. True
     * if that is written down, so that the app may start again.
     */
    suspend fun startEmpty(): Boolean = withContext(work) { wanted() != null || File(folder, "${clock.nowMillis()}$WANTED").mkdirs() }

    /** What was put aside and is not deleted yet, the newest first. */
    suspend fun setAside(): List<SetAsideFile> = withContext(work) {
        folder.listFiles().orEmpty()
            .mapNotNull { aside -> aside.name.toLongOrNull()?.let { at -> setAsideFile(aside, at) } }
            .sortedByDescending(SetAsideFile::atMillis)
    }

    /** Deletes [aside] for good. True if nothing of it is left. */
    suspend fun delete(aside: SetAsideFile): Boolean = withContext(work) { File(folder, aside.atMillis.toString()).deleteRecursively() }

    /** SQLite found the file damaged. Any thread. */
    internal fun foundDamaged() {
        damaged.value = true
        try {
            folder.mkdirs()
            mark.createNewFile()
        } catch (_: IOException) {
            // The storage is full, say. The next start then finds the damage again by itself.
        }
    }

    /** Fails as a read of the damaged file does, without touching it, once it was found damaged. */
    internal fun refuseIfDamaged() {
        if (damaged.value) throw SQLiteDatabaseCorruptException("The database file is damaged")
    }

    private fun setAsideFile(aside: File, atMillis: Long) = SetAsideFile(
        atMillis,
        bytes = aside.walk().filter(File::isFile).sumOf(File::length),
        lost = File(aside, name).length() == 0L,
    )

    /** Also true if there is no file: its length is then 0. */
    private fun holdsNothing(): Boolean = file.length() == 0L

    private fun isFine(): Boolean {
        // SQLite would call an empty file fine, and delete the write-ahead file beside it, even on a connection that only reads.
        if (holdsNothing()) return false
        return try {
            // Read only, with a handler that does nothing: a check must not change the file.
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY) {}.use { database ->
                database.rawQuery("PRAGMA integrity_check(1)", null).use { it.moveToFirst() && it.getString(0) == "ok" }
            }
        } catch (_: SQLException) {
            false
        }
    }

    /** The folder of a [startEmpty] that is not finished, or null. */
    private fun wanted(): File? = folder.listFiles()?.find { it.name.endsWith(WANTED) }

    /**
     * Moves the database file and [folders] into the folder that
     * [startEmpty] made, deletes the mark of the old file, and then gives
     * that folder its last name. The app can stop after each step: the next
     * start goes on where it ended, and until the last name is there the
     * database stays closed. So the mark is never left beside a new
     * database, which would then count as damaged. No file is ever
     * overwritten.
     */
    private fun finishStartEmpty() {
        val wanted = wanted() ?: return
        val parts = SQLITE_FILES.map { File("${file.path}$it") } + folders.map { File(context.noBackupFilesDir, it) }
        for (part in parts.filter(File::exists)) {
            val to = File(wanted, part.name)
            if (to.exists() || !part.renameTo(to)) return
        }
        if (mark.exists() && !mark.delete()) return
        wanted.renameTo(File(folder, wanted.name.removeSuffix(WANTED)))
    }

    private companion object {
        /** In the no-backup files folder, on the same file system as the database, so that a move is a rename. */
        const val FOLDER = "shk-damaged"
        const val MARK = "damaged"
        const val WANTED = ".wanted"

        /** The database and the files that SQLite keeps beside it, which belong to it. */
        val SQLITE_FILES = listOf("", "-wal", "-shm", "-journal")
    }
}
