package app.shkriuss.core.backup

import app.shkriuss.core.data.RecordFields
import java.io.File
import java.io.InputStream

/**
 * What one app gives to a backup and takes from one. Each data app
 * implements it once. `core/backup` knows no table and no record type of
 * any app, so everything that is the app's own goes through here.
 *
 * The rules are in docs/architecture/backup-format.md, "What an app puts
 * in" and "The restore rule".
 */
interface BackupContent {
    /**
     * The app's own number for what its records and files mean inside a
     * backup. It starts at 1 and only goes up. Raise it whenever an older
     * version of the app could not use what this one writes. A backup
     * with a higher number than this is refused before [restore] is
     * called.
     */
    val dataVersion: Int

    /**
     * Lists everything that goes into a backup: every record, deleted
     * ones too, and then every file whose stored stream is on this
     * device. All of it is one snapshot. A file that is left out is
     * counted with [BackupSink.filesLeftOut].
     *
     * An app that wipes the content of deleted records
     * ([BackupWipe.BeforeEach]) looks for one that still holds its content
     * in the same read, before it gives the first record, and throws
     * [NotWipedException] if there is one. Then no backup is made.
     *
     * A backup calls it twice: first to see that everything can be read,
     * before the document is opened, and then to write it.
     */
    suspend fun list(into: BackupSink)

    /**
     * Gives the app's own checks of a backup with the data version
     * [dataVersion]: every check that [restore] makes before it writes,
     * and nothing that writes. A check of a backup, after a backup and
     * before the question of a restore, calls it once the backup's
     * Manifest is read, and only for a data version that is not above
     * [dataVersion]. So does a restore that finds another backup in the
     * file, before the app asks again. It refuses by throwing, as
     * [restore] does, and may do so here already, for example for a data
     * version it does not read. What it throws passes through.
     */
    fun checker(dataVersion: Int): BackupChecker

    /**
     * Takes a backup into the app. It is called only with a backup that
     * was read to its end and passed every check of `core/backup`. The
     * app's own [checker] saw the file before the question, not this read
     * of it. So make each of those checks here again, before anything is
     * written, and refuse by throwing as [checker] does.
     *
     * Write the records in one database transaction, through
     * `RecordWriter.takeFromBackup`. After it, move in the files whose
     * records were taken. If some do not come in, throw
     * [FilesNotMovedInException] at the very end. A [CheckedBackup.dataVersion] below
     * [dataVersion] is an older backup, which the app must still read.
     *
     * What follows a restore in the app runs here too, after the
     * transaction. A failure of it must not leave this function as an
     * exception that also stands for a refused transaction, such as
     * `SQLException`: [BackupRunner] would then say that nothing in the
     * app changed, although the records are written.
     */
    suspend fun restore(from: CheckedBackup)
}

/**
 * The app's own checks of what one backup holds, while a check reads it
 * (docs/architecture/backup-format.md, "Checking a backup"). They are the
 * checks of the app's [BackupContent.restore] before it writes, so a
 * backup that the check takes, the app's restore takes too. They store
 * nothing and change nothing in the app. Each refuses by throwing, as
 * the restore does.
 */
interface BackupChecker {
    /** Checks one record. The records come in the order of the backup, before the first file. */
    fun record(record: BackupRecord)

    /** Checks one file: the ID [id] of its record, and the length of its stream, [length] bytes. */
    fun file(id: String, length: Long)

    /** Checks what can only be checked once every record and file was seen. Called last. */
    fun end()
}

/** Where an app lists its records and files while a backup is written. */
interface BackupSink {
    /** Adds one record. Every record comes before the first file. */
    suspend fun record(record: BackupRecord)

    /**
     * Adds one file: the stored, encrypted stream of the file whose record
     * has the ID [id], byte for byte. [content] must hold exactly [length]
     * bytes. It is read here and not closed.
     */
    suspend fun file(id: String, length: Long, content: InputStream)

    /**
     * Says how many bytes the files that follow hold in all: the sum of
     * the lengths the app will give to [file]. Then the progress of the
     * backup has a total ([BackupProgress]). Call it once, before the first
     * file. An app that does not call it gets a progress with no total.
     */
    fun fileBytes(total: Long) = Unit

    /**
     * Says that [count] more files are not in this backup, because their
     * stored streams are not on this device. Their records are still
     * listed. The numbers of all calls are added up and given back with
     * the result of writing the backup.
     */
    fun filesLeftOut(count: Long)
}

/**
 * One record on its way into or out of a backup.
 *
 * [type] says which kind of record it is, for example one name per table.
 * It holds the letters `a` to `z`, the digits and `_`, and is at most 64
 * characters long. [content] is the rest of the record, in the app's own
 * encoding, at most 16 MiB. It never holds the change number.
 */
class BackupRecord(val type: String, val fields: RecordFields, val content: ByteArray) {
    /** Names the record and never shows what is in it. */
    override fun toString(): String = "BackupRecord($type ${fields.id})"
}

/**
 * A backup that was read to its end and passed every check of
 * `core/backup`. Its records and files are put aside in the app's own
 * storage until [BackupContent.restore] returns.
 */
interface CheckedBackup {
    /** The data version of the app that made the backup. Never above the app's own. */
    val dataVersion: Int

    /** When the backup was made, in milliseconds since 1970-01-01T00:00:00Z. */
    val madeAt: Long

    /** How many records the backup holds. */
    val recordCount: Long

    /** How many files the backup holds. */
    val fileCount: Long

    /** Calls [action] for every record, in the order of the backup. They are read as needed, not held in memory. */
    suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit)

    /** Calls [action] for every file, in the order of the backup. */
    suspend fun forEachFile(action: suspend (CheckedFile) -> Unit)
}

/** One file of a checked backup: its stored, encrypted stream, put aside in the app's own storage. */
interface CheckedFile {
    /** The ID of the file's record. */
    val id: String

    /** The length of the stream in bytes. */
    val length: Long

    /** Opens the stream for reading. The caller closes it. */
    fun open(): InputStream

    /**
     * Moves the stream to [target] in the app's file store, replacing a
     * file that is there. Nothing is copied: the file is renamed. After
     * this the file is no longer part of the checked backup.
     */
    fun moveTo(target: File)
}

/**
 * Thrown by an app's [BackupContent.restore] and its [BackupChecker] when
 * a backup holds something this version of the app cannot read: another
 * record type, a value outside its limits, or anything else its own
 * checks refuse. It is the third failure of
 * docs/architecture/backup-format.md, "The answers". The message names
 * what was wrong, never what a record holds.
 */
class UnreadableBackupException(reason: String) : Exception("The app cannot read this backup: $reason")

/**
 * Thrown by [BackupContent.list] of an app that wipes, when a deleted
 * record still holds its content: the wipe before the backup
 * ([BackupWipe.BeforeEach]) did not reach it. The backup stops, so it never
 * holds deleted content.
 */
class NotWipedException : Exception("A deleted record is not wiped yet")

/**
 * Thrown by [BackupContent.restore] of an app that stores files, at its
 * very end, when some files that are not deleted did not come in: the
 * restore is done, and its records are taken. Restoring the same backup
 * again brings the files.
 *
 * It is no `IOException`: that would stand for a document that could not be
 * read, and say that nothing in the app changed.
 */
class FilesNotMovedInException : Exception("Some files of the restore did not move in")

/**
 * Thrown by [BackupContent.restore], at its very end, when every record and
 * file came in, but the phone could not confirm that it stored them for
 * good: a power loss could still take them. The user then keeps the backup
 * for now. An app whose restore flushes nothing never throws it.
 *
 * It is no `IOException`, as [FilesNotMovedInException].
 */
class NotStoredForGoodException : Exception("The phone did not confirm that the restore is stored")
