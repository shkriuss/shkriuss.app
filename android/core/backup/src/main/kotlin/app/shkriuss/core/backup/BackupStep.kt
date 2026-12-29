package app.shkriuss.core.backup

import java.time.LocalDateTime

/**
 * Where a backup or a restore stands, or how it ended
 * (docs/apps/water/spec.md, "Backup and restore screens"). Each is one
 * dialog of the app. No step holds what a record holds, or a file name.
 */
sealed interface BackupStep {
    /** "Writing the backup". */
    data object Writing : BackupStep

    /** "Checking the backup": the file just written, or the file picked for a restore. */
    data object Checking : BackupStep

    /** "Restoring the backup". */
    data object Restoring : BackupStep

    /**
     * The backup is written, and the file was read again and is whole. It
     * holds [count] records of the type that the app counts
     * ([AppBackup.countedType]), without the deleted ones.
     */
    data class Written(val count: Long) : BackupStep

    /** The file was written, but it does not pass the check. It must not be relied on. */
    data object WrittenNotUsable : BackupStep

    /**
     * The backup is written, but it was not checked: the file could not be
     * read again, the keys could not be used, as once the phone is locked,
     * or what was read is not the backup just written, such as an older
     * copy that a storage app handed back.
     */
    data object WrittenNotChecked : BackupStep

    /** Writing the file failed, for example because the storage is full. */
    data object NotWritten : BackupStep

    /**
     * No backup was made: the app could not finish wiping what was deleted
     * first ([BackupWipe.BeforeEach]). An app that wipes nothing never gets
     * here.
     */
    data object NotWiped : BackupStep

    /** No backup was made: the app cannot use its keys now. */
    data object NoKeys : BackupStep

    /**
     * "Restore this backup?" The file passed the check. It was made at
     * [madeAt], local time, and holds [count] records of the type that the
     * app counts, without the deleted ones. [backup] is what the check
     * read: **Restore** takes only that backup.
     */
    data class Question(val madeAt: LocalDateTime, val count: Long, val backup: BackupSummary) : BackupStep

    /** "Backup restored". */
    data object Restored : BackupStep

    /** The file is not taken, for the reason that [answer] gives. Nothing in the app changed. */
    data class Refused(val answer: BackupAnswer) : BackupStep

    /** Reading the file failed. Nothing in the app changed. */
    data object NotRead : BackupStep

    /** The backup could not be put aside on the phone, for example because there is no room. Nothing in the app changed. */
    data object NoRoom : BackupStep

    /** The backup holds something this version of the app cannot read. Nothing in the app changed. */
    data object Unreadable : BackupStep
}
