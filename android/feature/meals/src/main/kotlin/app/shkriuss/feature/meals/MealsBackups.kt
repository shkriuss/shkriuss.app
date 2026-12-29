package app.shkriuss.feature.meals

import android.database.SQLException
import android.net.Uri
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupDocuments
import app.shkriuss.core.backup.BackupProgress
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
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.feature.meals.data.MealEntity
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where the recovery key of the app stands (docs/apps/water/spec.md, "What Settings shows before it", as Meals' spec says). */
enum class RecoveryKeyLine {
    /** The app has no recovery key. Settings says "Not set up". */
    NOT_SET_UP,

    /** A setup stopped half way. Settings says "Setup not finished". */
    UNFINISHED,

    /** The app has its keys from a recovery key. Settings says "Set up". */
    SET_UP,
}

/** What the row "App lock" of Settings says ("Settings screen" of docs/apps/water/spec.md, which Meals follows). */
enum class AppLockLine {
    /** The app lock is off, also after a reset. Settings says "Off". */
    OFF,

    /** The app lock is on. Settings says "On". */
    ON,

    /**
     * Meals cannot read whether the app lock is on, and the phone has a
     * screen lock, so it may be on. Settings says "Needs repair", as the
     * app lock screen of `core/security` does.
     */
    NEEDS_REPAIR,
}

/**
 * What Settings shows about the keys: the recovery key, or null while the
 * file that says it cannot be read, and the app lock.
 */
data class KeysNow(val recoveryKey: RecoveryKeyLine?, val appLock: AppLockLine)

/** Why Meals does not take a file, as docs/user/backup.md names it ("If the app does not take a file"). */
sealed interface BackupRefusal {
    /** The file is something else, for example a photo. */
    data object NotABackup : BackupRefusal

    /** A newer version of Meals made it. */
    data object NewerVersion : BackupRefusal

    /** It is a backup of the app [name]. */
    data class OtherApp(val name: String) : BackupRefusal

    /** It was made with other recovery words. [shortName] is the short name of the key it needs. */
    data class OtherRecoveryKey(val shortName: String) : BackupRefusal

    /** Meals has no keys from a recovery key, or cannot use them now. */
    data object NoKeys : BackupRefusal

    /** The file is cut short or was changed. */
    data object Damaged : BackupRefusal
}

/**
 * Where a backup or a restore stands, or how it ended
 * (docs/apps/water/spec.md, "Backup and restore screens", as
 * docs/apps/meals/spec.md, "As in Water, Tasks and Notes", says, with the
 * progress of docs/apps/notes/spec.md, "Writing"). Each is one dialog. No
 * step holds a name, a note or a photo.
 */
sealed interface BackupStep {
    /** "Checking your photos", before a backup is written, at [percent] of their bytes, or with the circle while it is not known (null). */
    data class CheckingPhotos(val percent: Int? = null) : BackupStep

    /** "Writing the backup", at [percent] of the photos, or with the circle while it is not known (null). */
    data class Writing(val percent: Int? = null) : BackupStep

    /** "Checking the backup": the file just written, or the file picked for a restore, at [percent] of it, or with the circle. */
    data class Checking(val percent: Int? = null) : BackupStep

    /** "Restoring the backup", at [percent] of the file read, or with the circle. */
    data class Restoring(val percent: Int? = null) : BackupStep

    /**
     * The backup is written, and the file was read again and is whole. It
     * holds [meals] meals that are not deleted and [photos] photos.
     * [leftOut] photos are missing or damaged on this phone, or cannot be
     * read, and are not in it.
     */
    data class Written(val meals: Long, val photos: Long, val leftOut: Long) : BackupStep

    /** The file was written, but it does not pass the check. It must not be relied on. */
    data object WrittenNotUsable : BackupStep

    /**
     * The backup is written, but it was not checked: the file could not be
     * read again, the keys could not be used, as once the phone is locked,
     * or what was read is not the backup just written, such as an older
     * copy that a storage app handed back. [leftOut] photos are missing or
     * damaged on this phone, or cannot be read, and are not in it.
     */
    data class WrittenNotChecked(val leftOut: Long) : BackupStep

    /** Writing the file failed, for example because the storage is full. */
    data object NotWritten : BackupStep

    /** No backup was made: Meals could not finish wiping what was deleted first (spec, "Backup contents", point 1). */
    data object NotWiped : BackupStep

    /** No backup was made: Meals cannot use its keys now. */
    data object NoKeys : BackupStep

    /** No backup was made: some photo keys are still sealed by the key Meals had before its recovery key, and cannot move now. */
    data object PhotosStillMoving : BackupStep

    /**
     * "Restore this backup?" The file passed the check. It was made at
     * [madeAt], local time, and holds [meals] meals and [photos] photos.
     * [backup] is what the check read: **Restore** takes only that backup.
     */
    data class Question(val madeAt: LocalDateTime, val meals: Long, val photos: Long, val backup: BackupSummary) : BackupStep

    /** "Backup restored". */
    data object Restored : BackupStep

    /**
     * "Backup restored", but some photos could not be moved in: they show
     * "Not on this phone", and restoring the same backup again brings
     * them. The meals and the records of the photos are restored.
     */
    data object RestoredPhotosLeft : BackupStep

    /** The file is not taken, for [reason]. Nothing in Meals changed. */
    data class Refused(val reason: BackupRefusal) : BackupStep

    /** Reading the file failed. Nothing in Meals changed. */
    data object NotRead : BackupStep

    /** The backup could not be put aside on the phone, for example because there is no room. Nothing in Meals changed. */
    data object NoRoom : BackupStep

    /** The backup holds something this version of Meals cannot read. Nothing in Meals changed. */
    data object Unreadable : BackupStep
}

/** True while a backup, its check or a restore runs: its dialog has no button, and the screen stays on. */
val BackupStep.isWorking: Boolean
    get() = this is BackupStep.CheckingPhotos || this is BackupStep.Writing || this is BackupStep.Checking || this is BackupStep.Restoring

/**
 * Backup and restore of Meals, on `Backups` of `core/backup`, as in Notes
 * (docs/apps/meals/spec.md, "Backup contents"), and what Settings shows
 * about the keys. `BackupViewModel` turns what it gives into dialogs.
 *
 * - Before a backup, Meals wipes every deleted record that is not wiped
 *   yet, through the sweep of every start. If that fails, no backup is
 *   made (spec, "Backup contents", point 1).
 * - The move of the file keys runs whenever the keys are read ([keys]),
 *   and before a backup. Meals never finishes a pending move at once: only
 *   [FileKeyMove] ends it, once every photo key is sealed again (spec,
 *   "Before the recovery key: the file key move").
 * - Then, before the document is opened, every photo on the phone is read
 *   to its end and checked ([FilesLook]): an older backup in the document
 *   is whole until then.
 * - A backup is checked right after it is written: the file is read again
 *   to its last byte, as in Water.
 * - Each of the four shows how far it has come: its step is told again
 *   each time the whole percent changes ([BackupProgress]).
 * - After a restore, the sweep runs, inside `MealsBackupContent.restore`.
 *
 * [work] is where the keys are read, off the main thread: a hardware key
 * can be slow. `Backups` reads and writes on a thread of its own.
 */
class MealsBackups(
    private val backups: Backups,
    private val crypto: ShkCrypto,
    private val repository: MealsRepository,
    private val turns: UndoTurns,
    private val camera: PhotoCamera,
    private val keyMove: FileKeyMove,
    private val look: FilesLook,
    private val clock: Clock,
    private val zone: () -> ZoneId,
    private val work: CoroutineContext,
) {
    private val keysLock = Mutex()

    /** The deletion of what a stopped restore left in the staging folder, once [start] began it. A restore waits for it. */
    @Volatile
    private var clearing: Job? = null

    /**
     * Call once when the app starts. In [scope], off the main thread, it
     * runs `Backups.start()`: it deletes what a restore left in the staging
     * folder when the app stopped in the middle of it. That can be the
     * streams of thousands of photos, so the first screen does not wait for
     * it. A restore waits until it is done, so it never deletes what a new
     * restore puts aside.
     */
    fun start(scope: CoroutineScope) {
        clearing = scope.launch(work) { backups.start() }
    }

    /**
     * What Settings shows about the keys now. Before it answers, the move
     * of the file keys goes on, if one is pending. Meals calls it each time
     * its screen starts, which is also the way back from a screen of
     * `core/security`, and before it goes on after the recovery key was
     * first needed.
     */
    suspend fun keys(): KeysNow = withContext(work) {
        keysLock.withLock {
            keyMove.run()
            KeysNow(recoveryKeyLine(), appLockLine())
        }
    }

    /** The row "Recovery key", or null while Android cannot say whether the key file is there that shows that Meals has its keys. */
    private fun recoveryKeyLine(): RecoveryKeyLine? = try {
        val status = crypto.status()
        when {
            status.setupIsUnfinished -> RecoveryKeyLine.UNFINISHED
            status.hasDerivedKeys -> RecoveryKeyLine.SET_UP
            else -> RecoveryKeyLine.NOT_SET_UP
        }
    } catch (_: BlobException) {
        null
    }

    /**
     * The row "App lock", from one read of the app lock. While the first
     * bytes of its key file cannot be read, the app lock may be on only if
     * the phone has a screen lock: then the gate of `core/security` counts
     * it as on, and its screen says that it needs repair.
     */
    private fun appLockLine(): AppLockLine {
        val read = crypto.appLock.read()
        return when {
            read.state == AppLockState.ON -> AppLockLine.ON
            !read.isCertain && crypto.hasScreenLock() -> AppLockLine.NEEDS_REPAIR
            else -> AppLockLine.OFF
        }
    }

    /** The name suggested for a new backup, such as `meals-2026-12-19.shkbackup`. The user may change it. */
    fun suggestedName(): String = BackupDocuments.fileName(MealsServices.APP_NAME, clock.nowMillis(), zone())

    /**
     * Writes a backup into the document [to], and then reads it again and
     * checks everything a restore checks, so that a backup that cannot be
     * restored is found on the day it is made. First the deleted records
     * are wiped, the move of the file keys goes on, and every photo is
     * looked at, which waits while Meals is locked or not on the screen.
     * [show] gets the steps on the way, "Checking your photos", "Writing
     * the backup" and "Checking the backup", with their percent. Returns
     * how it ended.
     */
    suspend fun write(to: Uri, show: (BackupStep) -> Unit): BackupStep {
        if (!wipedFirst()) return BackupStep.NotWiped
        keyMove.run()
        try {
            // Without its keys no backup is made, and no photo is read for nothing: the export below says why.
            if (withContext(work) { crypto.backups.mayMakeBackup() }) {
                look.run { done, total -> show(BackupStep.CheckingPhotos(percentOf(BackupProgress(done, total)))) }
            }
        } catch (_: SQLException) {
            return BackupStep.NotWritten
        }
        show(BackupStep.Writing())
        val export = try {
            when (val result = backups.export(to) { show(BackupStep.Writing(percentOf(it))) }) {
                is ExportResult.Written -> result
                ExportResult.NotReady -> return if (fileKeysStillMove()) BackupStep.PhotosStillMoving else BackupStep.NoKeys
                ExportResult.NoKeysNow -> return BackupStep.NoKeys
            }
        } catch (_: NotWipedException) {
            return BackupStep.NotWiped
        } catch (_: IOException) {
            return BackupStep.NotWritten
        }
        show(BackupStep.Checking())
        return checkWritten(to, export, show)
    }

    /**
     * Wipes every deleted record that is not wiped yet, removes the
     * streams no record needs and checkpoints the write-ahead file, as at
     * every start, and removes the capture files that were left. False if any
     * of it could not be done now: then no backup is made (spec, "A write
     * fails").
     */
    private suspend fun wipedFirst(): Boolean = withContext(work) {
        try {
            val swept = repository.sweep(turns)
            camera.removeLeftCaptures() && swept
        } catch (_: SQLException) {
            false
        }
    }

    /** True if some photo keys are still sealed by the key Meals had before its recovery key. */
    private suspend fun fileKeysStillMove(): Boolean = withContext(work) {
        try {
            crypto.setup.fileKeyMoveIsPending()
        } catch (_: Exception) {
            // The keys cannot be read now: they cannot be used now either.
            false
        }
    }

    /**
     * Reads the document [written] again, right after [export] wrote it.
     * What is read must be that backup: when it was made, to the
     * millisecond, and the same counts. A storage app that hands back an
     * older copy of the document has not let the new one be checked.
     */
    private suspend fun checkWritten(written: Uri, export: ExportResult.Written, show: (BackupStep) -> Unit): BackupStep = try {
        when (val checked = backups.check(written) { show(BackupStep.Checking(percentOf(it))) }) {
            is CheckResult.Good -> if (export.isThe(checked.backup)) {
                BackupStep.Written(mealsOf(checked.backup), checked.backup.files, export.filesLeftOut)
            } else {
                BackupStep.WrittenNotChecked(export.filesLeftOut)
            }
            // Without its keys the app learned nothing about the file: the phone may have locked since it was written.
            is CheckResult.Refused ->
                if (checked.answer == BackupAnswer.NoKeysNow) BackupStep.WrittenNotChecked(export.filesLeftOut) else BackupStep.WrittenNotUsable
        }
    } catch (_: UnreadableBackupException) {
        // Meals' own checks refuse what it wrote: it cannot be restored.
        BackupStep.WrittenNotUsable
    } catch (_: IOException) {
        // Not every storage app lets a file be read right after it was written.
        BackupStep.WrittenNotChecked(export.filesLeftOut)
    }

    /**
     * Checks the document [picked] before a restore, with [show] told
     * "Checking the backup" and its percent. A good one gives the question,
     * with what the backup says about itself. One that holds something
     * Meals cannot read is refused here already, before the question.
     */
    suspend fun look(picked: Uri, show: (BackupStep) -> Unit): BackupStep = try {
        when (val checked = backups.check(picked) { show(BackupStep.Checking(percentOf(it))) }) {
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
     * [question] showed, with [show] told "Restoring the backup" and its
     * percent. The streams move in and the sweep runs inside the restore:
     * it is not cut when the screen goes away. If the document now holds
     * another backup, nothing changes, and the answer is the question
     * again, with what the document holds now. If the database refuses
     * the records, as on a full disk, the transaction rolls back and the
     * answer is that the phone has not enough room.
     */
    suspend fun restore(picked: Uri, question: BackupStep.Question, show: (BackupStep) -> Unit): BackupStep =
        withContext(NonCancellable) {
            clearing?.join()
            try {
                when (val restored = backups.restore(picked, question.backup) { show(BackupStep.Restoring(percentOf(it))) }) {
                    is RestoreResult.Restored -> BackupStep.Restored
                    is RestoreResult.Changed -> questionOf(restored.backup)
                    is RestoreResult.Refused -> BackupStep.Refused(refusalOf(restored.answer))
                }
            } catch (_: PhotosNotMovedInException) {
                BackupStep.RestoredPhotosLeft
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

    /** The question before a restore of [backup]: when it was made, in the phone's time zone now, and what it holds. */
    private fun questionOf(backup: BackupSummary): BackupStep.Question = BackupStep.Question(
        LocalDateTime.ofInstant(Instant.ofEpochMilli(backup.madeAt), zone()),
        mealsOf(backup),
        backup.files,
        backup,
    )

    /** How many meals a backup holds, without the deleted ones. */
    private fun mealsOf(backup: BackupSummary): Long = backup.notDeleted[MealEntity.TABLE] ?: 0L

    private fun refusalOf(answer: BackupAnswer): BackupRefusal = when (answer) {
        BackupAnswer.NotABackup -> BackupRefusal.NotABackup
        BackupAnswer.NewerVersion -> BackupRefusal.NewerVersion
        is BackupAnswer.OtherApp -> BackupRefusal.OtherApp(answer.appName)
        is BackupAnswer.OtherRecoveryKey -> BackupRefusal.OtherRecoveryKey(answer.keyId.toString())
        BackupAnswer.NoKeysNow -> BackupRefusal.NoKeys
        BackupAnswer.Damaged -> BackupRefusal.Damaged
    }

    private companion object {
        /** The whole percent of [progress], rounded down so that 100 means done, or null while its total is not known. */
        fun percentOf(progress: BackupProgress): Int? = progress.fraction?.let { floor(it * PERCENT).toInt() }

        const val PERCENT = 100.0
    }
}
