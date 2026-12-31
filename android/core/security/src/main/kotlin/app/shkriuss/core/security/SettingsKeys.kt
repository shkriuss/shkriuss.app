package app.shkriuss.core.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where the recovery key of the app stands, as its Settings say it (docs/apps/water/spec.md, "What Settings shows before it"). */
enum class RecoveryKeyLine {
    /** The app has no recovery key. Settings says "Not set up". */
    NOT_SET_UP,

    /** A setup stopped half way. Settings says "Setup not finished". */
    UNFINISHED,

    /** The app has its keys from a recovery key. Settings says "Set up". */
    SET_UP,

    /**
     * The app cannot read it now, and has not read it before. Settings says
     * "Could not be read now". Only in an app that chose [UnreadKeys.SAY_SO].
     */
    NOT_READ,
}

/** What the row "App lock" of Settings says (docs/apps/water/spec.md, "Settings screen"). */
enum class AppLockLine {
    /** The app lock is off, also after a reset. Settings says "Off". */
    OFF,

    /** The app lock is on. Settings says "On". */
    ON,

    /**
     * The app cannot read whether its app lock is on, and the phone has a
     * screen lock, so it may be on. Settings says "Needs repair", as the
     * app lock screen does.
     */
    NEEDS_REPAIR,
}

/** What Settings shows about the keys: the recovery key, and the app lock. */
data class KeysNow(val recoveryKey: RecoveryKeyLine, val appLock: AppLockLine)

/**
 * What Settings does while the app cannot read its keys, such as on broken
 * storage. The app names one, because the released apps differ.
 */
enum class UnreadKeys {
    /**
     * Both rows keep what they showed. Until the keys were read once, there
     * is nothing to show: the sections "Backup", "Sync" and "Security" are
     * left out.
     */
    KEEP_WHAT_SHOWED,

    /**
     * The row "Recovery key" keeps what it showed, or says "Could not be
     * read now" if it showed nothing yet. A tap opens the screen that says
     * what to do. Everything else shows, and the row "App lock" is read all
     * the same.
     */
    SAY_SO,
}

/**
 * What an app's Settings show about its keys: the rows "Recovery key" and
 * "App lock" ([SecuritySectionContent]), and the note at the top of
 * "Backup". An app has one. Its screens read it through [KeysViewModel].
 *
 * [moveFileKeys] ends a pending move of the file keys, or goes on with it
 * (docs/security/crypto-design.md, "The file-key keyset without a recovery
 * key"). There is no default, because a wrong end deletes the key that the
 * app's files need, and they are lost:
 *
 * - An app that stores no files gives
 *   `BackupRunner.finishPendingFileKeyMove` of `core/backup`. It ends the
 *   move at once, and does nothing in an app that says it stores files.
 * - An app that stores files gives its own move, such as `FileKeyMove` of
 *   `core/photos`. Only that one knows when every file key is sealed again.
 *
 * If it throws [BlobException], because a key file cannot be read, the move
 * waits for the next read. An app that keeps what showed counts its keys as
 * not read then; one that says so reads the recovery key all the same
 * ([unread]).
 *
 * [work] is where the keys are read, off the main thread: a hardware key
 * can be slow.
 */
class SettingsKeys(
    private val crypto: ShkCrypto,
    private val work: CoroutineContext,
    private val unread: UnreadKeys,
    private val moveFileKeys: suspend () -> Unit,
) {
    private val lock = Mutex()

    /**
     * What Settings shows about the keys now, or null if they cannot be
     * read now and the app chose [UnreadKeys.KEEP_WHAT_SHOWED]. A pending
     * move of the file keys goes first. An app calls it each time its
     * screen starts, which is also the way back from a screen of this
     * module, and before it goes on after the recovery key was first
     * needed: while a move is pending, no backup is made. An app that stores
     * no files calls it when it starts too.
     */
    suspend fun now(): KeysNow? = withContext(work) {
        lock.withLock {
            val recoveryKey = try {
                letFileKeysMove()
                recoveryKeyLine()
            } catch (_: BlobException) {
                // The next start of the screen asks again.
                when (unread) {
                    UnreadKeys.KEEP_WHAT_SHOWED -> return@withLock null
                    UnreadKeys.SAY_SO -> RecoveryKeyLine.NOT_READ
                }
            }
            KeysNow(recoveryKey, appLockLine())
        }
    }

    /**
     * Runs [moveFileKeys]. With [UnreadKeys.SAY_SO], a move that cannot go
     * on now says nothing about the recovery key: its row is read all the
     * same, as in an app whose own move catches the failure itself.
     */
    private suspend fun letFileKeysMove() {
        try {
            moveFileKeys()
        } catch (e: BlobException) {
            if (unread == UnreadKeys.KEEP_WHAT_SHOWED) throw e
        }
    }

    /** The row "Recovery key". Throws [BlobException] while Android cannot say whether the key file is there that shows that the app has its keys. */
    private fun recoveryKeyLine(): RecoveryKeyLine {
        val status = crypto.status()
        return when {
            status.setupIsUnfinished -> RecoveryKeyLine.UNFINISHED
            status.hasDerivedKeys -> RecoveryKeyLine.SET_UP
            else -> RecoveryKeyLine.NOT_SET_UP
        }
    }

    /**
     * The row "App lock", from one read of the app lock. While the first
     * bytes of its key file cannot be read, the app lock may be on only if
     * the phone has a screen lock ([appLockMayBeOnUnseen]): then
     * [AppLockGate] counts it as on, and its screen says that it needs
     * repair.
     */
    private fun appLockLine(): AppLockLine {
        val read = crypto.appLock.read()
        return when {
            read.state == AppLockState.ON -> AppLockLine.ON
            crypto.appLockMayBeOnUnseen(read) -> AppLockLine.NEEDS_REPAIR
            else -> AppLockLine.OFF
        }
    }
}

/**
 * The ViewModel of what Settings shows about the keys, the same in every
 * app: [SecuritySectionContent], and the note at the top of "Backup".
 *
 * The app's screen calls [refresh] each time it starts, which is also the
 * way back from a screen of this module: the keys may have changed there,
 * and a pending move of the file keys ends or goes on.
 */
class KeysViewModel(
    private val keys: SettingsKeys,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val shown = MutableStateFlow<KeysNow?>(null)

    /** The keys as they were read last. Null until they were read for the first time: "Backup" and "Security" show nothing until then. */
    val state: StateFlow<KeysNow?> = shown.asStateFlow()

    /** Reads the keys again. */
    fun refresh() {
        viewModelScope.launch(work) { read() }
    }

    /**
     * Reads the keys again, and returns once that is done. A pending move
     * of the file keys ends or goes on first. `BackupViewModel` of
     * `core/backup` calls it before it goes on after the recovery key was
     * first needed. What cannot be read now keeps what it showed
     * ([UnreadKeys]).
     */
    suspend fun read() {
        val now = keys.now() ?: return
        shown.update { before ->
            if (now.recoveryKey == RecoveryKeyLine.NOT_READ && before != null) now.copy(recoveryKey = before.recoveryKey) else now
        }
    }
}
