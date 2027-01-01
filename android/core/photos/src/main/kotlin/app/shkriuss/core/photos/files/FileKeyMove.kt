package app.shkriuss.core.photos.files

import android.database.SQLException
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.UndoTurns
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The move of the file keys from the random `file-key` to the one from
 * the recovery key (docs/security/crypto-design.md, "The file-key keyset
 * without a recovery key"). An app runs it at every start, when it comes
 * back from a screen of `core/security`, when an Undo ends, pressed or
 * not, and when a form that can hold a new file closes.
 *
 * It loads the file keys only while [fileKeysUsable] is true: while the
 * app is on the screen and its gate is open. Otherwise it does not start,
 * or it stops before the next key, also one that waited for its turn or
 * for the database, and it goes on in [scope] once the app may use the
 * keys again (docs/security/crypto-design.md, "Keys in memory", point 5).
 *
 * For each file whose wrapped key is not sealed by the current key,
 * deleted ones that are not wiped too, it seals the key again, one record
 * per transaction, with `updatedAt` as it was. It leaves alone the
 * records of the Undo that is still open, asked for each record in the
 * turn of the Undo ([undoTurns]). Only when every such key is sealed
 * again, holding [fileKeys] so that no file is being made, the app holds
 * no new file, whose key is wrapped before its record exists, and the new
 * seals are flushed to storage, does it delete every thumbnail and call
 * `finishFileKeyMove()`. A key that cannot be sealed again keeps the move
 * pending: it never ends by itself.
 *
 * The rows of a damaged database that is put aside cannot be sealed
 * again. While [databaseFile] says that there may be one, the old keys are
 * kept for it (docs/security/crypto-design.md, "The keys of a damaged
 * database").
 *
 * Once a run has finished the move, it calls [moved] once: the records of
 * files wait for sync while the move is pending, and they may go now. A
 * run that sync asks for, after a new recovery key, pokes nothing ([run]).
 */
class FileKeyMove(
    private val records: FileRecords,
    private val crypto: ShkCrypto,
    private val fileKeys: Mutex,
    private val undoTurns: UndoTurns,
    private val work: CoroutineContext,
    private val fileKeysUsable: Flow<Boolean>,
    scope: CoroutineScope,
    private val databaseFile: DatabaseFile,
    private val moved: () -> Unit = {},
) {
    private val moving = Mutex()

    /** True while a move waits to go on, because the app could not use the file keys when it was to load them. */
    private val waits = MutableStateFlow(false)

    init {
        scope.launch(work) {
            // Each turn looks at the values as they are now, so a wait that a run sets while another holds [moving] is
            // never missed: a collector of both flows could see no change and never go on.
            while (true) {
                waits.first { it }
                fileKeysUsable.first { it }
                run()
            }
        }
    }

    /** Moves what it can. True if no move is pending after it. With [poke], the end of the move tells the Sync app. */
    suspend fun run(poke: Boolean = true): Boolean = withContext(work) {
        moving.withLock {
            finished = false
            waits.value = false
            try {
                move()
            } catch (_: BlobException) {
                false
            } catch (_: SQLException) {
                false
            } catch (_: IllegalStateException) {
                // finishFileKeyMove() refuses an app that has no keys from a recovery key yet.
                false
            } catch (_: IOException) {
                // A keyset file that cannot be read or written now, such as on a full disk: the move stays pending.
                false
            } finally {
                if (finished && poke) moved()
            }
        }
    }

    /** True once this run has finished the move. Only read and written while [moving] is held. */
    private var finished = false

    private suspend fun move(): Boolean {
        val setup = crypto.setup
        if (!setup.fileKeyMoveIsPending()) return true
        if (!mayLoadKeys()) return false
        if (!crypto.status().hasDerivedKeys) return false
        val files = crypto.files
        val needsNewSeal = { wrapped: ByteArray -> !files.isSealedByCurrentKey(wrapped) }
        var allSealed = true
        val toSeal = toSealAgain(needsNewSeal) ?: return false
        for (id in toSeal) {
            if (!mayLoadKeys()) return false
            try {
                // Asked again for each record, in the turn of the Undo: an Undo made meanwhile keeps its change numbers.
                val mayGoOn = undoTurns.inTurn { openUndo -> id in openUndo || records.sealAgain(id, ::mayLoadKeys, needsNewSeal, files::sealAgain) }
                if (!mayGoOn) return false
            } catch (_: BlobException) {
                // Damaged, or sealed by a key that is gone: the move stays pending.
                allSealed = false
            }
        }
        if (!allSealed) return false
        return fileKeys.withLock {
            // No file is being made now: each holds the lock from its key to its stream. A new file that an open form holds
            // has a key wrapped before its record exists: the move waits for the form to close, and runs again then.
            if (records.hasNewFiles()) return@withLock false
            val left = toSealAgain(needsNewSeal)
            // The new seals reach the storage before the old keys go: a power loss could otherwise bring the old seals back.
            if (left == null || left.isNotEmpty() || !records.flushWrites()) {
                false
            } else {
                // The thumbnails hold their keys themselves, and nothing seals those again: the app makes new ones.
                records.store.thumbnails.removeAllAnd {
                    // After this call the app can never open a key again that the old keyset sealed.
                    setup.finishFileKeyMove(keepOld = databaseFile.mayHaveSetAside())
                    finished = true
                    true
                }
            }
        }
    }

    /**
     * The files whose wrapped key [needsNewSeal] says must be sealed again,
     * deleted ones that are not wiped too. Null if the app may not load its
     * file keys any more: that is asked before each page of keys, and right
     * before [needsNewSeal] looks at each key.
     */
    private suspend fun toSealAgain(needsNewSeal: (ByteArray) -> Boolean): List<String>? {
        val found = ArrayList<String>()
        // A page of keys is looked at before the next is read, so only a few are in memory. Nothing is written meanwhile.
        var after = ""
        while (true) {
            if (!mayLoadKeys()) return null
            val page = records.fileKeysAfter(after, KEYS_AT_A_TIME)
            // Only an empty page is the end. A short one is not: a key that is missed here can never be opened once the old keys go.
            after = page.lastOrNull()?.id ?: return found
            for (file in page) {
                if (!mayLoadKeys()) return null
                if (needsNewSeal(file.wrappedKey)) found += file.id
            }
        }
    }

    /** True if the app may load the file keys now. If not, the move waits until it may. */
    private suspend fun mayLoadKeys(): Boolean {
        if (fileKeysUsable.first()) return true
        waits.value = true
        return false
    }

    private companion object {
        /** How many wrapped keys are read at a time. */
        const val KEYS_AT_A_TIME = 500
    }
}
