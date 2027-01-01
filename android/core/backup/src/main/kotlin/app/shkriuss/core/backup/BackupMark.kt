package app.shkriuss.core.backup

import android.util.AtomicFile
import java.io.File
import java.io.IOException

/**
 * What an app says about its last backup or restore when it starts again
 * (docs/architecture/backup-format.md, "Work that goes on"): one line in
 * [file], kept from the moment the work begins until the user has closed
 * the dialog that says how it ended. Without it, a backup that Android cut
 * off, by stopping the app, would end without a word.
 *
 * It names the kind of work and the counts of its dialog, and nothing
 * else: no name or address of the document, and nothing of a record.
 *
 * A mark that cannot be written stops no backup and no restore. Every
 * function reads or writes a file, so call them off the main thread.
 */
internal class BackupMark(file: File) {
    private val file = AtomicFile(file)

    /** A backup has begun. Until [written], the next start says that it was not finished. */
    fun backupBegins() = put(BACKUP)

    /** The backup is written, without [leftOut] files. Until [ended], the next start says that it was not checked. */
    fun written(leftOut: Long) = put("$NOT_CHECKED $leftOut")

    /** A restore has begun. Until [ended], the next start says that it was not finished. */
    fun restoreBegins() = put(RESTORE)

    /**
     * The work has ended with [step], whose dialog shows now. Until
     * [remove], the next start says it again. One that failed says only
     * that it was not finished: what to do is the same.
     */
    fun ended(step: BackupStep) = when (step) {
        is BackupStep.Written -> put("$WRITTEN ${step.count} ${step.files} ${step.leftOut}")
        is BackupStep.WrittenNotChecked -> written(step.leftOut)
        BackupStep.WrittenNotUsable -> backupBegins()
        BackupStep.Restored -> put(RESTORED)
        // The file held another backup, and the app asks again: nothing runs, and nothing has changed.
        is BackupStep.Question -> remove()
        else -> Unit
    }

    /** The user has read how it ended, or nothing had begun. */
    fun remove() = file.delete()

    /** What to say at this start, or null: nothing had begun, or the user has read how it ended. */
    fun read(): BackupStep? {
        val line = try {
            file.readFully().decodeToString()
        } catch (_: IOException) {
            return null
        }
        val words = line.split(' ')
        val counts = words.drop(1).map { it.toLongOrNull() ?: return null }
        return when (words.first() to counts.size) {
            BACKUP to 0 -> BackupStep.NotFinished
            NOT_CHECKED to 1 -> BackupStep.WrittenNotChecked(counts[0])
            WRITTEN to 3 -> BackupStep.Written(counts[0], counts[1], counts[2])
            RESTORE to 0 -> BackupStep.RestoreNotFinished
            RESTORED to 0 -> BackupStep.Restored
            else -> null
        }
    }

    /** Writes [line] and flushes it to storage, in place of the one before. If that fails, the one before stays. */
    private fun put(line: String) {
        try {
            val output = file.startWrite()
            try {
                output.write(line.encodeToByteArray())
                file.finishWrite(output)
            } catch (_: IOException) {
                file.failWrite(output)
            }
        } catch (_: IOException) {
            // The storage takes no file now. The work itself goes on.
        }
    }

    private companion object {
        const val BACKUP = "backup"
        const val NOT_CHECKED = "not-checked"
        const val WRITTEN = "written"
        const val RESTORE = "restore"
        const val RESTORED = "restored"
    }
}
