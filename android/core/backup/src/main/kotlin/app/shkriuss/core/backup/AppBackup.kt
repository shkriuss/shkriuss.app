package app.shkriuss.core.backup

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
 *
 * There is one answer so far, so an app that wipes cannot use
 * [BackupRunner] yet.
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
}
