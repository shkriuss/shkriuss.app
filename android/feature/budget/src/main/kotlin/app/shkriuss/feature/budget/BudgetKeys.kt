package app.shkriuss.feature.budget

import app.shkriuss.core.backup.BackupRunner
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import kotlin.coroutines.CoroutineContext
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

/**
 * What Settings shows about the keys of Budget. A pending move of the
 * file keys is finished here, through [backups], because Budget stores no
 * files (docs/apps/budget/spec.md, "As in Water, Tasks and Notes", files).
 *
 * [work] is where the keys are read, off the main thread: a hardware key
 * can be slow.
 */
class BudgetKeys(private val crypto: ShkCrypto, private val backups: BackupRunner, private val work: CoroutineContext) {
    private val lock = Mutex()

    /**
     * What Settings shows about the keys now, or null if they cannot be
     * read now. Before it answers, it finishes a pending move of the file
     * keys (`BackupRunner.finishPendingFileKeyMove`). Budget calls it when
     * it starts, each time its screen starts, which is also the way back
     * from a screen of `core/security`, and before it goes on after the
     * recovery key was first needed (Water's spec, "Files", point 3).
     */
    suspend fun now(): KeysNow? = withContext(work) {
        lock.withLock {
            try {
                backups.finishPendingFileKeyMove()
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
}
