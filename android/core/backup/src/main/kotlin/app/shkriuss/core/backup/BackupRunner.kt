package app.shkriuss.core.backup

import android.content.Context
import android.database.SQLException
import android.net.Uri
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.DatabaseFile
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlin.math.floor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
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
 * - In an app that stores files, the app's own move of the file keys and
 *   its look at every file come before each backup ([BackupFiles.Stored]).
 *   Each step is told again each time the whole percent changes
 *   ([BackupProgress]).
 * - What only the app knows, it says in [app].
 *
 * [appName] is the name that [crypto] was made with. [databaseFile] is the
 * file of the app's records: whether it names a folder of files must fit
 * what [app] says of them. [zone] gives the phone's time zone now. [work]
 * is where the reading and writing runs, and the app's wipe, off the main
 * thread.
 */
class BackupRunner(
    context: Context,
    private val crypto: ShkCrypto,
    private val appName: AppName,
    private val app: AppBackup,
    databaseFile: DatabaseFile,
    content: BackupContent,
    private val clock: Clock,
    private val zone: () -> ZoneId,
    private val work: CoroutineContext,
) {
    // The staging folder is in the no-backup files folder, next to the keys, and not in the cache folder, which
    // Android may empty at any time (docs/architecture/backup-format.md, "Staging").
    private val backups =
        Backups(context.contentResolver, crypto.backups, appName, content, File(context.noBackupFilesDir, STAGING_FOLDER), clock, work, app.large)

    /**
     * The one backup or restore that runs for the app, and the dialog that
     * shows for it, on every screen of the app. [BackupViewModel] starts
     * each through it.
     */
    internal val running = RunningBackup(this, BackupMark(File(context.noBackupFilesDir, MARK)), PickedAccess(context), work)

    /** The deletion of what a stopped restore left in the staging folder, once [start] began it. A restore waits for it, and [look] can. */
    @Volatile
    private var clearing: Job? = null

    init {
        // A mistake in the code of an app, which every test of that app then finds. An app that keeps files and says that it
        // has none would lose them (finishPendingFileKeyMove). One that names no folder for them would lose them after
        // "Start empty" (docs/architecture/data.md, "A damaged file").
        require((app.files is BackupFiles.Stored) == databaseFile.namesFiles) {
            "What the app says of its files does not fit the folders that its database file names"
        }
    }

    /**
     * Call once when the app starts. In [scope], off the main thread, it
     * first finds out whether a backup or a restore was running when the
     * app stopped, or had ended without the user having read how: then its
     * dialog shows ([BackupStep.NotFinished]). Then it runs
     * [Backups.start]: it deletes what a restore left in the staging
     * folder when the app stopped in the middle of it. That can be
     * thousands of files, so the first screen does not wait for it. A
     * restore waits until it is done, so it never deletes what a new
     * restore puts aside. In an app with large files, the look before it
     * waits too.
     */
    fun start(scope: CoroutineScope) {
        clearing = scope.launch(work) {
            running.start()
            backups.start()
        }
    }

    /**
     * Ends a pending move of the file keys, in an app that stores no files
     * ([BackupFiles.None]). While one is pending, the app makes no backup
     * (`KeySetup.fileKeyMoveIsPending`). The app calls it before each look
     * at its keys: when it starts, when its screen starts, and before it
     * goes on after the recovery key was first needed.
     *
     * In an app that stores files it does nothing: only the app's own move
     * ends it ([BackupFiles.Stored.moveFileKeys]), and the app lets that one
     * go on at the same moments.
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
            is BackupFiles.Stored -> Unit
        }
    }

    /** The name suggested for a new backup, such as `water-2026-11-13.shkbackup`. The user may change it. */
    fun suggestedName(): String = BackupDocuments.fileName(appName, clock.nowMillis(), zone())

    /**
     * Whether the app has large files ([LargeFiles]). The writing of a
     * backup, its check and the reading of a restore can then be stopped:
     * what is told a step throws a `CancellationException`, and that comes
     * out of [write], [look] or [restore].
     */
    internal val hasLargeFiles: Boolean = app.large != null

    /** The step that shows from the first moment of a check before a restore. */
    internal val firstLook: BackupStep = BackupStep.Checking(canStop = hasLargeFiles)

    /** The step that shows from the first moment of a restore. */
    internal val firstOfRestore: BackupStep = BackupStep.Restoring(canStop = hasLargeFiles)

    /** The step that shows from the first moment of a backup, before [write] tells its own. */
    val firstStep: BackupStep
        get() = when (app.files) {
            BackupFiles.None -> BackupStep.Writing()
            is BackupFiles.Stored -> BackupStep.CheckingFiles()
        }

    /**
     * Writes a backup into the document [to], and then reads it again and
     * checks everything a restore checks, so that a backup that cannot be
     * restored is found on the day it is made. First the app wipes what was
     * deleted, if it is one that does, and in an app that stores files the
     * move of the file keys goes on, and the app looks at every file.
     * [show] gets the steps on the way, with their percent, so the screen
     * can say so. Returns how it ended.
     */
    suspend fun write(to: Uri, show: (BackupStep) -> Unit): BackupStep = write(to, show, written = {})

    /**
     * The same, and [written] is told once the whole backup is in the
     * document, before the check: how many files it leaves out.
     */
    internal suspend fun write(to: Uri, show: (BackupStep) -> Unit, written: (leftOut: Long) -> Unit): BackupStep {
        if (!wipedFirst()) return BackupStep.NotWiped
        if (!lookedAtFiles(show)) return BackupStep.NotWritten
        val begins = BackupStep.Writing(canStop = hasLargeFiles)
        show(begins)
        // After Stop this throws. The document is then never opened, and an older backup in it stays whole.
        val opens = { if (hasLargeFiles) show(begins) }
        val export = try {
            when (val result = backups.export(to, opens, percentsOf(show, BackupStep::Writing))) {
                is ExportResult.Written -> result
                ExportResult.NotReady -> return if (fileKeysStillMove()) BackupStep.FilesStillMoving else BackupStep.NoKeys
                ExportResult.NoKeysNow -> return BackupStep.NoKeys
            }
        } catch (_: NotWipedException) {
            return BackupStep.NotWiped
        } catch (_: IOException) {
            return BackupStep.NotWritten
        }
        written(export.filesLeftOut)
        show(firstLook)
        return checkWritten(to, export, show)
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
     * In an app that stores files, lets the move of the file keys go on,
     * and then has the app look at every file, with [show] told how far that
     * is. False if the app's records cannot be read: then no backup is made.
     */
    private suspend fun lookedAtFiles(show: (BackupStep) -> Unit): Boolean = when (val files = app.files) {
        BackupFiles.None -> true
        is BackupFiles.Stored -> {
            files.moveFileKeys()
            try {
                // Without its keys no backup is made, and no file is read for nothing: the export after this says why.
                if (withContext(work) { crypto.backups.mayMakeBackup() }) {
                    files.lookAtFiles { done, total -> show(BackupStep.CheckingFiles(percentOf(BackupProgress(done, total)))) }
                }
                true
            } catch (_: SQLException) {
                false
            }
        }
    }

    /**
     * True if some file keys are still sealed by the key the app had before
     * its recovery key, in an app that stores files. In one that stores
     * none, a backup that is not ready has another reason to name: the app
     * has no recovery key, or could not read its keys to end the move.
     */
    private suspend fun fileKeysStillMove(): Boolean = when (app.files) {
        BackupFiles.None -> false
        is BackupFiles.Stored -> withContext(work) {
            try {
                crypto.setup.fileKeyMoveIsPending()
            } catch (_: Exception) {
                // The keys cannot be read now: they cannot be used now either.
                false
            }
        }
    }

    /**
     * Reads the document [written] again, right after [export] wrote it,
     * with [show] told how far that is. What is read must be that backup:
     * when it was made, to the millisecond, and the same counts. A storage
     * app that hands back an older copy of the document has not let the new
     * one be checked.
     */
    private suspend fun checkWritten(written: Uri, export: ExportResult.Written, show: (BackupStep) -> Unit): BackupStep = try {
        when (val checked = backups.check(written, progress = percentsOf(show, BackupStep::Checking))) {
            is CheckResult.Good -> {
                refuseFiles(checked.backup)
                if (export.isThe(checked.backup)) {
                    BackupStep.Written(countOf(checked.backup), checked.backup.files, export.filesLeftOut)
                } else {
                    BackupStep.WrittenNotChecked(export.filesLeftOut)
                }
            }
            // Without its keys the app learned nothing about the file: the phone may have locked since it was written.
            is CheckResult.Refused ->
                if (checked.answer == BackupAnswer.NoKeysNow) BackupStep.WrittenNotChecked(export.filesLeftOut) else BackupStep.WrittenNotUsable
        }
    } catch (_: UnreadableBackupException) {
        // The app's own checks refuse what it wrote: it cannot be restored.
        BackupStep.WrittenNotUsable
    } catch (_: IOException) {
        // Not every storage app lets a file be read right after it was written.
        BackupStep.WrittenNotChecked(export.filesLeftOut)
    }

    /**
     * Checks the document [picked] before a restore, with [show] told
     * "Checking the backup" and its percent. A good one gives the question,
     * with what the backup says about itself. One that holds something the
     * app cannot read is refused here already, before the question. So is
     * a good one that an app with large files has no room for. What a
     * stopped restore left may be much of that room, so it is deleted
     * first.
     */
    suspend fun look(picked: Uri, show: (BackupStep) -> Unit): BackupStep = try {
        if (hasLargeFiles) clearing?.join()
        when (val checked = backups.check(picked, forRestore = true, percentsOf(show, BackupStep::Checking))) {
            is CheckResult.Good -> questionOf(checked.backup)
            is CheckResult.Refused -> BackupStep.Refused(checked.answer)
        }
    } catch (_: UnreadableBackupException) {
        BackupStep.Unreadable
    } catch (noRoom: NotEnoughRoomException) {
        BackupStep.NotEnoughRoom(noRoom.missing, questionOf(noRoom.backup))
    } catch (_: IOException) {
        BackupStep.NotRead
    }

    /**
     * Restores the document [picked], if it still holds the backup that
     * [question] showed, with [show] told "Restoring the backup" and its
     * percent. The restore and what the app does in it, such as moving its
     * files in, are one step: it is not cut when its caller goes away. If
     * the document now holds another backup, nothing changes, and the
     * answer is the question again, with what the document holds now. In an
     * app with large files, one that does not fit on the phone any more is
     * looked at again first, as [look] does. If the database refuses the
     * records, as on a full disk, the transaction rolls back and the answer
     * is that the phone has not enough room.
     */
    suspend fun restore(picked: Uri, question: BackupStep.Question, show: (BackupStep) -> Unit): BackupStep = withContext(NonCancellable) {
        clearing?.join()
        try {
            when (val restored = backups.restore(picked, question.backup, percentsOf(show, BackupStep::Restoring))) {
                is RestoreResult.Restored -> BackupStep.Restored
                is RestoreResult.Changed -> questionOf(restored.backup)
                is RestoreResult.Refused -> BackupStep.Refused(restored.answer)
                // The phone filled up since the question, or the document holds another file now. Only a look can say which.
                RestoreResult.NotEnoughRoom -> look(picked, show)
            }
        } catch (_: FilesNotMovedInException) {
            BackupStep.RestoredFilesLeft
        } catch (_: NotStoredForGoodException) {
            BackupStep.RestoredKeepBackup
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
            is BackupFiles.Stored -> Unit
        }
    }

    /** How many records of the type that the app counts a backup holds, without the deleted ones. */
    private fun countOf(backup: BackupSummary): Long = backup.notDeleted[app.countedType] ?: 0L

    /**
     * What tells [show] the [step] with its percent, for [Backups]. In an
     * app that stores no files it tells nothing: a backup of records alone
     * takes a moment, and its dialog shows a circle. Only an app with large
     * files has a step that can be stopped.
     */
    private fun percentsOf(show: (BackupStep) -> Unit, step: (percent: Int?, canStop: Boolean) -> BackupStep): (BackupProgress) -> Unit =
        when (app.files) {
            BackupFiles.None -> { _ -> }
            is BackupFiles.Stored -> { progress -> show(step(percentOf(progress), progress.canStop && hasLargeFiles)) }
        }

    private companion object {
        val AppBackup.large: LargeFiles? get() = (files as? BackupFiles.Stored)?.large

        /** The folder a restore puts a backup aside in, until the whole of it was checked. Only [Backups] uses it. */
        const val STAGING_FOLDER = "shk-restore"

        /** The file with what the next start of the app says about a backup or a restore. Only [BackupMark] uses it. */
        const val MARK = "shk-backup-mark"

        const val PERCENT = 100.0

        /** The whole percent of [progress], rounded down so that 100 means done, or null while its total is not known. */
        fun percentOf(progress: BackupProgress): Int? = progress.fraction?.let { floor(it * PERCENT).toInt() }
    }
}
