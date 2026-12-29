package app.shkriuss.core.crypto

import app.shkriuss.core.crypto.fixtures.SoftwareHardwareKeys
import java.io.File
import java.nio.file.Files
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The optional app lock, as far as keys go ("The app lock" in
 * crypto-design.md), with the software stand-in for the hardware keys.
 * Calling `finish()` stands for a prompt that succeeded, `cancel()` for
 * one that was cancelled.
 */
@RunWith(RobolectricTestRunner::class)
class AppLockTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val recoveryKey = TestKeys.vectorRecoveryKey()
    private val recordId = "00112233-4455-4677-8899-aabbccddeeff"
    private val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
    private val lockKey = HardwareKeyRef(HardwareKeyKind.LOCK, 1)

    /** An app with keys from a recovery key, one record and one file. */
    private class Fixture(val app: TestApp, val record: ByteArray, val file: ByteArray, val wrapped: ByteArray)

    private fun appWithKeys(hardware: SoftwareHardwareKeys = SoftwareHardwareKeys()): Fixture {
        val app = TestApp(temporary.newFolder(), hardware)
        val crypto = app.open()
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
        val key = crypto.files.newFileKey()
        return Fixture(
            app,
            record = crypto.records.seal(recordId, "a record".toByteArray()),
            file = TestKeys.encryptFile(key, fileId, "a file".toByteArray()),
            wrapped = crypto.files.wrap(fileId, key),
        )
    }

    private fun assertRecordsWork(crypto: ShkCrypto, fixture: Fixture) {
        assertEquals("a record", String(crypto.records.open(recordId, fixture.record)))
        assertNotNull(crypto.records.seal(recordId, ByteArray(1)))
    }

    private fun assertFilesOpen(crypto: ShkCrypto, fixture: Fixture) {
        val key = crypto.files.unwrap(fileId, fixture.wrapped)
        assertArrayEquals("a file".toByteArray(), TestKeys.decryptFile(key, fileId, fixture.file))
    }

    private fun assertFilesAreClosed(crypto: ShkCrypto, fixture: Fixture) {
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.files.unwrap(fileId, fixture.wrapped) })
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.files.wrap(fileId, crypto.files.newFileKey()) })
    }

    @Test
    fun theAppLockCanBeTurnedOnOnlyWithAScreenLockAndKeysFromARecoveryKey() {
        assertTrue(appWithKeys().app.open().appLock.canTurnOn())

        val noScreenLock = appWithKeys(SoftwareHardwareKeys().apply { screenLock = false })
        assertFalse(noScreenLock.app.open().appLock.canTurnOn())

        val noRecoveryKey = TestApp(temporary.newFolder())
        noRecoveryKey.open().files.wrap(fileId, noRecoveryKey.open().files.newFileKey())
        assertFalse(noRecoveryKey.open().appLock.canTurnOn())
        try {
            noRecoveryKey.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId))
            fail("turned the app lock on over a random file-key keyset")
        } catch (_: IllegalStateException) {
            // A random keyset could never come back after the Lock key is lost.
        }
    }

    @Test
    fun turningItOnWrapsFileKeyWithALockKeyAndReplacesTheOldKey() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()
        assertEquals(AppLockState.OFF, crypto.appLock.state())
        assertFalse("an app with the app lock off is never locked", crypto.appLock.isLocked())
        assertEquals(HardwareKeyRef(HardwareKeyKind.UNLOCKED, 1), app.keyOf(KeysetName.FILE_KEY))

        val step = crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId))
        // Before the prompt: the other keysets already sit under a new key, the app lock is still off.
        assertEquals(HardwareKeyRef(HardwareKeyKind.UNLOCKED, 2), app.keyOf(KeysetName.BACKUP))
        assertEquals(HardwareKeyRef(HardwareKeyKind.UNLOCKED, 1), app.keyOf(KeysetName.FILE_KEY))
        assertEquals(AppLockState.OFF, crypto.appLock.state())
        step.finish()

        assertEquals(AppLockState.ON, crypto.appLock.state())
        assertFalse(crypto.appLock.isLocked())
        assertEquals(lockKey, app.keyOf(KeysetName.FILE_KEY))
        assertEquals(listOf("backup", "file-key"), app.store.changes)
        assertEquals(
            "the old no-prompt key is deleted last",
            setOf("shk.background.1", "shk.unlocked.2", "shk.lock.1"),
            app.hardware.existing(),
        )
        assertEquals(listOf(HardwareKeyRef(HardwareKeyKind.UNLOCKED, 1)), app.hardware.deleted)
        assertFilesOpen(crypto, fixture)
        assertRecordsWork(crypto, fixture)
        assertEquals(AppLockState.ON, app.open().status().appLock)
    }

    @Test
    fun whileLockedFilesNeedThePromptAndRecordsAndBackupsGoOn() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()

        // The app started again is locked.
        val locked = app.open()
        assertEquals(AppLockState.ON, locked.appLock.state())
        assertTrue(locked.appLock.isLocked())
        assertFilesAreClosed(locked, fixture)
        assertRecordsWork(locked, fixture)
        assertNotNull(locked.backups.keyId())
        assertFalse(locked.appLock.canTurnOn())

        // One prompt, one operation, one unlock.
        locked.appLock.beginUnlock().finish()
        assertFalse(locked.appLock.isLocked())
        assertFilesOpen(locked, fixture)

        locked.appLock.lock()
        assertTrue(locked.appLock.isLocked())
        assertFilesAreClosed(locked, fixture)
        locked.appLock.beginUnlock().cancel()
        assertFilesAreClosed(locked, fixture)

        // When the screen turns off, the file keys are dropped too.
        locked.appLock.beginUnlock().finish()
        locked.onScreenOff()
        assertFilesAreClosed(locked, fixture)
        assertRecordsWork(locked, fixture)
    }

    @Test
    fun ifThePromptIsCancelledTheAppLockStaysOffAndNothingIsLost() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()

        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).cancel()

        assertEquals(AppLockState.OFF, crypto.appLock.state())
        assertFalse("the unused Lock key is deleted", lockKey.alias in app.hardware.existing())
        assertEquals(setOf("shk.background.1", "shk.unlocked.1", "shk.unlocked.2"), app.hardware.existing())
        assertFilesOpen(app.open(), fixture)
        assertRecordsWork(app.open(), fixture)
        assertNotNull(app.open().backups.keyId())

        // The next try moves nothing again: the other keysets are already off the old key.
        val again = app.open()
        again.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        assertEquals(listOf("file-key"), app.store.changes)
        assertEquals(setOf("shk.background.1", "shk.unlocked.2", "shk.lock.1"), app.hardware.existing())
        assertFilesOpen(again, fixture)
    }

    @Test
    fun aStopAtAnyPointLeavesTheAppLockClearlyOnOrClearlyOffAndNoKeyBehind() {
        // Turning it on changes two files: backup, then file-key.
        (1..2).forEach { stopBefore ->
            val fixture = appWithKeys()
            val app = fixture.app
            val crypto = app.open()
            app.store.stopBeforeChange = stopBefore
            try {
                crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
                fail("did not stop")
            } catch (_: Stopped) {
                // The app was killed while the app lock was turned on.
            }

            val later = app.open()
            assertEquals("stop $stopBefore", AppLockState.OFF, later.appLock.state())
            assertFilesOpen(later, fixture)
            assertRecordsWork(later, fixture)
            assertNotNull(later.backups.keyId())
            // Every key that is left is named by a file. Rule 8 deleted the others at start.
            val named = KeysetName.entries.mapNotNull { app.keyOf(it)?.alias }.toSet()
            assertEquals("stop $stopBefore", named, app.hardware.existing())

            later.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
            assertEquals(AppLockState.ON, app.open().appLock.state())
            assertRecordsWork(app.open(), fixture)
        }
    }

    @Test
    fun aStopRightAfterFileKeyIsUnderTheLockKeyLeavesTheOldKeyForAStartThatCanOpenTheFiles() {
        // The old no-prompt key is deleted last. If the app stops before that, no file
        // names the old key any more, and a start deletes it once backup opens under another key.
        val fixture = appWithKeys()
        val app = fixture.app
        val failing = object : HardwareKeys by app.hardware {
            override fun delete(key: HardwareKeyRef) = throw HardwareKeyNotUsable()
        }
        val vault = KeyVault(TestKeys.water, KeysetFiles(app.folder), failing)
        AppLock(vault).beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        assertTrue("shk.unlocked.1" in app.hardware.existing())

        app.hardware.phoneLocked = true
        app.open()
        assertTrue("while the phone is locked, nothing shows which key backup needs", "shk.unlocked.1" in app.hardware.existing())

        app.hardware.phoneLocked = false
        val later = app.open()
        assertEquals(AppLockState.ON, later.appLock.state())
        assertEquals(setOf("shk.background.1", "shk.unlocked.2", "shk.lock.1"), app.hardware.existing())
    }

    @Test
    fun aFileKeyFileWhoseFirstBytesCannotBeReadLeavesTheStateUncertain() {
        val fixture = appWithKeys()
        val app = fixture.app
        assertTrue("no app lock, a readable file: the state is certain", app.open().appLock.isStateCertain())
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        assertTrue("on, and readable: certain", app.open().appLock.isStateCertain())

        val file = File(app.folder, "file-key")
        file.writeBytes(file.readBytes().copyOf(4))
        val crypto = app.open()

        assertEquals("no Lock key can be named, so the state reads as off", AppLockState.OFF, crypto.appLock.state())
        assertFalse("but it is not certain: the app lock may be on", crypto.appLock.isStateCertain())

        file.delete()
        assertTrue("with no file at all, it is certain again", app.open().appLock.isStateCertain())
    }

    @Test
    fun aFileKeyFileThatAndroidCannotLookAtLeavesTheStateUncertain() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()

        // The file is there, but Android cannot read its details: a read finds nothing.
        app.unreadable = setOf(KeysetName.FILE_KEY)
        val crypto = app.open(start = false)

        assertEquals("no Lock key can be named, so the state reads as off", AppLockState.OFF, crypto.appLock.state())
        assertFalse("but it is not certain: the file may be there", crypto.appLock.isStateCertain())
    }

    @Test
    fun oneReadOfTheFileKeyFileGivesTheStateAndWhetherItIsCertain() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        val read = app.open().appLock.read()
        assertEquals(AppLockState.ON, read.state)
        assertTrue(read.isCertain)
        assertTrue("a new run has no file keys in memory", read.isLocked)

        // A read of the file that fails, as storage can, says nothing for certain.
        val failing = KeysetFiles(app.folder, readFile = { file ->
            if (file.name == "file-key") throw IOException("The read stopped part way")
            file.readBytes()
        })
        val crypto = ShkCrypto(KeyVault(TestKeys.water, failing, app.hardware))
        val unread = crypto.appLock.read()
        assertEquals("no Lock key can be named, so the state reads as off", AppLockState.OFF, unread.state)
        assertFalse("but it is not certain", unread.isCertain)
        assertFalse(unread.isLocked)
        assertFalse("the security screen learns that too", crypto.status().appLockIsCertain)
        assertTrue(app.open().status().appLockIsCertain)
    }

    @Test
    fun aLockKeyThatAndroidCallsPermanentlyInvalidatedWhenThePromptFinishesResetsTheAppLock() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        val lockAlias = app.keyOf(KeysetName.FILE_KEY)!!.alias
        app.hardware.invalidatedAtFinish += lockAlias
        val crypto = app.open()
        crypto.appLock.lock()

        // The cipher starts and the prompt succeeds. Only the finish says that the key is permanently invalidated.
        val unlock = crypto.appLock.beginUnlock()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { unlock.finish() })

        assertEquals("from then on the Lock key is gone", AppLockState.RESET, crypto.appLock.state())
        assertFilesAreClosed(crypto, fixture)
    }

    @Test
    fun aNewLockKeyUnderTheAliasOfAnInvalidatedOneThatWasDeletedIsNotGone() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()
        // The new Lock key is invalidated as its cipher starts, for example because the screen lock went that moment.
        app.hardware.invalidated += "shk.lock.1"
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)) })
        assertFalse("the key that failed is deleted", "shk.lock.1" in app.hardware.existing())

        // The screen lock is back. In the same run, the next try makes a key under the same alias.
        app.hardware.invalidated.clear()
        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()

        assertEquals(HardwareKeyRef(HardwareKeyKind.LOCK, 1), app.keyOf(KeysetName.FILE_KEY))
        assertEquals("the new key is not taken for the one that was invalidated", AppLockState.ON, crypto.appLock.state())
    }

    @Test
    fun aKeysetFileThatAndroidCannotLookAtStopsTheTurnOnBeforeAnyChange() {
        val fixture = appWithKeys()
        val app = fixture.app
        val before = app.snapshot()

        // The backup file is there, but Android cannot read its details now: it could not move off the old key.
        app.unreadable = setOf(KeysetName.BACKUP)
        val crypto = app.open()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)) })
        assertEquals("nothing is written", emptyList<String>(), app.store.changes)
        assertEquals(before, app.snapshot())
        assertEquals("no key is made or deleted", setOf("shk.background.1", "shk.unlocked.1"), app.hardware.existing())
        assertEquals(AppLockState.OFF, crypto.appLock.state())

        // Once Android can read it again, the app lock turns on as ever, and the backup keyset moves.
        app.unreadable = emptySet()
        val later = app.open()
        later.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        assertEquals(AppLockState.ON, later.appLock.state())
        assertEquals(HardwareKeyRef(HardwareKeyKind.UNLOCKED, 2), app.keyOf(KeysetName.BACKUP))
        assertFilesOpen(later, fixture)
        assertRecordsWork(later, fixture)
    }

    /** Its file cannot be under the old key, so it does not hold the app lock back, for good if its storage is broken. */
    @Test
    fun anUnreadableKeptRecoveryKeyDoesNotStopTheTurnOn() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().setup.beginKeepRecoveryKey(recoveryKey)!!.finish()
        app.breakStorageUnder(KeysetName.RECOVERY)

        val crypto = app.open()
        crypto.appLock.beginTurnOn(crypto.setup.checkAllWords(recoveryKey)!!).finish()

        assertEquals(AppLockState.ON, crypto.appLock.state())
        assertEquals(setOf("shk.background.1", "shk.unlocked.2", "shk.lock.1", "shk.recovery.1"), app.hardware.existing())
        assertFilesOpen(crypto, fixture)
        assertRecordsWork(app.open(), fixture)
    }

    @Test
    fun aTurnOnLeavesNoKeysetOnTheOldKeyWhenOneReadOfAKeysetFails() {
        for (n in 1..6) {
            val fixture = appWithKeys()
            val app = fixture.app
            val crypto = app.open()

            // Only the nth read of backup from here on fails, as a read of storage can.
            app.failOnlyRead(KeysetName.BACKUP, n)
            try {
                crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
            } catch (refused: BlobException) {
                // A refusal leaves what a stop at that step leaves: the app lock is off, and turning it on again works.
                assertEquals("read $n", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, refused.answer)
                assertEquals(AppLockState.OFF, crypto.appLock.state())
                app.readFails = null
                app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
            }
            assertEquals(HardwareKeyKind.LOCK, app.keyOf(KeysetName.FILE_KEY)?.kind)
            assertEquals("read $n: backup moved off the old key", HardwareKeyRef(HardwareKeyKind.UNLOCKED, 2), app.keyOf(KeysetName.BACKUP))

            // The old key goes at once, or, if a read failed then, at the next start.
            app.readFails = null
            val later = app.open()
            assertFalse("read $n: the old key is deleted", "shk.unlocked.1" in app.hardware.existing())
            assertRecordsWork(later, fixture)
        }
    }

    @Test
    fun aGoneLockKeyWhileAKeysetFileCannotBeReadKeepsTheFilesOpenAndMakesNoKey() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()
        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        app.hardware.lose(app.keyOf(KeysetName.FILE_KEY)!!)
        val keysBefore = app.hardware.existing()

        // backup names the Unlocked key that file-key would move to, but Android cannot read it now.
        app.readFails = { it == KeysetName.BACKUP }
        assertEquals(AppLockState.RESET, crypto.appLock.state())
        assertEquals("no key is made", keysBefore, app.hardware.existing())
        assertFilesOpen(crypto, fixture)

        // Once it can be read, file-key moves to that key, and the app lock is off.
        app.readFails = null
        assertEquals(AppLockState.OFF, crypto.appLock.state())
        assertEquals(app.keyOf(KeysetName.BACKUP), app.keyOf(KeysetName.FILE_KEY))
        assertFilesOpen(app.open(), fixture)
    }

    @Test
    fun theKeysetFilesSayMissingOnlyForAFileThatIsNotThere() {
        val fixture = appWithKeys()
        val files = KeysetFiles(fixture.app.folder)
        assertFalse(files.isMissing(KeysetName.FILE_KEY))
        assertTrue(files.isMissing(KeysetName.FILE_KEY_OLD))
        assertTrue("no folder at all", KeysetFiles(File(temporary.newFolder(), "shk-keys")).isMissing(KeysetName.FILE_KEY))
        assertTrue(files.isThere(KeysetName.FILE_KEY))
        assertFalse(files.isThere(KeysetName.FILE_KEY_OLD))

        // A link to itself: each look at it fails, so nobody can tell whether a file is there.
        val hidden = File(fixture.app.folder, KeysetName.FILE_KEY_OLD.text).toPath()
        Files.createSymbolicLink(hidden, hidden)
        assertFalse("it may be there", files.isMissing(KeysetName.FILE_KEY_OLD))
        assertFalse("it may be missing", files.isThere(KeysetName.FILE_KEY_OLD))
    }

    @Test
    fun aLockKeyThatAndroidCallsPermanentlyInvalidatedResetsTheAppLock() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        val lockAlias = app.keyOf(KeysetName.FILE_KEY)!!.alias

        // The alias stays, but Android refuses its cipher as permanently invalidated.
        app.hardware.invalidated += lockAlias
        val crypto = app.open()
        assertEquals("the alias is there, so nobody knows yet", AppLockState.ON, crypto.appLock.state())
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.appLock.beginUnlock() })

        assertEquals("from then on the Lock key is gone", AppLockState.RESET, crypto.appLock.state())
        assertEquals(AppLockState.RESET, crypto.status().appLock)
        assertFilesAreClosed(crypto, fixture)
        assertRecordsWork(crypto, fixture)

        // As after a removed screen lock: the 24 words open the files again.
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
        val restored = app.open()
        assertEquals(AppLockState.OFF, restored.appLock.state())
        assertFilesOpen(restored, fixture)
        assertFalse("the invalidated key is deleted at a start, as no file names it", lockAlias in app.hardware.existing())
    }

    @Test
    fun turningItOffPutsFileKeyBackUnderAKeyWithoutPromptAndDeletesTheLockKey() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()

        val locked = app.open()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { locked.appLock.turnOff() })
        assertEquals(AppLockState.ON, locked.appLock.state())

        locked.appLock.beginUnlock().finish()
        locked.appLock.turnOff()

        assertEquals(AppLockState.OFF, locked.appLock.state())
        assertEquals(HardwareKeyRef(HardwareKeyKind.UNLOCKED, 2), app.keyOf(KeysetName.FILE_KEY))
        assertFalse(lockKey.alias in app.hardware.existing())
        assertFilesOpen(app.open(), fixture)
        assertTrue(app.open().appLock.canTurnOn())

        // A new Lock key each time the app lock is turned on.
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        assertEquals(AppLockState.ON, app.open().appLock.state())
        assertEquals(3, app.hardware.made.count { it.kind == HardwareKeyKind.UNLOCKED })
    }

    @Test
    fun screenLockRemovedWhileLockedTheAppLockIsResetAndTheWordsOpenTheFiles() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()

        app.hardware.removeScreenLock()
        val reset = app.open()
        assertEquals(AppLockState.RESET, reset.appLock.state())
        assertEquals(AppLockState.RESET, reset.status().appLock)
        assertFilesAreClosed(reset, fixture)
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { reset.appLock.beginUnlock() })
        // Records, sync and reminders go on.
        assertRecordsWork(reset, fixture)

        // To open the files: enter the 24 words in the app. It derives its keys again.
        assertEquals(KeySetupResult.STORED, reset.setup.storeDerivedKeys(recoveryKey))
        assertEquals(listOf("file-key"), app.store.changes)
        val restored = app.open()
        assertEquals(AppLockState.OFF, restored.appLock.state())
        assertFilesOpen(restored, fixture)
        assertFalse("no screen lock yet", restored.appLock.canTurnOn())

        app.hardware.screenLock = true
        assertTrue(app.open().appLock.canTurnOn())
    }

    @Test
    fun screenLockRemovedWhileUnlockedTheFilesStayOpenAndNoWordsAreNeeded() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()
        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        assertFalse(crypto.appLock.isLocked())

        app.hardware.removeScreenLock()

        // The app finds the Lock key gone while the keyset is still in memory, and stores it at once.
        assertEquals(AppLockState.OFF, crypto.appLock.state())
        assertEquals(HardwareKeyKind.UNLOCKED, app.keyOf(KeysetName.FILE_KEY)?.kind)
        assertFilesOpen(crypto, fixture)
        assertFilesOpen(app.open(), fixture)
    }

    @Test
    fun screenLockRemovedOnAFullPhoneTheFilesStayOpenUntilTheirKeysCanBeStored() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()
        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        app.hardware.removeScreenLock()

        // Only memory holds the file keys now. A write that fails must not cost them.
        app.fillPhoneFor(KeysetName.FILE_KEY)
        assertEquals(AppLockState.RESET, crypto.appLock.state())
        app.fillPhoneFor(KeysetName.FILE_KEY)
        assertFilesOpen(crypto, fixture)

        assertEquals("with room again, they are stored", AppLockState.OFF, crypto.appLock.state())
        assertFilesOpen(app.open(), fixture)
    }

    @Test
    fun onAFullPhoneTheAppLockIsNotTurnedOnAndNothingIsLost() {
        listOf(KeysetName.BACKUP, KeysetName.FILE_KEY).forEach { name ->
            val fixture = appWithKeys()
            val app = fixture.app
            val crypto = app.open()

            app.fillPhoneFor(name)
            val answer = TestKeys.answerOf { crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish() }

            assertEquals(name.text, BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, answer)
            assertEquals(name.text, AppLockState.OFF, crypto.appLock.state())
            assertFalse("the key of the lock that is not on", lockKey.alias in app.hardware.existing())
            assertFilesOpen(crypto, fixture)
            val later = app.open()
            assertFilesOpen(later, fixture)
            assertRecordsWork(later, fixture)
            assertNotNull(later.backups.keyId())
            later.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
            assertEquals(name.text, AppLockState.ON, app.open().appLock.state())
        }
    }

    /**
     * The new file is in place, and storage fails right then. The old key
     * must go in the same run all the same: with it, an old copy of the
     * file would open without the prompt.
     */
    @Test
    fun aStorageThatFailsForAMomentAtTheLastStepLeavesNoOldKeyBehind() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()
        val step = crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId))
        val oldKey = checkNotNull(app.keyOf(KeysetName.FILE_KEY))

        app.nextFlushFails = true
        step.finish()

        assertFalse("the write failed once", app.nextFlushFails)
        assertEquals(AppLockState.ON, crypto.appLock.state())
        assertFalse("the key that needs no prompt", oldKey.alias in app.hardware.existing())
        assertFilesOpen(crypto, fixture)

        val lock = checkNotNull(app.keyOf(KeysetName.FILE_KEY))
        app.nextFlushFails = true
        crypto.appLock.turnOff()

        assertEquals(AppLockState.OFF, crypto.appLock.state())
        assertFalse("the Lock key", lock.alias in app.hardware.existing())
        assertFilesOpen(app.open(), fixture)
    }

    /** A power loss can bring the old file back then, and only its old key opens it. The next start deletes the key. */
    @Test
    fun whileStorageGoesOnFailingAtTheLastStepTheOldKeyStaysUntilTheNextStart() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()
        val step = crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId))
        val oldKey = checkNotNull(app.keyOf(KeysetName.FILE_KEY))
        val oldFile = File(app.folder, "file-key").readBytes()

        app.flushFails = true
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { step.finish() })
        app.flushFails = false

        assertEquals(AppLockState.ON, crypto.appLock.state())
        assertTrue(oldKey.alias in app.hardware.existing())
        val newFile = File(app.folder, "file-key").readBytes()
        File(app.folder, "file-key").writeBytes(oldFile)
        assertFilesOpen(app.open(start = false), fixture)

        File(app.folder, "file-key").writeBytes(newFile)
        app.open()
        assertFalse(oldKey.alias in app.hardware.existing())
    }

    @Test
    fun onAFullPhoneTheAppLockIsNotTurnedOffAndNoCopyWithoutPromptIsLeft() {
        val fixture = appWithKeys()
        val app = fixture.app
        val crypto = app.open()
        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        val before = app.snapshot()

        app.fillPhoneFor(KeysetName.FILE_KEY)
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.appLock.turnOff() })

        assertEquals(AppLockState.ON, crypto.appLock.state())
        assertEquals("no other copy of the file keys", before, app.snapshot())
        assertFilesOpen(crypto, fixture)
        crypto.appLock.turnOff()
        assertEquals(AppLockState.OFF, crypto.appLock.state())
        assertFilesOpen(app.open(), fixture)
    }

    @Test
    fun theFileKeyKeysetOpensOnlyWithItsOwnLockKey() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        // Another key under the same alias: the blob is refused, and nothing is opened.
        app.hardware.put(lockKey, ByteArray(32) { 1 })

        val locked = app.open()
        assertEquals(TestKeys.DAMAGED_THE_SECOND_TIME, TestKeys.answersOfTwo { locked.appLock.beginUnlock().finish() })
        assertTrue(locked.appLock.isLocked())
    }

    @Test
    fun theOrderOfCallsForAKeyThatNeedsThePrompt() {
        // The cipher is started before the prompt and gets its associated data only after it.
        val hardware = SoftwareHardwareKeys()
        val key = HardwareKeyRef(HardwareKeyKind.LOCK, 1)
        hardware.make(key)
        val associatedData = AssociatedData.forKeyset(key, KeysetName.FILE_KEY)

        val encrypting = PromptCipher(hardware.startCipher(key, null), encrypts = true)
        assertNotNull(encrypting.cryptoObject.cipher)
        val wrapped = encrypting.finish("a keyset".toByteArray(), associatedData)
        assertEquals("a 12-byte IV, the ciphertext, a 16-byte tag", 12 + 8 + 16, wrapped.size)

        val iv = wrapped.copyOf(12)
        val decrypting = PromptCipher(hardware.startCipher(key, iv), encrypts = false)
        assertEquals("a keyset", String(decrypting.finish(wrapped.copyOfRange(12, wrapped.size), associatedData)))

        // Other associated data, as for a keyset file that was renamed.
        val renamed = PromptCipher(hardware.startCipher(key, iv), encrypts = false)
        try {
            renamed.finish(wrapped.copyOfRange(12, wrapped.size), AssociatedData.forKeyset(key, KeysetName.FILE_KEY_OLD))
            fail("opened under another keyset name")
        } catch (_: HardwareBlobRefused) {
            // Refused.
        }
    }
}
