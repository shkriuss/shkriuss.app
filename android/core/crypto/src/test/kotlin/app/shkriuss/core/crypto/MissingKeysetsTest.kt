package app.shkriuss.core.crypto

import app.shkriuss.core.crypto.fixtures.SoftwareHardwareKeys
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Keyset files that are missing after a finished setup (item 11 of "What
 * the tests must cover" in crypto-design.md): the app always asks for the
 * words again, takes only the right ones, and never looks like an app that
 * never had a recovery key, as far as it can tell.
 */
class MissingKeysetsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val recoveryKey = TestKeys.vectorRecoveryKey()
    private val other = RecoveryKey.ofBytes(ByteArray(32) { (it + 100).toByte() })
    private val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
    private val derivedFiles = listOf(KeysetName.RECORD, KeysetName.BACKUP, KeysetName.FILE_KEY)

    /** An app after a finished setup with one file, and what then went missing. */
    private data class Case(
        /** The phone keeps the recovery key. */
        val kept: Boolean,
        /** The app lock is on. */
        val locked: Boolean,
        /** The file was added before the recovery key, and its key is still under `file-key-old`. */
        val moving: Boolean,
        /** False for an app that lost its files before it wrote the note of the recovery key. */
        val noted: Boolean,
        val missing: Set<KeysetName>,
    ) {
        fun lacks(name: KeysetName) = name in missing

        /** Whether anything is left that no app has without a recovery key. */
        val shows get() = noted || kept || moving || !lacks(KeysetName.BACKUP) || (locked && !lacks(KeysetName.FILE_KEY))
        val unfinished get() = lacks(KeysetName.RECORD) && shows
        val canStartOver get() = unfinished && !kept && !(locked && !lacks(KeysetName.FILE_KEY))

        /** Whether anything is left that tells the right words from others. */
        val checksWords get() = noted || !lacks(KeysetName.RECORD) || !lacks(KeysetName.BACKUP) ||
            ((locked || moving) && !lacks(KeysetName.FILE_KEY))
    }

    private val cases: List<Case> = buildList {
        val yesOrNo = listOf(false, true)
        for (kept in yesOrNo) for (locked in yesOrNo) for (moving in yesOrNo) for (noted in yesOrNo) for (bits in 1..7) {
            // The app lock waits for the end of the move.
            if (!locked || !moving) add(Case(kept, locked, moving, noted, derivedFiles.filterIndexed { n, _ -> bits and (1 shl n) != 0 }.toSet()))
        }
    }

    private class Phone(val app: TestApp, val encrypted: ByteArray, val wrapped: ByteArray)

    private fun phone(case: Case): Phone {
        val app = TestApp(temporary.newFolder(), SoftwareHardwareKeys())
        val key: FileKey
        val wrapped: ByteArray
        if (case.moving) {
            val before = app.open()
            key = before.files.newFileKey()
            wrapped = before.files.wrap(fileId, key)
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        } else {
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            val after = app.open()
            key = after.files.newFileKey()
            wrapped = after.files.wrap(fileId, key)
        }
        val crypto = app.open()
        if (case.kept) crypto.setup.beginKeepRecoveryKey(recoveryKey)!!.finish()
        if (case.locked) crypto.appLock.beginTurnOn(crypto.setup.checkAllWords(recoveryKey)!!).finish()
        case.missing.forEach { assertTrue(File(app.folder, it.text).delete()) }
        if (!case.noted) assertTrue(app.note.delete())
        return Phone(app, TestKeys.encryptFile(key, fileId, "a file".toByteArray()), wrapped)
    }

    /** The app started again, and unlocked if its app lock is on: as when the user looks at the security screen. */
    private fun opened(phone: Phone): ShkCrypto = phone.app.open().also {
        if (it.appLock.state() == AppLockState.ON) it.appLock.beginUnlock().finish()
    }

    private fun fileOpens(phone: Phone, crypto: ShkCrypto): Boolean = try {
        val key = crypto.files.unwrap(fileId, phone.wrapped)
        assertArrayEquals("a file".toByteArray(), TestKeys.decryptFile(key, fileId, phone.encrypted))
        true
    } catch (_: BlobException) {
        false
    }

    @Test
    fun theStatusAlwaysAsksForTheWordsAgainAndNeverForANewKeyAsFarAsTheAppCanTell() = cases.forEach { case ->
        val status = opened(phone(case)).statusForSetup()

        assertEquals("$case", !case.lacks(KeysetName.RECORD), status.hasDerivedKeys)
        assertEquals("$case", case.unfinished, status.setupIsUnfinished)
        assertEquals("$case", !case.lacks(KeysetName.RECORD), status.keysAreMissing)
        assertEquals("$case", case.canStartOver, status.canStartOver)
        assertEquals("$case", case.canStartOver && case.lacks(KeysetName.FILE_KEY), status.startingOverLosesFiles)
        assertFalse("$case: nothing is damaged", status.needsRepair || status.filesCanBeGivenUp || status.filesStopEveryKey)
        assertEquals("$case", case.kept, status.keepsRecoveryKey)
    }

    @Test
    fun theRightWordsBringEverythingBack() = cases.forEach { case ->
        val phone = phone(case)
        // As the app is while it lacks the files: the user tries to use what is there.
        opened(phone).let { crypto ->
            fileOpens(phone, crypto)
            if (case.lacks(KeysetName.FILE_KEY) && (case.shows || !case.lacks(KeysetName.RECORD))) {
                val answer = TestKeys.answerOf { crypto.files.wrap(fileId, crypto.files.newFileKey()) }
                assertEquals("$case: a random key would stand in for the right one", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, answer)
            }
        }

        assertEquals("$case", KeySetupResult.STORED, opened(phone).setup.storeDerivedKeys(recoveryKey))

        val crypto = opened(phone)
        assertTrue("$case", fileOpens(phone, crypto))
        val status = crypto.statusForSetup()
        assertEquals("$case", recoveryKey.keyId, status.keyId)
        assertFalse("$case", status.setupIsUnfinished || status.keysAreMissing || status.canStartOver)
        assertEquals("$case", if (case.locked && !case.lacks(KeysetName.FILE_KEY)) AppLockState.ON else AppLockState.OFF, status.appLock)
        assertEquals("$case", case.moving, status.fileKeyMoveIsPending)
        assertTrue("$case", crypto.backups.hasKey(recoveryKey.keyId))
        assertEquals("$case", true, crypto.setup.isStored(recoveryKey))
        assertArrayEquals("$case", recoveryKey.keyId.toBytes(), phone.app.note.readBytes())
    }

    @Test
    fun otherWordsAreRefusedWhereverTheAppCanTellAndNeverCloseAFileThatOpens() = cases.forEach { case ->
        val phone = phone(case)
        val crypto = opened(phone)
        val before = phone.app.snapshot()

        val result = crypto.setup.storeDerivedKeys(other)

        if (case.checksWords) {
            assertEquals("$case", KeySetupResult.DIFFERENT_RECOVERY_KEY, result)
            assertEquals("$case: nothing is written", before, phone.app.snapshot())
        } else {
            assertEquals("$case", KeySetupResult.STORED, result)
            assertEquals("$case", !case.lacks(KeysetName.FILE_KEY) || case.moving, fileOpens(phone, opened(phone)))
        }
    }

    @Test
    fun startingOverIsOfferedOnlyWhereNothingOnThePhoneBringsTheKeysBackAndKeepsWhatIsThere() = cases.forEach { case ->
        val phone = phone(case)
        val crypto = opened(phone)
        val before = phone.app.snapshot()
        val oldBackup = if (case.lacks(KeysetName.BACKUP)) null else File(phone.app.folder, "backup").readBytes()

        val result = crypto.setup.startOver(other)

        if (!case.canStartOver) {
            assertEquals("$case", StartOverResult.NOT_UNFINISHED, result)
            assertEquals("$case: nothing is written", before, phone.app.snapshot())
            return@forEach
        }
        assertEquals("$case", StartOverResult.STORED, result)
        val after = opened(phone)
        assertEquals("$case", other.keyId, after.statusForSetup().keyId)
        assertFalse("$case", after.status().setupIsUnfinished || after.status().keysAreMissing)
        assertEquals("$case", !case.lacks(KeysetName.FILE_KEY) || case.moving, fileOpens(phone, after))
        val setAside = File(phone.app.setAsideFolder, "backup-1")
        if (oldBackup == null) assertFalse("$case", setAside.exists()) else assertArrayEquals("$case", oldBackup, setAside.readBytes())
        assertEquals("$case: the old words", KeySetupResult.DIFFERENT_RECOVERY_KEY, opened(phone).setup.storeDerivedKeys(recoveryKey))
    }

    @Test
    fun aKeysetWhoseHardwareKeyIsGoneCountsAsMissingToo() {
        derivedFiles.forEach { name ->
            val app = TestApp(temporary.newFolder())
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            assertFalse(app.open().status().keysAreMissing)
            app.hardware.lose(app.keyOf(name)!!)

            val status = app.open().status()
            assertTrue(name.text, status.keysAreMissing)
            assertTrue("a record whose key is gone is still there", status.hasDerivedKeys)
            assertFalse(name.text, status.setupIsUnfinished)

            assertEquals(name.text, KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(other))
            assertEquals(name.text, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            assertFalse(name.text, app.open().status().keysAreMissing)
        }
    }

    /** The app lock says that itself, with its own button for the words. */
    @Test
    fun anAppLockThatWasResetIsNoMissingKeyset() {
        val phone = phone(Case(kept = false, locked = true, moving = false, noted = true, missing = emptySet()))
        phone.app.hardware.removeScreenLock()

        val status = phone.app.open().status()

        assertEquals(AppLockState.RESET, status.appLock)
        assertFalse(status.keysAreMissing)
    }

    /** After a reset, and with `record` gone too, starting over turns the app lock off. */
    @Test
    fun startingOverAfterAResetSaysThatTheFilesAreLost() {
        val phone = phone(Case(kept = false, locked = true, moving = false, noted = true, missing = setOf(KeysetName.RECORD)))
        phone.app.hardware.removeScreenLock()
        val status = phone.app.open().status()
        assertTrue(status.canStartOver)
        assertTrue(status.startingOverLosesFiles)

        assertEquals(StartOverResult.STORED, phone.app.open().setup.startOver(other))

        assertEquals(AppLockState.OFF, phone.app.open().appLock.state())
        assertEquals(other.keyId, phone.app.open().status().keyId)
    }

    @Test
    fun aMissingKeysetBesideADamagedOneIsOfferedTheWordsOnlyIfTheyCanBeProven() {
        fun appWith(damaged: KeysetName, missing: List<KeysetName>): TestApp {
            val app = TestApp(temporary.newFolder())
            app.open().setup.storeDerivedKeys(recoveryKey)
            File(app.folder, damaged.text).let { file -> file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) }
            missing.forEach { assertTrue(File(app.folder, it.text).delete()) }
            return app
        }
        val proven = appWith(KeysetName.BACKUP, listOf(KeysetName.FILE_KEY))
        assertTrue(proven.open().status().keysAreMissing)
        assertEquals(KeySetupResult.STORED, proven.open().setup.storeDerivedKeys(recoveryKey))
        assertFalse(proven.open().status().let { it.keysAreMissing || it.needsRepair })

        val unproven = appWith(KeysetName.RECORD, listOf(KeysetName.FILE_KEY, KeysetName.BACKUP))
        assertFalse("the words would be typed for nothing", unproven.open().status().keysAreMissing)
        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { unproven.open().setup.storeDerivedKeys(recoveryKey) })
    }

    @Test
    fun aFileThatMayBeThereIsNoMissingKeyset() {
        listOf(KeysetName.BACKUP, KeysetName.FILE_KEY).forEach { name ->
            val app = TestApp(temporary.newFolder())
            app.open().setup.storeDerivedKeys(recoveryKey)
            app.unreadable = setOf(name)
            assertFalse(name.text, app.open().status().keysAreMissing)
        }
    }

    @Test
    fun theWordsOfALockedAppWithNoNoteAreNotTakenUnchecked() {
        val phone = phone(Case(kept = false, locked = true, moving = false, noted = false, missing = setOf(KeysetName.RECORD, KeysetName.BACKUP)))
        val before = phone.app.snapshot()

        // Not unlocked: the file-key that could check the words is not in memory.
        listOf(recoveryKey, other).forEach { words ->
            assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { phone.app.open().setup.storeDerivedKeys(words) })
        }
        assertEquals(before, phone.app.snapshot())
    }

    // The note of the recovery key.

    @Test
    fun anAppThatNeverHadARecoveryKeyHasNoNoteAndIsAskedForNoWords() {
        val app = TestApp(temporary.newFolder())
        app.open().files.wrap(fileId, app.open().files.newFileKey())

        val status = app.open().statusForSetup()

        assertFalse(app.note.exists())
        assertFalse(status.hasDerivedKeys || status.setupIsUnfinished || status.canStartOver || status.keysAreMissing)
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertArrayEquals(recoveryKey.keyId.toBytes(), app.note.readBytes())
    }

    @Test
    fun anAppThatGotItsKeysBeforeItWroteNotesWritesOneAtItsNextStart() {
        val app = TestApp(temporary.newFolder())
        app.open().setup.storeDerivedKeys(recoveryKey)
        assertTrue(app.note.delete())
        // The Keystore cannot open record at the first start, and storage takes no note at the second.
        app.hardware.keystoreFails = true
        app.open()
        assertFalse(app.note.exists())
        app.hardware.keystoreFails = false
        assertTrue(app.note.mkdirs())
        assertTrue(File(app.note, "in the way").createNewFile())
        app.open()
        assertTrue(app.note.deleteRecursively())

        app.open()

        assertEquals(listOf(StoppingStore.NOTE), app.store.changes)
        assertArrayEquals(recoveryKey.keyId.toBytes(), app.note.readBytes())
        app.open()
        assertEquals("only once", emptyList<String>(), app.store.changes)
    }

    @Test
    fun aDamagedNoteStillShowsThatTheAppHadARecoveryKeyAndIsWrittenAgain() {
        val app = TestApp(temporary.newFolder())
        app.open().setup.storeDerivedKeys(recoveryKey)
        app.note.writeBytes(byteArrayOf(1, 2))
        val lost = TestApp(temporary.newFolder())
        lost.open().setup.storeDerivedKeys(recoveryKey)
        lost.note.writeBytes(ByteArray(0))
        derivedFiles.forEach { assertTrue(File(lost.folder, it.text).delete()) }

        app.open()
        assertArrayEquals(recoveryKey.keyId.toBytes(), app.note.readBytes())

        assertTrue(lost.open().statusForSetup().setupIsUnfinished)
        assertEquals("nothing says which words are right", KeySetupResult.STORED, lost.open().setup.storeDerivedKeys(recoveryKey))
        assertArrayEquals(recoveryKey.keyId.toBytes(), lost.note.readBytes())
    }

    @Test
    fun aNoteThatCannotBeReadNowMakesTheScreenAskToTryAgainAndStoresNothing() {
        val app = TestApp(temporary.newFolder())
        app.open().setup.storeDerivedKeys(recoveryKey)
        derivedFiles.forEach { assertTrue(File(app.folder, it.text).delete()) }
        app.noteIsUnreadable = true

        assertTrue("Settings does not call it a new app", app.open().status().setupIsUnfinished)
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().statusForSetup() })
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.storeDerivedKeys(other) })
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.startOver(other) })
        assertEquals("nothing is written", emptyMap<String, String>(), app.snapshot())

        app.noteIsUnreadable = false
        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(other))
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
    }

    @Test
    fun aSetupWhoseNoteCannotBeWrittenStopsBeforeRecordAndTheSameWordsFinishIt() {
        val app = TestApp(temporary.newFolder())
        val full = File("${app.note}.tmp").toPath()
        java.nio.file.Files.createSymbolicLink(full, java.nio.file.Path.of("/dev/full"))

        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.storeDerivedKeys(recoveryKey) })

        assertNull(app.keyOf(KeysetName.RECORD))
        assertFalse(app.note.exists())
        assertTrue(app.open().statusForSetup().setupIsUnfinished)
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertArrayEquals(recoveryKey.keyId.toBytes(), app.note.readBytes())
    }

    /** Whatever step a start over stops at, the words it was given finish it, and no step makes a new app of this one. */
    @Test
    fun aStartOverOfAnAppThatLostEveryKeysetStoppedBeforeEachChange() {
        (1..4).forEach { stopBefore ->
            val app = TestApp(temporary.newFolder())
            app.open().setup.storeDerivedKeys(recoveryKey)
            derivedFiles.forEach { assertTrue(File(app.folder, it.text).delete()) }
            app.open()
            app.store.stopBeforeChange = stopBefore
            try {
                app.vault.locked { KeySetup(app.vault).startOver(other) }
                fail("did not stop")
            } catch (_: Stopped) {
                // file-key is change 1, backup 2, the note 3 and record 4.
            }

            assertTrue("stop $stopBefore", app.open().statusForSetup().canStartOver)
            assertEquals("stop $stopBefore", StartOverResult.STORED, app.open().setup.startOver(other))
            assertEquals("stop $stopBefore", other.keyId, app.open().status().keyId)
            assertArrayEquals("stop $stopBefore", other.keyId.toBytes(), app.note.readBytes())
        }
    }
}
