package app.shkriuss.core.backup

import android.database.SQLException

/**
 * What only the app knows about its backups, beside its records
 * ([BackupContent]). Each app that uses [BackupRunner] implements it once.
 *
 * Nothing here has a default: a wrong answer can lose files, or put
 * deleted content into a backup, so each app says all of it in its own
 * code (docs/adr/0054-repeated-app-code-moves-into-core.md, "Backup and
 * restore, with their screens").
 */
interface AppBackup {
    /**
     * The type name of the records that the dialogs count, for example
     * `intake`, the drinks of Water. Deleted ones are never counted.
     */
    val countedType: String

    /** Whether the app stores files. */
    val files: BackupFiles

    /** Whether the app wipes the content of deleted records. */
    val wipe: BackupWipe
}

/**
 * The files of an app, as its backups need to know them.
 *
 * There is one answer so far, so an app that stores files cannot use
 * [BackupRunner] yet.
 */
sealed interface BackupFiles {
    /**
     * The app stores no files: no record of it holds a wrapped file key.
     *
     * NEVER SAY THIS IN AN APP THAT STORES FILES. [BackupRunner] then ends
     * a pending move of the file keys at once, which deletes the key those
     * files need ([BackupRunner.finishPendingFileKeyMove]): they are lost.
     *
     * A backup that holds a file is refused.
     */
    data object None : BackupFiles
}

/**
 * What an app wipes before a backup, so that no deleted content goes into
 * it.
 */
sealed interface BackupWipe {
    /**
     * The app wipes nothing: what a deleted record held stays in it, and
     * goes into a backup with it.
     *
     * NEVER SAY THIS IN AN APP THAT WIPES. Its backups could then hold
     * what the user deleted.
     */
    data object None : BackupWipe

    /**
     * The app wipes the content of what was deleted. [wipe] does it once
     * more before each backup, for every deleted record that is not wiped
     * yet, because a stop or a full disk may have kept an earlier wipe from
     * it. [BackupRunner] calls it before the backup reads its first record,
     * off the main thread.
     *
     * [wipe] says whether the backup may go on. An app can tell more than
     * whether its records are wiped, and what that means is its own
     * decision. Budget, for one, goes on when the write-ahead file could
     * not be cut to zero: what a backup holds is read from the records, not
     * from the files of the database. If the database refuses the wipe, it
     * throws the [SQLException], and no backup is made.
     *
     * This alone does not keep deleted content out of a backup: [wipe]
     * leaves alone what an Undo may still bring back, and a record can be
     * deleted right after it. So the app's [BackupContent.list] looks
     * again, in the read that gives the records, and stops the backup with
     * a [NotWipedException].
     */
    class BeforeEach(val wipe: suspend () -> Boolean) : BackupWipe
}
