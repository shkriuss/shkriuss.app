package app.shkriuss.core.backup

import java.time.LocalDateTime

/**
 * Where a backup or a restore stands, or how it ended
 * (docs/apps/water/spec.md, "Backup and restore screens"). Each is one
 * dialog of the app. No step holds what a record holds, or a file name.
 */
sealed interface BackupStep {
    /**
     * The app works: nothing closes the dialog, and its one button is
     * **Stop**, while [canStop].
     * [percent] says how far the work has come, rounded down, so that 100
     * means done. It is null while that is not known, and always in an app
     * that stores no files: the dialog then shows a circle.
     */
    sealed interface Working : BackupStep {
        /** How far the work has come, from 0 to 100, or null. */
        val percent: Int?

        /** Whether **Stop** ends it now. Always false in an app without large files ([LargeFiles]). */
        val canStop: Boolean get() = false
    }

    /**
     * The look at every file before a backup ([BackupFiles.Stored]), such as
     * "Checking your files", at [percent] of their bytes. An app that stores
     * no files never gets here.
     */
    data class CheckingFiles(override val percent: Int? = null) : Working

    /** "Writing the backup", at [percent] of the bytes of the files. */
    data class Writing(override val percent: Int? = null, override val canStop: Boolean = false) : Working

    /** "Checking the backup": the file just written, or the file picked for a restore, at [percent] of it. */
    data class Checking(override val percent: Int? = null, override val canStop: Boolean = false) : Working

    /** "Restoring the backup", at [percent] of the file read. Once the app changes, it cannot be stopped. */
    data class Restoring(override val percent: Int? = null, override val canStop: Boolean = false) : Working

    /**
     * The backup is written, and the file was read again and is whole. It
     * holds [count] records of the type that the app counts
     * ([AppBackup.countedType]), without the deleted ones, and [files]
     * files. [leftOut] files are not in it, for example because their
     * streams are not on this phone. An app that stores no files has none
     * of either.
     */
    data class Written(val count: Long, val files: Long = 0, val leftOut: Long = 0) : BackupStep

    /** The file was written, but it does not pass the check. It must not be relied on. */
    data object WrittenNotUsable : BackupStep

    /**
     * The backup is written, but it was not checked: the file could not be
     * read again, the keys could not be used, as once the phone is locked,
     * or what was read is not the backup just written, such as an older
     * copy that a storage app handed back. Or the user stopped the check.
     * [leftOut] files are not in it, as in [Written].
     */
    data class WrittenNotChecked(val leftOut: Long = 0) : BackupStep

    /** Writing the file failed, for example because the storage is full. */
    data object NotWritten : BackupStep

    /** "Backup stopped": the user stopped it while it was written. What is in the document is not a backup. */
    data object Stopped : BackupStep

    /**
     * The app stopped before a backup was done, or before the user had read
     * why it failed. The next start of the app says so ([BackupMark]).
     */
    data object NotFinished : BackupStep

    /**
     * No backup was made: the app could not finish wiping what was deleted
     * first ([BackupWipe.BeforeEach]). An app that wipes nothing never gets
     * here.
     */
    data object NotWiped : BackupStep

    /** No backup was made: the app cannot use its keys now. */
    data object NoKeys : BackupStep

    /**
     * No backup was made: some file keys are still sealed by the key the
     * app had before its recovery key, and cannot move now
     * ([BackupFiles.Stored.moveFileKeys]). An app that stores no files never
     * gets here.
     */
    data object FilesStillMoving : BackupStep

    /**
     * "Restore this backup?" The file passed the check. It was made at
     * [madeAt], local time, and holds [count] records of the type that the
     * app counts, without the deleted ones. [backup] is what the check
     * read, and says how many files it holds: **Restore** takes only that
     * backup.
     */
    data class Question(val madeAt: LocalDateTime, val count: Long, val backup: BackupSummary) : BackupStep

    /** "Backup restored". */
    data object Restored : BackupStep

    /**
     * "Backup restored", but some files did not come in
     * ([FilesNotMovedInException]). The records are restored, and restoring
     * the same backup again brings the files. An app that stores no files
     * never gets here.
     */
    data object RestoredFilesLeft : BackupStep

    /**
     * "Backup restored", with all its files, but the phone could not confirm
     * that it stored them for good ([NotStoredForGoodException]). The user
     * keeps the backup for now.
     */
    data object RestoredKeepBackup : BackupStep

    /** "Restore stopped": the user stopped it while the file was read. Nothing in the app changed. */
    data object RestoreStopped : BackupStep

    /**
     * The app stopped before a restore was done, or before the user had read
     * why it failed. The next start of the app says so ([BackupMark]). The
     * records are all restored or none is, and in an app that stores files
     * some files may be missing. Restoring the same backup again ends it.
     */
    data object RestoreNotFinished : BackupStep

    /** The file is not taken, for the reason that [answer] gives. Nothing in the app changed. */
    data class Refused(val answer: BackupAnswer) : BackupStep

    /** Reading the file failed. Nothing in the app changed. */
    data object NotRead : BackupStep

    /** The backup could not be put aside on the phone, for example because there is no room. Nothing in the app changed. */
    data object NoRoom : BackupStep

    /**
     * In an app with large files ([LargeFiles]), a restore needs [missing]
     * more free bytes on the phone. The whole file was read before, and is
     * good. Nothing in the app changed. [question] is what would show
     * if there were room: whoever erases files to make some must see which
     * backup holds them.
     */
    data class NotEnoughRoom(val missing: Long, val question: Question) : BackupStep

    /** The backup holds something this version of the app cannot read. Nothing in the app changed. */
    data object Unreadable : BackupStep
}
