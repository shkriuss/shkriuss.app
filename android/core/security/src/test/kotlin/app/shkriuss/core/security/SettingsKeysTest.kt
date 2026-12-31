package app.shkriuss.core.security

import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What Settings says about the keys ([SettingsKeys], through
 * [KeysViewModel]), with real cryptography on the stand-in for the
 * Keystore: each state of the recovery key and of the app lock, the move of
 * the file keys that goes first, and keys that cannot be read, in an app of
 * each kind ([UnreadKeys]).
 */
@RunWith(RobolectricTestRunner::class)
class SettingsKeysTest {
    @get:Rule
    val temporary = TemporaryFolder()

    /** An app whose Settings do [unread] while its keys cannot be read. Everything runs at once, on the test's thread. */
    private inner class Settings(unread: UnreadKeys) {
        val folder = File(temporary.newFolder(), "shk-keys")
        val phone: SoftwareKeysApp = softwareApp(folder)
        val crypto get() = phone.crypto

        /** What the app does with a pending move of its file keys. */
        var moveFileKeys: suspend () -> Unit = {}

        private val keys = SettingsKeys(crypto, inline, unread) { moveFileKeys() }
        val model = KeysViewModel(keys, inline)

        /** The rows as they show now. */
        val rows: KeysNow? get() = model.state.value

        /** The rows after the app's screen started once more. */
        fun rowsAfterRefresh(): KeysNow? {
            model.refresh()
            return rows
        }

        suspend fun now(): KeysNow? = keys.now()

        fun giveKeys(): RecoveryKey = crypto.setup.createRecoveryKey().also { crypto.setup.storeDerivedKeys(it) }

        fun turnOnTheAppLock(key: RecoveryKey) = crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()

        fun file(name: String) = File(folder, name)
    }

    /** Runs [test] in an app of each kind. */
    private fun inEachApp(test: Settings.(UnreadKeys) -> Unit) = UnreadKeys.entries.forEach { Settings(it).test(it) }

    // What the rows say.

    @Test
    fun nothingShowsBeforeTheFirstRead() = inEachApp { assertNull(rows) }

    @Test
    fun theRowsFollowTheRecoveryKey() = inEachApp { kind ->
        assertEquals("$kind", KeysNow(RecoveryKeyLine.NOT_SET_UP, AppLockLine.OFF), rowsAfterRefresh())

        giveKeys()
        assertEquals("$kind", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), rowsAfterRefresh())

        // As after a setup that stopped just before its last file.
        assertTrue(file("record").delete())
        assertEquals("$kind", KeysNow(RecoveryKeyLine.UNFINISHED, AppLockLine.OFF), rowsAfterRefresh())
    }

    /** Storage fails a read of `record`. While Android says that the file is there, the app has its keys. */
    @Test
    fun aRecoveryKeyWhoseFileCannotBeReadIsStillSetUp() = inEachApp { kind ->
        giveKeys()
        phone.keysetReadFails = { name -> name == "record" }

        assertEquals("$kind", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), rowsAfterRefresh())
    }

    @Test
    fun theRowsFollowTheAppLock() = inEachApp { kind ->
        val key = giveKeys()
        assertEquals("$kind", AppLockLine.OFF, rowsAfterRefresh()?.appLock)

        turnOnTheAppLock(key)
        assertEquals("$kind", AppLockLine.ON, rowsAfterRefresh()?.appLock)
        assertFalse("reading the keys never locks the app", crypto.appLock.isLocked())

        crypto.appLock.lock()
        assertEquals("$kind", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.ON), rowsAfterRefresh())
        assertTrue("and never unlocks it", crypto.appLock.isLocked())
    }

    /** The user removes the phone's screen lock, and Android deletes the key of the app lock. */
    @Test
    fun afterAResetTheAppLockIsOff() = inEachApp { kind ->
        turnOnTheAppLock(giveKeys())
        crypto.appLock.lock()
        phone.screenLock = false

        val now = rowsAfterRefresh()

        assertEquals(AppLockState.RESET, crypto.appLock.state())
        assertEquals("$kind", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), now)
    }

    @Test
    fun whileNobodyCanTellWhetherTheAppLockIsOnItNeedsRepair() = inEachApp { kind ->
        turnOnTheAppLock(giveKeys())
        cut(file("file-key"))
        assertEquals("$kind", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.NEEDS_REPAIR), rowsAfterRefresh())

        // Without a screen lock the app lock cannot be on, and the gate does not count it as on either.
        phone.screenLock = false
        assertEquals("$kind", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), rowsAfterRefresh())
    }

    // Keys that cannot be read now.

    @Test
    fun anAppThatKeepsWhatShowedLeavesBothRowsAlone() = Settings(UnreadKeys.KEEP_WHAT_SHOWED).run {
        val key = giveKeys()
        val whole = file("record").readBytes()
        hideStorageUnder(file("record"))
        assertNull("nothing to show yet", rowsAfterRefresh())

        showStorageUnder("record", whole)
        assertEquals(KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), rowsAfterRefresh())

        turnOnTheAppLock(key)
        hideStorageUnder(file("record"))
        assertEquals("the app lock is not read either", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), rowsAfterRefresh())

        showStorageUnder("record", whole)
        assertEquals("the next read shows both", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.ON), rowsAfterRefresh())
    }

    @Test
    fun anAppThatSaysSoReadsTheAppLockAllTheSame() = Settings(UnreadKeys.SAY_SO).run {
        val key = giveKeys()
        val whole = file("record").readBytes()
        hideStorageUnder(file("record"))
        assertEquals(KeysNow(RecoveryKeyLine.NOT_READ, AppLockLine.OFF), rowsAfterRefresh())
        assertEquals("a second read that fails too", KeysNow(RecoveryKeyLine.NOT_READ, AppLockLine.OFF), rowsAfterRefresh())

        showStorageUnder("record", whole)
        assertEquals(KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), rowsAfterRefresh())

        turnOnTheAppLock(key)
        hideStorageUnder(file("record"))
        assertEquals("the recovery key keeps what it said", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.ON), rowsAfterRefresh())
    }

    /** What a row keeps is what it said last, not what it said first. */
    @Test
    fun theRowKeepsWhatItSaidLast() = Settings(UnreadKeys.SAY_SO).run {
        assertEquals(RecoveryKeyLine.NOT_SET_UP, rowsAfterRefresh()?.recoveryKey)
        giveKeys()
        assertTrue(file("record").delete())
        assertEquals(RecoveryKeyLine.UNFINISHED, rowsAfterRefresh()?.recoveryKey)

        file("record").writeBytes(ByteArray(1))
        hideStorageUnder(file("record"))

        assertEquals(RecoveryKeyLine.UNFINISHED, rowsAfterRefresh()?.recoveryKey)
    }

    private fun Settings.showStorageUnder(name: String, bytes: ByteArray) {
        assertTrue(file(name).delete())
        file(name).writeBytes(bytes)
    }

    // The move of the file keys.

    /** The rows show the keys as they are after the move, and each read lets it go on. */
    @Test
    fun theMoveOfTheFileKeysGoesFirstAtEachRead() = inEachApp { kind ->
        var moves = 0
        moveFileKeys = { if (moves++ == 0) giveKeys() }

        assertEquals("$kind", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), rowsAfterRefresh())
        assertEquals(1, moves)

        rowsAfterRefresh()
        assertEquals(2, moves)
    }

    /**
     * A move that cannot end now, because a key file cannot be read, says
     * nothing about the recovery key. An app that keeps what showed waits
     * with both rows, and one that says so shows what it can read.
     */
    @Test
    fun aMoveThatCannotReadItsKeysStopsNothing() = inEachApp { kind ->
        // Only core/crypto can make its failure, so it comes from the keys of a second app.
        val broken = Settings(UnreadKeys.KEEP_WHAT_SHOWED).apply {
            giveKeys()
            hideStorageUnder(file("record"))
        }
        assertEquals(RecoveryKeyLine.NOT_SET_UP, rowsAfterRefresh()?.recoveryKey)
        giveKeys()
        moveFileKeys = { broken.crypto.status() }

        val meanwhile = when (kind) {
            UnreadKeys.KEEP_WHAT_SHOWED -> RecoveryKeyLine.NOT_SET_UP
            UnreadKeys.SAY_SO -> RecoveryKeyLine.SET_UP
        }
        assertEquals("$kind", KeysNow(meanwhile, AppLockLine.OFF), rowsAfterRefresh())

        moveFileKeys = {}
        assertEquals("$kind: the next read shows them", KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), rowsAfterRefresh())
    }

    /** `BackupViewModel` opens the next screen when [KeysViewModel.read] returns, and no backup is made while a move is pending. */
    @Test
    fun aReadReturnsOnlyOnceTheMoveIsDoneAndNoOtherReadBeginsMeanwhile() = inEachApp { kind ->
        val end = CompletableDeferred<Unit>()
        var moves = 0
        var returned = false
        moveFileKeys = {
            moves++
            end.await()
        }

        CoroutineScope(inline).launch {
            model.read()
            returned = true
        }
        model.refresh()
        assertFalse("$kind", returned)
        assertEquals("$kind: the second read waits", 1, moves)
        assertNull(rows)

        end.complete(Unit)
        assertTrue("$kind", returned)
        assertEquals(2, moves)
        assertEquals(KeysNow(RecoveryKeyLine.NOT_SET_UP, AppLockLine.OFF), rows)
    }
}
