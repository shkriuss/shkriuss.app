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
 * The files of an app, as its backups need to know them. [BackupRunner]
 * compares the answer with the app's `DatabaseFile`, which names the folder
 * of its files, and refuses to start with one that does not fit.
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

    /**
     * The app stores files: each has a record with its wrapped key, and a
     * stream on the phone. The dialogs then show how far a backup, its
     * check and a restore have come, and how many files a backup holds and
     * leaves out (`BackupFileWords`).
     */
    class Stored(
        /**
         * The app's own move of the file keys to the recovery key. Before
         * each backup [BackupRunner] lets it go on, because no backup is
         * made while it is pending. ONLY THIS MOVE MAY END IT, once every
         * file key is sealed again: before that, a file whose key is not
         * can never be opened again.
         *
         * What it cannot do now it leaves for later. It throws nothing for
         * that, and neither for keys that cannot be read now.
         */
        val moveFileKeys: suspend () -> Unit,
        /**
         * The look at every file before a backup, once the wipe and
         * [moveFileKeys] have run and only if a backup can be made. It runs
         * before the document is opened, so an older backup in it is still
         * whole, and says how many bytes of how many were read
         * (`looked(done, total)`). It may wait, such as for an unlocked app.
         *
         * It stops no backup because of a damaged file: the app's
         * [BackupContent.list] leaves that file out, and says so with
         * [BackupSink.filesLeftOut]. If the records cannot be read, it
         * throws the [SQLException], and no backup is made.
         */
        val lookAtFiles: suspend (looked: (done: Long, total: Long) -> Unit) -> Unit,
        /**
         * For an app whose files can be gigabytes: a backup, its check and
         * the reading of a restore then have **Stop**, and a restore looks
         * at the free room first. Null, for an app with small files, loses
         * nothing but these two.
         */
        val large: LargeFiles? = null,
    ) : BackupFiles
}

/** The room of the phone, as the restore of an app with large files needs to know it ([BackupFiles.Stored.large]). */
class LargeFiles(
    /** How many bytes are free on the phone now. */
    val freeBytes: () -> Long,
    /** How many of them the app always leaves free. */
    val keepFree: Long,
) {
    /** How many bytes the user must free before [bytes] more fit on the phone. 0 if they do. */
    internal fun missingFor(bytes: Long): Long {
        val room = freeBytes() - keepFree
        if (bytes <= room) return 0
        // A storage app can name any length.
        return (bytes - room).takeIf { it > 0 } ?: Long.MAX_VALUE
    }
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
