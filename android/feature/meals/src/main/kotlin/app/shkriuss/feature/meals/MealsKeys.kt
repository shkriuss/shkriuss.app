package app.shkriuss.feature.meals

import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.photos.files.FileKeyMove
import kotlin.coroutines.CoroutineContext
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

/**
 * What Settings shows about the keys of Meals. Whenever they are read, a
 * pending move of the file keys goes on first, through [keyMove]. Meals
 * stores photos, so only [FileKeyMove] ends that move, once every photo
 * key is sealed again (docs/apps/meals/spec.md, "Before the recovery key:
 * the file key move").
 *
 * [work] is where the keys are read, off the main thread: a hardware key
 * can be slow.
 */
class MealsKeys(private val crypto: ShkCrypto, private val keyMove: FileKeyMove, private val work: CoroutineContext) {
    private val lock = Mutex()

    /**
     * What Settings shows about the keys now. Before it answers, the move
     * of the file keys goes on, if one is pending. Meals calls it each time
     * its screen starts, which is also the way back from a screen of
     * `core/security`, and before it goes on after the recovery key was
     * first needed.
     */
    suspend fun now(): KeysNow = withContext(work) {
        lock.withLock {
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
}
