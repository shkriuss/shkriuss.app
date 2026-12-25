package app.shkriuss.feature.budget

import android.database.SQLException
import android.net.Uri
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupDocuments
import app.shkriuss.core.backup.BackupStagingException
import app.shkriuss.core.backup.BackupSummary
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.backup.CheckResult
import app.shkriuss.core.backup.ExportResult
import app.shkriuss.core.backup.RestoreResult
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.feature.budget.data.EntryEntity
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where the recovery key of the app stands (docs/apps/water/spec.md, "What Settings shows before it", as Budget's spec says). */
enum class RecoveryKeyLine {
    /** The app has no recovery key. Settings says "Not set up". */
    NOT_SET_UP,

    /** A setup stopped half way. Settings says "Setup not finished". */
    UNFINISHED,

    /** The app has its keys from a recovery key. Settings says "Set up". */
    SET_UP,
}

/** What the row "App lock" of Settings says ("Settings screen" of docs/apps/water/spec.md, which Budget follows). */
enum class AppLockLine {
    /** The app lock is off, also after a reset. Settings says "Off". */
    OFF,

    /** The app lock is on. Settings says "On". */
    ON,

    /**
     * Budget cannot read whether the app lock is on, and the phone has a
     * screen lock, so it may be on. Settings says "Needs repair", as the
     * app lock screen of `core/security` does.
     */
    NEEDS_REPAIR,
}

/** What Settings shows about the keys: the recovery key, and the app lock. */
data class KeysNow(val recoveryKey: RecoveryKeyLine, val appLock: AppLockLine)

/** Why Budget does not take a file, as docs/user/backup.md names it ("If the app does not take a file"). */
sealed interface BackupRefusal {
    /** The file is something else, for example a photo. */
    data object NotABackup : BackupRefusal

    /** A newer version of Budget made it. */
    data object NewerVersion : BackupRefusal

    /** It is a backup of the app [name]. */
    data class OtherApp(val name: String) : BackupRefusal

    /** It was made with other recovery words. [shortName] is the short name of the key it needs. */
    data class OtherRecoveryKey(val shortName: String) : BackupRefusal

    /** Budget has no keys from a recovery key, or cannot use them now. */
    data object NoKeys : BackupRefusal

    /** The file is cut short or was changed. */
    data object Damaged : BackupRefusal
}

/**
 * Where a backup or a restore stands, or how it ended
 * (docs/apps/water/spec.md, "Backup and restore screens", as
 * docs/apps/budget/spec.md, "As in Water, Tasks and Notes", says). Each
 * is one dialog. No step holds a name, an amount, a note or a file name.
 */
sealed interface BackupStep {
    /** "Writing the backup". */
    data object Writing : BackupStep

    /** "Checking the backup": the file just written, or the file picked for a restore. */
    data object Checking : BackupStep

    /** "Restoring the backup". */
    data object Restoring : BackupStep

    /** The backup is written, and the file was read again and is whole. It holds [entries] entries that are not deleted. */
    data class Written(val entries: Long) : BackupStep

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
     * No backup was made: Budget could not finish wiping what was deleted
     * first (docs/apps/budget/spec.md, "A write fails", the wipe).
     */
    data object NotWiped : BackupStep

    /** No backup was made: Budget cannot use its keys now. */
    data object NoKeys : BackupStep

    /**
     * "Restore this backup?" The file passed the check. It was made at
     * [madeAt], local time, and holds [entries] entries. [backup] is what
     * the check read: **Restore** takes only that backup.
     */
    data class Question(val madeAt: LocalDateTime, val entries: Long, val backup: BackupSummary) : BackupStep

    /** "Backup restored". */
    data object Restored : BackupStep

    /** The file is not taken, for [reason]. Nothing in Budget changed. */
    data class Refused(val reason: BackupRefusal) : BackupStep

    /** Reading the file failed. Nothing in Budget changed. */
    data object NotRead : BackupStep

    /** The backup could not be put aside on the phone, or the database refused the records, as on a full disk. Nothing in Budget changed. */
    data object NoRoom : BackupStep

    /** The backup holds something this version of Budget cannot read. Nothing in Budget changed. */
    data object Unreadable : BackupStep
}

/** True while a backup, its check or a restore runs: its dialog has no button. */
val BackupStep.isWorking: Boolean
    get() = this == BackupStep.Writing || this == BackupStep.Checking || this == BackupStep.Restoring

/**
 * Backup and restore of Budget, on `Backups` of `core/backup`, as in
 * Water and Tasks (docs/apps/budget/spec.md, "As in Water, Tasks and
 * Notes" and "Backup contents"), and what Settings shows about the keys.
 * `BackupViewModel` turns what it gives into dialogs.
 *
 * - Before a backup, Budget wipes every deleted record that is not wiped
 *   yet, through the sweep of every start, in a turn of [snackbars]. If
 *   the database refuses it, no backup is made (spec, "A write fails").
 * - A backup is checked right after it is written: the file is read again
 *   to its last byte, as in Water.
 * - After a restore, the sweep runs, inside `BudgetBackupContent.restore`.
 * - A pending move of the file keys is finished here, in [keys], because
 *   Budget stores no files (spec, "As in Water, Tasks and Notes", files).
 *
 * [work] is where the keys are read and the wipe runs, off the main
 * thread: a hardware key can be slow. `Backups` reads and writes on a
 * thread of its own.
 */
class BudgetBackups(
    private val backups: Backups,
    private val crypto: ShkCrypto,
    private val repository: BudgetRepository,
    private val snackbars: BudgetSnackbars,
    private val clock: Clock,
    private val zone: () -> ZoneId,
    private val work: CoroutineContext,
) {
    private val keysLock = Mutex()

    /**
     * Call once when the app starts. It is `Backups.start()`: it deletes
     * what a restore left in the staging folder when the app stopped in the
     * middle of it. Budget's backups hold no files, so there is little.
     */
    fun start() = backups.start()

    /**
     * What Settings shows about the keys now, or null if they cannot be
     * read now. Before it answers, it finishes a pending move of the file
     * keys ([finishPendingFileKeyMove]). Budget calls it when it starts,
     * each time its screen starts, which is also the way back from a screen
     * of `core/security`, and before it goes on after the recovery key was
     * first needed.
     */
    suspend fun keys(): KeysNow? = withContext(work) {
        keysLock.withLock {
            try {
                finishPendingFileKeyMove()
                val status = crypto.status()
                val line = when {
                    status.setupIsUnfinished -> RecoveryKeyLine.UNFINISHED
                    status.hasDerivedKeys -> RecoveryKeyLine.SET_UP
                    else -> RecoveryKeyLine.NOT_SET_UP
                }
                KeysNow(line, appLockLine(status.hasScreenLock))
            } catch (_: BlobException) {
                // The keys cannot be read now. Settings keeps what it showed, and the next start of the screen asks again.
                null
            }
        }
    }

    /**
     * The row "App lock", from one read of the app lock. While the first
     * bytes of its key file cannot be read, the app lock may be on only if
     * the phone has a screen lock ([hasScreenLock]): then the gate of
     * `core/security` counts it as on, and its screen says that it needs
     * repair.
     */
    private fun appLockLine(hasScreenLock: Boolean): AppLockLine {
        val read = crypto.appLock.read()
        return when {
            read.state == AppLockState.ON -> AppLockLine.ON
            !read.isCertain && hasScreenLock -> AppLockLine.NEEDS_REPAIR
            else -> AppLockLine.OFF
        }
    }

    /**
     * Asks `fileKeyMoveIsPending()`. If it is, and the app has its keys
     * from a recovery key, it finishes the move at once
     * (docs/apps/water/spec.md, "Files", point 3, which Budget follows).
     * Without those keys the old keyset stays: `core/crypto` refuses to
     * delete it then.
     */
    private fun finishPendingFileKeyMove() {
        if (!crypto.setup.fileKeyMoveIsPending()) return
        if (!crypto.status().hasDerivedKeys) return
        // ONLY BECAUSE BUDGET STORES NO FILES (docs/apps/budget/spec.md, "As in Water, Tasks and Notes", files).
        //
        // Budget may finish a pending move at once only because no row of
        // Budget holds a wrapped file key. A later version of Budget
        // that stores files MUST TAKE THIS CALL OUT FIRST. It must seal every
        // file key again under the new `file-key`, as
        // docs/security/crypto-design.md says ("The file-key keyset without a
        // recovery key"), before it calls finishFileKeyMove(). Otherwise the
        // files sealed with the old key can never be opened again: they are
        // lost.
        // A damaged database that was put aside holds no such key either, so the old keys are not kept for one.
        crypto.setup.finishFileKeyMove(keepOld = false)
    }

    /** The name suggested for a new backup, such as `budget-2026-12-16.shkbackup`. The user may change it. */
    fun suggestedName(): String = BackupDocuments.fileName(BudgetServices.APP_NAME, clock.nowMillis(), zone())

    /**
     * Writes a backup into the document [to], and then reads it again and
     * checks everything a restore checks, so that a backup that cannot be
     * restored is found on the day it is made. First the deleted records
     * are wiped. [checking] runs between the writing and the check, so
     * the screen can say so. Returns how it ended.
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
     * Wipes every deleted record that is not wiped yet, as at every start,
     * in a turn of the snackbar, so no Undo is made or its write run
     * meanwhile. Settings shows, so no **Undo** is open. False if the
     * database refused the wipe: then no backup is made. A checkpoint that
     * could not finish does not stop it: what a backup holds is read from
     * the records, not from the files of the database.
     */
    private suspend fun wipedFirst(): Boolean = withContext(work) {
        try {
            snackbars.inTurn { openUndo -> repository.sweep(openUndo) }
            true
        } catch (_: SQLException) {
            false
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
            is CheckResult.Good ->
                if (export.isThe(checked.backup)) BackupStep.Written(entriesOf(checked.backup)) else BackupStep.WrittenNotChecked
            // Without its keys the app learned nothing about the file: the phone may have locked since it was written.
            is CheckResult.Refused ->
                if (checked.answer == BackupAnswer.NoKeysNow) BackupStep.WrittenNotChecked else BackupStep.WrittenNotUsable
        }
    } catch (_: UnreadableBackupException) {
        // Budget's own checks refuse what it wrote: it cannot be restored.
        BackupStep.WrittenNotUsable
    } catch (_: IOException) {
        // Not every storage app lets a file be read right after it was written.
        BackupStep.WrittenNotChecked
    }

    /**
     * Checks the document [picked] before a restore. A good one gives the
     * question, with what the backup says about itself. One that holds
     * something Budget cannot read is refused here already, before the
     * question.
     */
    suspend fun look(picked: Uri): BackupStep = try {
        when (val checked = backups.check(picked)) {
            is CheckResult.Good -> questionOf(checked.backup)
            is CheckResult.Refused -> BackupStep.Refused(refusalOf(checked.answer))
        }
    } catch (_: UnreadableBackupException) {
        BackupStep.Unreadable
    } catch (_: IOException) {
        BackupStep.NotRead
    }

    /**
     * Restores the document [picked], if it still holds the backup that
     * [question] showed. The sweep runs inside the restore: it is not cut
     * when the screen goes away. If the document now holds another backup,
     * nothing changes, and the answer is the question again, with what the
     * document holds now. If the database refuses the records, as on a full
     * disk, the transaction rolls back and the answer is that the phone has
     * not enough room.
     */
    suspend fun restore(picked: Uri, question: BackupStep.Question): BackupStep = withContext(NonCancellable) {
        try {
            when (val restored = backups.restore(picked, question.backup)) {
                is RestoreResult.Restored -> BackupStep.Restored
                is RestoreResult.Changed -> questionOf(restored.backup)
                is RestoreResult.Refused -> BackupStep.Refused(refusalOf(restored.answer))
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

    /** The question before a restore of [backup]: when it was made, in the phone's time zone now, and how many entries it holds. */
    private fun questionOf(backup: BackupSummary): BackupStep.Question =
        BackupStep.Question(LocalDateTime.ofInstant(Instant.ofEpochMilli(backup.madeAt), zone()), entriesOf(backup), backup)

    /** How many entries a backup holds, without the deleted ones. Categories, limits and settings are not entries. */
    private fun entriesOf(backup: BackupSummary): Long = backup.notDeleted[EntryEntity.TABLE] ?: 0L

    private fun refusalOf(answer: BackupAnswer): BackupRefusal = when (answer) {
        BackupAnswer.NotABackup -> BackupRefusal.NotABackup
        BackupAnswer.NewerVersion -> BackupRefusal.NewerVersion
        is BackupAnswer.OtherApp -> BackupRefusal.OtherApp(answer.appName)
        is BackupAnswer.OtherRecoveryKey -> BackupRefusal.OtherRecoveryKey(answer.keyId.toString())
        BackupAnswer.NoKeysNow -> BackupRefusal.NoKeys
        BackupAnswer.Damaged -> BackupRefusal.Damaged
    }
}
