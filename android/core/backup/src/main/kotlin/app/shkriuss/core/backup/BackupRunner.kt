package app.shkriuss.core.backup

import android.content.Context
import android.database.SQLException
import android.net.Uri
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Backup and restore as the dialogs of an app show them, on [Backups]:
 * each function does one thing the user asked for, and answers with the
 * step to show ([BackupStep]). Each failure that [Backups] names is a
 * step too.
 *
 * - A backup is checked right after it is written: the file is read again
 *   to its last byte (the owner's decision for Water).
 * - What follows a restore is the app's: it runs inside its
 *   [BackupContent.restore].
 * - In an app that wipes, the app's wipe comes before each backup
 *   ([BackupWipe.BeforeEach]). While a deleted record still holds its
 *   content, no backup is made.
 * - What only the app knows, it says in [app]. An app that stores files
 *   cannot use this class yet.
 *
 * [appName] is the name that [crypto] was made with. [zone] gives the
 * phone's time zone now. [work] is where the reading and writing runs, and
 * the app's wipe, off the main thread.
 */
class BackupRunner(
    context: Context,
    private val crypto: ShkCrypto,
    private val appName: AppName,
    private val app: AppBackup,
    content: BackupContent,
    private val clock: Clock,
    private val zone: () -> ZoneId,
    private val work: CoroutineContext,
) {
    // The staging folder is in the no-backup files folder, next to the keys, and not in the cache folder, which
    // Android may empty at any time (docs/architecture/backup-format.md, "Staging").
    private val backups =
        Backups(context.contentResolver, crypto.backups, appName, content, File(context.noBackupFilesDir, STAGING_FOLDER), clock, work)

    /**
     * Call once when the app starts. It is [Backups.start]: it deletes
     * what a restore left in the staging folder when the app stopped in the
     * middle of it.
     */
    fun start() = backups.start()

    /**
     * Ends a pending move of the file keys, in an app that stores no files
     * ([BackupFiles.None]). While one is pending, the app makes no backup
     * (`KeySetup.fileKeyMoveIsPending`). The app calls it before each look
     * at its keys: when it starts, when its screen starts, and before it
     * goes on after the recovery key was first needed.
     *
     * Without keys from a recovery key the old keyset stays: `core/crypto`
     * refuses to delete it then.
     *
     * It reads key files, and a hardware key can be slow: call it off the
     * main thread. Keys that cannot be read now throw [BlobException].
     */
    fun finishPendingFileKeyMove() {
        when (app.files) {
            BackupFiles.None -> {
                if (!crypto.setup.fileKeyMoveIsPending()) return
                if (!crypto.status().hasDerivedKeys) return
                // ONLY BECAUSE THE APP STORES NO FILES (docs/apps/water/spec.md, "Files", point 4).
                //
                // A pending move may end at once only because no row of the app
                // holds a wrapped file key. An app that stores files MUST NEVER
                // GET HERE. It must seal every file key again under the new
                // `file-key`, as docs/security/crypto-design.md says ("The
                // file-key keyset without a recovery key"), before anything calls
                // finishFileKeyMove(). Otherwise the files sealed with the old key
                // can never be opened again: they are lost.
                // A damaged database that was put aside holds no such key either, so the old keys are not kept for one.
                crypto.setup.finishFileKeyMove(keepOld = false)
            }
        }
    }

    /** The name suggested for a new backup, such as `water-2026-11-13.shkbackup`. The user may change it. */
    fun suggestedName(): String = BackupDocuments.fileName(appName, clock.nowMillis(), zone())

    /**
     * Writes a backup into the document [to], and then reads it again and
     * checks everything a restore checks, so that a backup that cannot be
     * restored is found on the day it is made. First the app wipes what was
     * deleted, if it is one that does. [checking] runs between the writing
     * and the check, so the screen can say so. Returns how it ended.
     */
    suspend fun write(to: Uri, checking: () -> Unit): BackupStep {
        if (!wipedFirst()) return BackupStep.NotWiped
        val export = try {
            when (val result = backups.export(to)) {
                is ExportResult.Written -> result
                ExportResult.NotReady, ExportResult.NoKeysNow -> return BackupStep.NoKeys
            }
        } catch (_: NotWipedException) {
            return BackupStep.NotWiped
        } catch (_: IOException) {
            return BackupStep.NotWritten
        }
        checking()
        return checkWritten(to, export)
    }

    /**
     * Runs the app's wipe before a backup. False if the backup may not go
     * on: the app says so, or the database refused the wipe.
     */
    private suspend fun wipedFirst(): Boolean = when (val before = app.wipe) {
        BackupWipe.None -> true
        is BackupWipe.BeforeEach -> withContext(work) {
            try {
                before.wipe()
            } catch (_: SQLException) {
                false
            }
        }
    }

    /**
     * Reads the document [written] again, right after [export] wrote it.
     * What is read must be that backup: when it was made, to the
     * millisecond, and the same counts. A storage app that hands back an
     * older copy of the document has not let the new one be checked.
     */
    private suspend fun checkWritten(written: Uri, export: ExportResult.Written): BackupStep = try {
        when (val checked = backups.check(written)) {
            is CheckResult.Good -> {
                refuseFiles(checked.backup)
                if (export.isThe(checked.backup)) BackupStep.Written(countOf(checked.backup)) else BackupStep.WrittenNotChecked
            }
            // Without its keys the app learned nothing about the file: the phone may have locked since it was written.
            is CheckResult.Refused ->
                if (checked.answer == BackupAnswer.NoKeysNow) BackupStep.WrittenNotChecked else BackupStep.WrittenNotUsable
        }
    } catch (_: UnreadableBackupException) {
        // The app's own checks refuse what it wrote: it cannot be restored.
        BackupStep.WrittenNotUsable
    } catch (_: IOException) {
        // Not every storage app lets a file be read right after it was written.
        BackupStep.WrittenNotChecked
    }

    /**
     * Checks the document [picked] before a restore. A good one gives the
     * question, with what the backup says about itself. One that holds
     * something the app cannot read is refused here already, before the
     * question.
     */
    suspend fun look(picked: Uri): BackupStep = try {
        when (val checked = backups.check(picked)) {
            is CheckResult.Good -> questionOf(checked.backup)
            is CheckResult.Refused -> BackupStep.Refused(checked.answer)
        }
    } catch (_: UnreadableBackupException) {
        BackupStep.Unreadable
    } catch (_: IOException) {
        BackupStep.NotRead
    }

    /**
     * Restores the document [picked], if it still holds the backup that
     * [question] showed. The restore and what the app does after it are
     * one step: it is not cut when the screen goes away. If the document
     * now holds another backup, nothing changes, and the answer is the
     * question again, with what the document holds now. If the database
     * refuses the records, as on a full disk, the transaction rolls back
     * and the answer is that the phone has not enough room.
     */
    suspend fun restore(picked: Uri, question: BackupStep.Question): BackupStep = withContext(NonCancellable) {
        try {
            when (val restored = backups.restore(picked, question.backup)) {
                is RestoreResult.Restored -> BackupStep.Restored
                is RestoreResult.Changed -> questionOf(restored.backup)
                is RestoreResult.Refused -> BackupStep.Refused(restored.answer)
            }
        } catch (_: UnreadableBackupException) {
            BackupStep.Unreadable
        } catch (_: BackupStagingException) {
            BackupStep.NoRoom
        } catch (_: SQLException) {
            // The database refused the restore's writes, as on a full disk: its transaction rolled back.
            BackupStep.NoRoom
        } catch (_: IOException) {
            BackupStep.NotRead
        }
    }

    /** The question before a restore of [backup]: when it was made, in the phone's time zone now, and how many records it counts. */
    private fun questionOf(backup: BackupSummary): BackupStep.Question {
        refuseFiles(backup)
        return BackupStep.Question(LocalDateTime.ofInstant(Instant.ofEpochMilli(backup.madeAt), zone()), countOf(backup), backup)
    }

    /**
     * In an app that stores no files, refuses a backup that holds one, as
     * the app's own checks do. So no question ever shows for one, also if
     * those checks forgot it.
     */
    private fun refuseFiles(backup: BackupSummary) {
        when (app.files) {
            BackupFiles.None -> if (backup.files != 0L) throw UnreadableBackupException("the backup holds files")
        }
    }

    /** How many records of the type that the app counts a backup holds, without the deleted ones. */
    private fun countOf(backup: BackupSummary): Long = backup.notDeleted[app.countedType] ?: 0L

    private companion object {
        /** The folder a restore puts a backup aside in, until the whole of it was checked. Only [Backups] uses it. */
        const val STAGING_FOLDER = "shk-restore"
    }
}
