package app.shkriuss.core.data

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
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
    /** What was put aside if the database file was empty or gone, or null if it is there. */
    val remains: Remains?,
)

/** What is left of the records of an app whose database file is empty or gone ([DatabaseFile.remains]). */
enum class Remains {
    /** Files that the records name, such as photos, and perhaps [CHANGES] too. */
    FILES,

    /** Only the write-ahead file, with the latest changes. SQLite cannot read it without the database file. */
    CHANGES,

    /** None. Only a mark says that the app had a database. So nothing goes aside, and no [SetAsideFile] has this. */
    NOTHING,
}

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
 * files as files that no record needs. So there is no default: an app
 * that stores no files says so with an empty list, and one that keeps them
 * with `core/photos` makes a [DatabaseWithFiles]. A database file that is
 * empty or gone counts as damaged too, if the app had one ([remains]).
 */
open class DatabaseFile(
    /** The app. */
    val context: Context,
    /** The file name, in the app's database folder. */
    val name: String,
    private val folders: List<String>,
    private val clock: Clock = Clock.System,
    private val work: CoroutineContext = Dispatchers.IO,
) {
    /**
     * True if the records of the app name files: it named a folder of them.
     * `core/backup` compares it with what the app says of its files there,
     * because an app that says twice whether it has files could say two
     * different things.
     */
    val namesFiles: Boolean = folders.isNotEmpty()

    private val file: File = context.getDatabasePath(name)

    /** Holds [mark], and one folder for each file that was put aside, named by its time. */
    private val folder = File(context.noBackupFilesDir, FOLDER)

    /** An empty file, there while the database file counts as damaged. */
    private val mark = File(folder, MARK)

    /** An empty file, there once the app had a database, until **Start empty**. */
    private val had = File(context.noBackupFilesDir, "$HAD$name")

    /** An empty file, there once the app opened its database while it was not known whether a [startEmpty] is written down. */
    private val opened = File(context.noBackupFilesDir, "$OPENED$name")

    /** True once [had] is there, so that not every write looks for it. */
    @Volatile
    private var remembered = false

    /**
     * What [folder] held as the app started, or null if that is not known.
     * One look decides for the whole start: of two, one can fail and the
     * other not, and the app would miss a [startEmpty] that did not end.
     */
    private val atStart: List<File>? = listed(folder)

    /**
     * True if a [startEmpty] did not end at this start either. The move is
     * before the database is opened, and before the app looks at its files.
     * It is a few renames on one file system.
     */
    private val isUnfinished: Boolean = !atStart.orEmpty().filter { it.name.endsWith(WANTED) }.all(::finishStartEmpty)

    init {
        // The mark of a file that is gone would call the next one damaged. One that cannot be looked at now may be there.
        if (!mayBeThere(file)) mark.delete()
        // No Start empty is written down any more.
        if (atStart != null && !isUnfinished) opened.delete()
        remember()
    }

    /**
     * What was left as the app started, if the file was empty or gone then.
     * Null if the file is there, and at the first start. SQLite takes such
     * a file for a new database, finds no damage, and deletes the
     * write-ahead file. But nothing of this is there before a database is:
     * no app makes files for its records first, SQLite writes the database
     * file before it puts anything into the write-ahead file, and [had] is
     * made last.
     */
    val remains: Remains? =
        if (!isUnfinished) remainsOf(file, context.noBackupFilesDir) ?: Remains.NOTHING.takeIf { holdsNothing() && mayBeThere(had) } else null

    /**
     * Also while a move did not end: no new database may start beside what
     * is left of the old one.
     */
    private val damaged = MutableStateFlow(remains != null || isUnfinished || (wasMarked() && mayBeThere(file)) || !mayOpen())

    /** True once SQLite found the file damaged, or if only its [remains] are there, until the app started again after [tryAgain] or [startEmpty]. */
    val isDamaged: StateFlow<Boolean> = damaged.asStateFlow()

    /**
     * Checks the whole file, and reads only. True if SQLite finds nothing
     * wrong with it now, as after a read of the phone's storage that failed
     * once: then the app may start again, and opens as usual.
     */
    suspend fun tryAgain(): Boolean = withContext(work) {
        isFine() && callOffStartEmpty() && deleteIfThere(mark)
    }

    /**
     * Asks to put the damaged file aside at the next start of the app. True
     * if that is written down, so that the app may start again. If nothing
     * is left, nothing goes aside, and the next start is as the first one.
     */
    suspend fun startEmpty(): Boolean = withContext(work) {
        if (remains == Remains.NOTHING) forget() else writeDownStartEmpty() && deleteIfThere(opened)
    }

    /** What was put aside and is not deleted yet, the newest first. */
    suspend fun setAside(): List<SetAsideFile> = withContext(work) {
        listed(folder).orEmpty()
            .mapNotNull { aside -> aside.name.toLongOrNull()?.let { at -> setAsideFile(aside, at) } }
            .sortedByDescending(SetAsideFile::atMillis)
    }

    /**
     * False only if it is certain that no file is put aside, not even in
     * part. The keys that such a file needs may go only then
     * (docs/security/crypto-design.md, "The keys of a damaged database").
     * It is certain only once the folder is gone, and only an empty one
     * goes ([removeIfEmpty]). So this is also true while the mark of a
     * damaged file is there.
     */
    suspend fun mayHaveSetAside(): Boolean = withContext(work) { mayBeThere(folder) && !removeIfEmpty(folder) }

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

    /**
     * Notes that the app has a database, if its file holds something: a
     * later start that finds it empty or gone then knows that it is lost.
     * Any thread. The end of each transaction calls this, and the first one
     * makes the tables. If the storage is full, say, the next one tries again.
     */
    internal fun remember() {
        if (remembered || holdsNothing()) return
        remembered = try {
            had.createNewFile() || had.exists()
        } catch (_: IOException) {
            false
        }
    }

    /** Fails as a read of the damaged file does, without touching it, once it was found damaged. */
    internal fun refuseIfDamaged() {
        if (damaged.value) throw SQLiteDatabaseCorruptException("The database file is damaged")
    }

    private fun setAsideFile(aside: File, atMillis: Long) = SetAsideFile(
        atMillis,
        bytes = aside.walk().filter(File::isFile).sumOf(File::length),
        remains = remainsOf(File(aside, name), aside),
    )

    /** What is left of the records of [database], whose [folders] are in [parent], or null if it is there or nothing is left. */
    private fun remainsOf(database: File, parent: File): Remains? = when {
        database.length() > 0 -> null
        folders.any { mayHoldFiles(File(parent, it)) } -> Remains.FILES
        File("${database.path}$WRITE_AHEAD").length() > 0 -> Remains.CHANGES
        else -> null
    }

    /**
     * False only if it is certain that no file is in [folder], at any depth.
     * An app that started empty beside files it could not see for a moment
     * would delete them later, as files that no record needs.
     */
    private fun mayHoldFiles(folder: File): Boolean = listed(folder)?.any { !it.isDirectory || mayHoldFiles(it) } ?: true

    /**
     * What is in [folder]: nothing if it is certain that it is not there,
     * and null if that is not known now, as when a read of the storage
     * fails. Never through `File.listFiles`: it takes a read that fails
     * for the end of the folder, and gives a list that is too short, or
     * empty.
     */
    private fun listed(folder: File): List<File>? = try {
        Files.newDirectoryStream(folder.toPath()).use { entries -> entries.map { it.toFile() } }
    } catch (_: DirectoryIteratorException) {
        null
    } catch (_: IOException) {
        if (mayBeThere(folder)) null else emptyList()
    }

    /** False only if it is certain that [file] is not there. `File.exists` says no also if a look at it failed. */
    private fun mayBeThere(file: File): Boolean = !Files.notExists(file.toPath())

    /**
     * Removes [folder] if it is certain that nothing is in it. That takes
     * two answers. Some storage gives a list that is too short and reports
     * no failure, but Android does not remove a folder that holds
     * something. And the ext4 of Linux 5.4 and older removes a folder that
     * it cannot read, with all that is in it, but the list then fails.
     */
    private fun removeIfEmpty(folder: File): Boolean = listed(folder)?.isEmpty() == true && folder.delete()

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

    /** True if the file counted as damaged as the app started. If [folder] cannot be listed, a look at the mark alone may still say so. */
    private fun wasMarked(): Boolean = atStart?.any { it.name == MARK } ?: mark.exists()

    /**
     * False if the database must stay closed because it is not known
     * whether a [startEmpty] is written down. If the file is empty or gone,
     * the old one may have moved. If it is there, the app opens it and
     * notes that ([opened]): what the user adds from here on must not go
     * aside at a later start, which finds the [startEmpty].
     */
    private fun mayOpen(): Boolean = atStart != null || (!holdsNothing() && noteOpened())

    private fun noteOpened(): Boolean = try {
        opened.createNewFile() || opened.exists()
    } catch (_: IOException) {
        false
    }

    /** False if that failed, or if it is not known now whether one is written down already: there is never a second. */
    private fun writeDownStartEmpty(): Boolean {
        val held = listed(folder) ?: return false
        return held.any { it.name.endsWith(WANTED) } || File(folder, "${clock.nowMillis()}$WANTED").mkdirs()
    }

    /**
     * Calls off a [startEmpty] whose move could not begin: it would put
     * aside a file that is fine. False if it did begin, or if it is not
     * known now whether there is one.
     */
    private fun callOffStartEmpty(): Boolean = listed(folder)?.filter { it.name.endsWith(WANTED) }?.all(::removeIfEmpty) ?: false

    /**
     * Moves the database file and [folders] into the folder that
     * [startEmpty] made, deletes the marks of the old file ([forget]), and
     * then gives that folder its last name. The app can stop after each
     * step: the next start goes on where it ended, and until the last name
     * is there the database stays closed. So no mark of the old database is
     * left when a new one may start, which would then count as damaged or
     * lost. No file is ever overwritten.
     *
     * If the app opened the database since ([opened]), the file holds more
     * than the user asked to put aside. The [startEmpty] is then called
     * off, and the app asks again. False if neither came to its end.
     */
    private fun finishStartEmpty(wanted: File): Boolean {
        if (mayBeThere(opened)) return removeIfEmpty(wanted)
        val parts = SQLITE_FILES.map { File("${file.path}$it") } + folders.map { File(context.noBackupFilesDir, it) }
        // One that cannot be looked at now may be there: its move then fails, and the next start tries again.
        for (part in parts.filter(::mayBeThere)) {
            val to = File(wanted, part.name)
            if (mayBeThere(to) || !part.renameTo(to)) return false
        }
        if (!forget()) return false
        // A clock that was set back can give the time of an earlier file, whose folder is never replaced: the next free one then.
        val free = generateSequence(wanted.name.removeSuffix(WANTED).toLong()) { it + 1 }.first { !File(folder, "$it").exists() }
        return wanted.renameTo(File(folder, "$free"))
    }

    /** Deletes what says that the app had a database, and that it was damaged. True if both are gone. */
    private fun forget(): Boolean = listOf(mark, had).all(::deleteIfThere)

    /** True if it is certain that [file] is gone. */
    private fun deleteIfThere(file: File): Boolean = !mayBeThere(file) || file.delete()

    private companion object {
        /** In the no-backup files folder, on the same file system as the database, so that a move is a rename. */
        const val FOLDER = "shk-damaged"
        const val MARK = "damaged"
        const val WANTED = ".wanted"

        /** Before the name of the database, in the no-backup files folder. */
        const val HAD = "shk-had-"
        const val OPENED = "shk-opened-"

        /** SQLite writes a change here first, and later into the database file. */
        const val WRITE_AHEAD = "-wal"

        /** The database and the files that SQLite keeps beside it, which belong to it. */
        val SQLITE_FILES = listOf("", WRITE_AHEAD, "-shm", "-journal")
    }
}
