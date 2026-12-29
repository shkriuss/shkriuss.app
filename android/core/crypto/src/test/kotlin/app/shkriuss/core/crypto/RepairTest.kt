package app.shkriuss.core.crypto

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A damaged keyset file (item 11 of "What the tests must cover" in
 * crypto-design.md): repaired with recovery words that another keyset or
 * the note proves, stored again from memory, or given up when nothing can
 * bring it back. A damaged file is always copied to the set-aside folder
 * first, and never deleted.
 */
class RepairTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val recoveryKey = TestKeys.vectorRecoveryKey()
    private val other = RecoveryKey.ofBytes(ByteArray(32) { (it + 100).toByte() })
    private val recordId = "00112233-4455-4677-8899-aabbccddeeff"
    private val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
    private val randomFileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e000"

    /** An app with its keys from [recoveryKey], one sealed record and one file. */
    private class Fixture(val app: TestApp, val record: ByteArray, val file: ByteArray, val wrapped: ByteArray)

    private fun appWithKeys(keep: Boolean = false): Fixture {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
        if (keep) crypto.setup.beginKeepRecoveryKey(recoveryKey)!!.finish()
        val key = crypto.files.newFileKey()
        return Fixture(
            app,
            record = crypto.records.seal(recordId, "a record".toByteArray()),
            file = TestKeys.encryptFile(key, fileId, "a file".toByteArray()),
            wrapped = crypto.files.wrap(fileId, key),
        )
    }

    private fun assertEverythingWorks(crypto: ShkCrypto, fixture: Fixture) {
        assertEquals("a record", String(crypto.records.open(recordId, fixture.record)))
        val key = crypto.files.unwrap(fileId, fixture.wrapped)
        assertArrayEquals("a file".toByteArray(), TestKeys.decryptFile(key, fileId, fixture.file))
        assertTrue(crypto.backups.mayMakeBackup())
    }

    /** Changes the last byte of a keyset file, which is part of its tag: the Keystore refuses it. */
    private fun damage(file: File): ByteArray {
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        return file.readBytes()
    }

    private fun setAside(app: TestApp): Map<String, String> =
        app.setAsideFolder.listFiles().orEmpty().sortedBy { it.name }.associate { it.name to it.readBytes().toHex() }

    @Test
    fun theProvenWordsRepairADamagedRecordBackupOrFileKey() {
        listOf("record", "backup", "file-key").forEach { name ->
            val fixture = appWithKeys()
            val app = fixture.app
            val damaged = damage(File(app.folder, name))
            val status = app.open().status()
            assertTrue(name, status.needsRepair)
            assertFalse(name, status.filesCanBeGivenUp)

            assertEquals(name, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))

            assertEquals(name, listOf("~$name", name), app.store.changes)
            assertArrayEquals(name, damaged, File(app.setAsideFolder, "$name-1").readBytes())
            assertFalse(name, app.open().status().needsRepair)
            assertEverythingWorks(app.open(), fixture)
        }
    }

    @Test
    fun aStopAfterTheCopyLeavesTheDamagedFileInPlaceAndTheRetryCopiesNothingTwice() {
        val fixture = appWithKeys()
        val app = fixture.app
        val damaged = damage(File(app.folder, "record"))
        val crypto = app.open()
        app.store.stopBeforeChange = 2
        try {
            crypto.setup.storeDerivedKeys(recoveryKey)
            fail("did not stop")
        } catch (_: Stopped) {
            // The copy was made. The keyset was not written yet.
        }
        assertArrayEquals("no keyset file is ever missing", damaged, File(app.folder, "record").readBytes())
        assertTrue(app.open().status().hasDerivedKeys)
        assertFalse("a damaged record is no unfinished setup", app.open().status().setupIsUnfinished)

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals(setOf("record-1"), setAside(app).keys)
        assertEverythingWorks(app.open(), fixture)
    }

    @Test
    fun aDamagedFileThatCannotBeReadForTheCopyIsNotWrittenOver() {
        // The first read of backup finds it damaged, or the first two. Every later one fails, as storage can.
        for (goodReads in 1..2) {
            val fixture = appWithKeys()
            val app = fixture.app
            val damaged = damage(File(app.folder, "backup"))
            val before = app.snapshot()

            var backupReads = 0
            val files = KeysetFiles(app.folder, readFile = { file ->
                if (file.name == "backup" && ++backupReads > goodReads) throw IOException("The read stopped part way")
                file.readBytes()
            })
            val crypto = ShkCrypto(KeyVault(TestKeys.water, files, app.hardware))
            assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.storeDerivedKeys(recoveryKey) })
            assertEquals("two looks, and the read for the copy", 3, backupReads)
            assertEquals("nothing is copied", emptyMap<String, String>(), setAside(app))
            assertEquals("the damaged file is not written over", before, app.snapshot())

            // Once the file can be read, the repair goes on as ever.
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            assertArrayEquals(damaged, File(app.setAsideFolder, "backup-1").readBytes())
            assertEverythingWorks(app.open(), fixture)
        }
    }

    @Test
    fun aSetAsideFileIsNeverWrittenOver() {
        val fixture = appWithKeys()
        val app = fixture.app
        val first = damage(File(app.folder, "record"))
        app.open().setup.storeDerivedKeys(recoveryKey)
        val second = damage(File(app.folder, "record"))
        app.open().setup.storeDerivedKeys(recoveryKey)

        assertEquals(setOf("record-1", "record-2"), setAside(app).keys)
        assertArrayEquals(first, File(app.setAsideFolder, "record-1").readBytes())
        assertArrayEquals(second, File(app.setAsideFolder, "record-2").readBytes())
    }

    @Test
    fun withoutProofOrWithOtherWordsNothingIsSetAsideAndNothingIsWritten() {
        // No key file opens, and the app has no note: a version before the note, whose files went bad before its first start.
        val proof = appWithKeys().app
        listOf("record", "backup", "file-key").forEach { damage(File(proof.folder, it)) }
        assertTrue(proof.note.delete())
        val before = proof.snapshot()
        assertFalse("nothing could prove the words", proof.open().status().needsRepair)
        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { proof.open().setup.storeDerivedKeys(recoveryKey) })
        assertEquals(before, proof.snapshot())
        assertEquals(emptyMap<String, String>(), setAside(proof))

        val words = appWithKeys().app
        damage(File(words.folder, "record"))
        val unchanged = words.snapshot()
        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, words.open().setup.storeDerivedKeys(other))
        assertEquals(unchanged, words.snapshot())
        assertEquals(emptyMap<String, String>(), setAside(words))
    }

    /** Storage that goes bad can hit all key files at once: they are small and lie side by side. */
    @Test
    fun theNoteProvesTheWordsWhenNoKeyFileOpens() {
        val fixture = appWithKeys()
        val app = fixture.app
        val damaged = listOf("record", "backup", "file-key").associate { "$it-1" to damage(File(app.folder, it)).toHex() }
        val before = app.snapshot()
        assertTrue(app.open().status().let { it.needsRepair && it.hasDerivedKeys && !it.canStartOver })

        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(other))
        assertEquals(before, app.snapshot())
        assertEquals(emptyMap<String, String>(), setAside(app))

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals(damaged, setAside(app))
        assertFalse(app.open().status().needsRepair)
        assertEverythingWorks(app.open(), fixture)
    }

    /** Nobody can tell what the note says, so no screen says that the words do not help. They are refused only for now. */
    @Test
    fun whileTheNoteCannotBeReadTheWordsAreStillAskedFor() {
        val fixture = appWithKeys()
        val app = fixture.app
        listOf("record", "backup", "file-key").forEach { damage(File(app.folder, it)) }
        val before = app.snapshot()
        app.noteIsUnreadable = true
        assertTrue(app.open().status().needsRepair)
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.storeDerivedKeys(recoveryKey) })
        assertEquals(before, app.snapshot())
        app.noteIsUnreadable = false
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEverythingWorks(app.open(), fixture)
    }

    /** Without the note, the `file-key` that the prompt opened says whose keys the app would take from another app. */
    @Test
    fun anUnlockedAppWithDamagedFilesKnowsWhoseKeysItWouldTake() {
        val app = appWithKeys().app
        app.open().let { it.appLock.beginTurnOn(it.setup.checkAllWords(recoveryKey)!!).finish() }
        listOf("record", "backup").forEach { damage(File(app.folder, it)) }
        assertTrue(app.note.delete())
        val crypto = app.open()
        crypto.appLock.beginUnlock().finish()
        assertTrue(crypto.setup.mayTakeKeysOf(recoveryKey.keyId.toString()))
        assertFalse(crypto.setup.mayTakeKeysOf(other.keyId.toString()))
    }

    /** Behind the app lock, `file-key` proves the words too, as long as the app is unlocked. It goes before the note. */
    @Test
    fun aFileKeyThatThePromptOpenedProvesTheWordsBeforeTheNoteDoes() {
        for (noted in listOf(true, false)) for (unlocked in listOf(true, false)) {
            val case = "noted $noted, unlocked $unlocked"
            val fixture = appWithKeys()
            val app = fixture.app
            app.open().let { it.appLock.beginTurnOn(it.setup.checkAllWords(recoveryKey)!!).finish() }
            listOf("record", "backup").forEach { damage(File(app.folder, it)) }
            if (!noted) assertTrue(app.note.delete())
            val crypto = app.open()
            if (unlocked) crypto.appLock.beginUnlock().finish()
            val before = app.snapshot()

            assertEquals(case, noted || unlocked, crypto.status().needsRepair)
            if (!noted && !unlocked) {
                assertNotNull(case, TestKeys.answerOf { crypto.setup.storeDerivedKeys(recoveryKey) })
                assertEquals(case, before, app.snapshot())
                continue
            }
            assertEquals(case, KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))

            val after = app.open()
            assertEquals("$case: the app lock is not touched", AppLockState.ON, after.appLock.state())
            after.appLock.beginUnlock().finish()
            assertEverythingWorks(after, fixture)
        }
    }

    /** A note of another recovery key never stands against a key file that opens. */
    @Test
    fun aWrongNoteProvesNothingBesideAKeyFileThatOpens() {
        val app = appWithKeys().app
        app.open()
        damage(File(app.folder, "backup"))
        app.note.writeBytes(other.keyId.toBytes())
        val before = app.snapshot()

        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(other))
        assertEquals(before, app.snapshot())
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
    }

    @Test
    fun aProofThatHoldsMoreKeysThanTheWordsDeriveIsRefused() {
        val app = TestApp(temporary.newFolder())
        app.open()
        val both = RecoveryKeyDeriver.recoveryKeyset(listOf(other, recoveryKey), recoveryKey)
        assertEquals(KeySetupResult.STORED, app.vault.locked { KeySetup(app.vault).storeDerived(both) })
        damage(File(app.folder, "record"))
        val before = app.snapshot()

        // Storing only the keys of the current words would lose those of the older key.
        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { app.open().setup.storeDerivedKeys(recoveryKey) })
        assertEquals(before, app.snapshot())
    }

    @Test
    fun aSetAsideFileStopsNoStartUpCleaningAndNamesNoKey() {
        val fixture = appWithKeys(keep = true)
        val app = fixture.app
        val oldGuard = app.keyOf(KeysetName.RECOVERY)!!
        // A header that cannot be read: start-up cleaning stops while this file is in shk-keys/.
        File(app.folder, "recovery").let { it.writeBytes(it.readBytes().also { bytes -> bytes[0] = 0 }) }
        val stray = HardwareKeyRef(HardwareKeyKind.LOCK, 9)
        app.hardware.put(stray, ByteArray(32) { 3 })
        app.open()
        assertTrue("cleaning waits while a header cannot be read", stray.alias in app.hardware.existing())

        val crypto = app.open()
        assertTrue(crypto.status().needsRepair)
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
        crypto.setup.beginKeepRecoveryKey(recoveryKey)!!.finish()
        assertEquals(listOf("~recovery", "recovery"), app.store.changes)

        app.open()
        assertFalse("cleaning ran again", stray.alias in app.hardware.existing())
        assertFalse("the guard of the set-aside file is deleted like any key no file names", oldGuard.alias in app.hardware.existing())
        assertEquals(setOf("recovery-1"), setAside(app).keys)
        assertTrue(app.open().setup.beginShowRecoveryKey().finish().sameKeyAs(recoveryKey))
    }

    @Test
    fun aDamagedFileKeyOldIsLeftAsItIsWhileTheOthersAreRepaired() {
        val app = TestApp(temporary.newFolder())
        val randomKey = app.open().files.newFileKey()
        val randomWrapped = app.open().files.wrap(randomFileId, randomKey)
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val key = app.open().files.newFileKey()
        val wrapped = app.open().files.wrap(fileId, key)
        val old = damage(File(app.folder, "file-key-old"))
        damage(File(app.folder, "record"))

        val crypto = app.open()
        assertTrue(crypto.status().filesCanBeGivenUp)
        assertNotNull("files that file-key sealed still open", crypto.files.unwrap(fileId, wrapped))
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))

        assertEquals(listOf("~record", "record"), app.store.changes)
        assertArrayEquals(old, File(app.folder, "file-key-old").readBytes())
        val after = app.open()
        assertNotNull(after.files.unwrap(fileId, wrapped))
        assertEquals(BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY, TestKeys.answerOf { after.files.unwrap(randomFileId, randomWrapped) })
        assertFalse(after.backups.mayMakeBackup())
    }

    /** The prompt succeeded, and the Keystore failed without a word about the tag: the file can be as good as ever. */
    @Test
    fun aPromptThatFailsWithoutAWrongTagMarksNoFileAsDamaged() {
        val app = appWithKeys(keep = true).app
        app.open().appLock.beginTurnOn(app.open().setup.checkAllWords(recoveryKey)!!).finish()
        val crypto = app.open()
        val aliases = listOf(KeysetName.RECOVERY, KeysetName.FILE_KEY).map { app.keyOf(it)!!.alias }

        app.hardware.failsAtFinish += aliases
        val attempts = listOf(crypto.setup.beginShowRecoveryKey(), crypto.appLock.beginUnlock())
        attempts.forEach { assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { it.finish() }) }
        app.hardware.failsAtFinish.clear()

        val status = crypto.status()
        assertFalse(status.needsRepair || status.canStartOver || status.filesCanBeGivenUp)
        assertTrue("still kept", status.keepsRecoveryKey)
        assertEquals("still on", AppLockState.ON, status.appLock)
        crypto.appLock.beginUnlock().finish()
        assertEquals(recoveryKey.words(), crypto.setup.beginShowRecoveryKey().finish().words())
    }

    /**
     * One refusal can come from one wrong read of the file, or from one
     * wrong answer of the Keystore. The app must not call the file damaged
     * then: the start over that follows would move a good kept key aside.
     */
    @Test
    fun onlyTheSecondPromptInARowThatCannotOpenAFileMarksItAsDamaged() {
        val app = appWithKeys(keep = true).app
        app.open().appLock.beginTurnOn(app.open().setup.checkAllWords(recoveryKey)!!).finish()
        val files = listOf(KeysetName.RECOVERY, KeysetName.FILE_KEY)
        val aliases = files.map { app.keyOf(it)!!.alias }
        val good = files.map { File(app.folder, it.text) }.associateWith { it.readBytes() }
        val wrong = mapOf<String, Pair<() -> Unit, () -> Unit>>(
            "the Keystore refuses" to Pair({ app.hardware.refusesAtFinish += aliases }, { app.hardware.refusesAtFinish.clear() }),
            "storage gives wrong bytes" to Pair({ good.keys.forEach { damage(it) } }, { good.forEach { (file, bytes) -> file.writeBytes(bytes) } }),
        )
        for ((what, fault) in wrong) {
            val (starts, ends) = fault
            val crypto = app.open()
            val prompts = listOf({ crypto.setup.beginShowRecoveryKey().finish() }, { crypto.appLock.beginUnlock().finish() })

            repeat(2) { time ->
                starts()
                prompts.forEach { assertEquals("$what, time $time", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { it() }) }
                val status = crypto.status()
                assertFalse(what, status.needsRepair || status.canStartOver || crypto.setup.keepsNoRecoveryKey())
                assertTrue(what, status.keepsRecoveryKey && crypto.setup.isStored(recoveryKey) == true)
                ends()
                // A file that opens in between starts the count again.
                prompts.forEach { assertNull(what, TestKeys.answerOf { it() }) }
            }
            starts()
            prompts.forEach { assertEquals(what, TestKeys.DAMAGED_THE_SECOND_TIME, TestKeys.answersOfTwo { it() }) }
            assertTrue(what, crypto.status().needsRepair && crypto.setup.keepsNoRecoveryKey())
            assertEquals(what, false, crypto.setup.isStored(recoveryKey))
            ends()
        }
    }

    /** The verdict is about the bytes that were refused, not about whatever the file holds later. */
    @Test
    fun aFileThatReadsDifferentlyAfterItWasRefusedIsNotDamaged() {
        val app = appWithKeys(keep = true).app
        val file = File(app.folder, "recovery")
        val good = file.readBytes()
        val crypto = app.open()
        damage(file)
        assertEquals(TestKeys.DAMAGED_THE_SECOND_TIME, TestKeys.answersOfTwo { crypto.setup.beginShowRecoveryKey().finish() })
        assertTrue(crypto.status().needsRepair)

        file.writeBytes(good.copyOf().also { it[it.size - 2] = (it[it.size - 2] + 1).toByte() })
        assertEquals("other bytes, refused once", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.beginShowRecoveryKey().finish() })
        assertTrue(crypto.status().keepsRecoveryKey)

        damage(file)
        assertEquals(TestKeys.DAMAGED_THE_SECOND_TIME, TestKeys.answersOfTwo { crypto.setup.beginShowRecoveryKey().finish() })
        file.writeBytes(good)
        assertTrue(crypto.status().let { it.keepsRecoveryKey && !it.needsRepair })
        assertEquals(recoveryKey.words(), crypto.setup.beginShowRecoveryKey().finish().words())
    }

    @Test
    fun aKeptRecoveryKeyThatAPromptFoundDamagedIsReplacedWithTheWords() {
        val fixture = appWithKeys(keep = true)
        val app = fixture.app
        val oldGuard = app.keyOf(KeysetName.RECOVERY)!!
        val damaged = damage(File(app.folder, "recovery"))
        val crypto = app.open()
        assertFalse("look() cannot see it without a prompt", crypto.status().needsRepair)
        assertTrue(crypto.status().keepsRecoveryKey)
        assertEquals(TestKeys.DAMAGED_THE_SECOND_TIME, TestKeys.answersOfTwo { crypto.setup.beginShowRecoveryKey().finish() })
        assertTrue("the prompt found it", crypto.status().needsRepair)
        assertFalse("a copy that cannot be read is not kept", crypto.status().keepsRecoveryKey)
        assertFalse(crypto.setup.keepsRecoveryKey())
        assertTrue(crypto.setup.keepsNoRecoveryKey())

        // The words are entered again. The keyset that is kept is replaced.
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
        crypto.setup.beginKeepRecoveryKey(recoveryKey)!!.finish()

        assertEquals(listOf("~recovery", "recovery"), app.store.changes)
        assertArrayEquals(damaged, File(app.setAsideFolder, "recovery-1").readBytes())
        assertFalse(oldGuard.alias in app.hardware.existing())
        assertTrue(app.open().setup.beginShowRecoveryKey().finish().sameKeyAs(recoveryKey))
        assertFalse(app.open().status().needsRepair)
        assertTrue("the new copy is kept", crypto.status().keepsRecoveryKey)
    }

    @Test
    fun aNewKeptCopyInPlaceOfADamagedOneCountsAlsoWhenStorageFailsAtTheLastStep() {
        val app = appWithKeys(keep = true).app
        damage(File(app.folder, "recovery"))
        val crypto = app.open()
        assertEquals(TestKeys.DAMAGED_THE_SECOND_TIME, TestKeys.answersOfTwo { crypto.setup.beginShowRecoveryKey().finish() })
        val keep = crypto.setup.beginKeepRecoveryKey(recoveryKey)!!

        app.fillPhoneFor(KeysetName.RECOVERY)
        assertEquals("the new copy is not there", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { keep.finish() })
        assertFalse("the damaged one still is", crypto.setup.keepsRecoveryKey())

        val again = crypto.setup.beginKeepRecoveryKey(recoveryKey)!!
        app.flushFails = true
        assertEquals("nobody knows whether it stays", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { again.finish() })
        app.flushFails = false
        assertTrue("the new copy is in place", crypto.setup.keepsRecoveryKey())
        assertFalse(crypto.setup.keepsNoRecoveryKey())
        assertFalse(crypto.status().needsRepair)
        assertTrue(crypto.setup.beginShowRecoveryKey().finish().sameKeyAs(recoveryKey))
    }

    @Test
    fun aKeptRecoveryKeyChangedBetweenTheStartAndTheEndOfTheStepIsNotReplaced() {
        val app = appWithKeys(keep = true).app
        damage(File(app.folder, "recovery"))
        File(app.folder, "recovery").let { it.writeBytes(it.readBytes().also { bytes -> bytes[0] = 0 }) }
        val crypto = app.open()
        val step = crypto.setup.beginKeepRecoveryKey(recoveryKey)!!
        damage(File(app.folder, "recovery"))
        val changed = app.snapshot()

        try {
            step.finish()
            fail("replaced a file that was changed after it was judged")
        } catch (_: IllegalStateException) {
            // Nothing is set aside or written. The new guard is deleted.
        }
        assertEquals(changed, app.snapshot())
        assertEquals(emptyMap<String, String>(), setAside(app))
        assertEquals(1, app.hardware.existing().count { it.startsWith("shk.recovery.") })
    }

    @Test
    fun keepingARecoveryKeyNeedsTheKeysOfThatKey() {
        val fresh = TestApp(temporary.newFolder())
        listOf(fresh.open(), appWithKeys().app.open()).forEach { crypto ->
            try {
                crypto.setup.beginKeepRecoveryKey(other)
                fail("kept a recovery key the app has no keys from")
            } catch (_: IllegalArgumentException) {
                // Showing it again would show the wrong words.
            }
        }
        assertEquals(emptySet<String>(), fresh.hardware.existing())
    }

    @Test
    fun aFileKeyUnderTheAppLockThatAPromptFoundDamagedIsStoredAgainAndTheAppLockIsOff() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        val lockKey = app.keyOf(KeysetName.FILE_KEY)!!
        assertEquals(HardwareKeyKind.LOCK, lockKey.kind)
        val damaged = damage(File(app.folder, "file-key"))

        // Another run, without the prompt's finding: the words change nothing.
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals(emptyList<String>(), app.store.changes)

        val crypto = app.open()
        assertEquals(TestKeys.DAMAGED_THE_SECOND_TIME, TestKeys.answersOfTwo { crypto.appLock.beginUnlock().finish() })
        assertTrue(crypto.status().needsRepair)
        assertEquals("not all keys are stored", false, crypto.setup.isStored(recoveryKey))
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
        assertEquals(true, crypto.setup.isStored(recoveryKey))

        assertEquals(listOf("~file-key", "file-key"), app.store.changes)
        assertArrayEquals(damaged, File(app.setAsideFolder, "file-key-1").readBytes())
        assertEquals(HardwareKeyKind.UNLOCKED, app.keyOf(KeysetName.FILE_KEY)?.kind)
        assertFalse("the Lock key is deleted", lockKey.alias in app.hardware.existing())
        val after = app.open()
        assertEquals(AppLockState.OFF, after.appLock.state())
        assertEverythingWorks(after, fixture)
    }

    @Test
    fun finishingTheMoveNeverRemovesADamagedFileKeyOldWithoutACopyWhenOneReadOfItFails() {
        for (n in 1..3) {
            val app = TestApp(temporary.newFolder())
            app.open().files.wrap(randomFileId, app.open().files.newFileKey())
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            val damaged = damage(File(app.folder, "file-key-old"))
            val crypto = app.open()

            // Only the nth read of file-key-old from here on fails, as a read of storage can.
            app.failOnlyRead(KeysetName.FILE_KEY_OLD, n)
            val answer = TestKeys.answerOf { crypto.setup.finishFileKeyMove(keepOld = false) }
            val copy = File(app.setAsideFolder, "file-key-old-1")
            if (answer == null) {
                assertTrue("read $n: removed only after a copy", copy.exists())
                assertArrayEquals(damaged, copy.readBytes())
                assertFalse(File(app.folder, "file-key-old").exists())
            } else {
                assertEquals("read $n", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, answer)
                assertArrayEquals("read $n: the file stays", damaged, File(app.folder, "file-key-old").readBytes())
                assertFalse("read $n: no copy", copy.exists())
            }
        }
    }

    /** One of the two is damaged, and the user gives its files up. One wrong read of the good one must not take that along. */
    @Test
    fun givingUpOneKeyNeverTakesTheOtherAlongAfterOneWrongRead() {
        val wrongReads = mapOf<String, (ByteArray) -> ByteArray>(
            "only zeros" to { ByteArray(it.size) },
            "another hardware key" to TestApp::namesAnotherHardwareKey,
        )
        val both = listOf(KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD)
        for ((damaged, good) in listOf(both, both.reversed())) for ((what, wrong) in wrongReads) for (n in 1..8) {
            val app = TestApp(temporary.newFolder())
            app.open().files.wrap(randomFileId, app.open().files.newFileKey())
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            assertTrue(File(app.folder, "record").delete())
            damage(File(app.folder, damaged.text))
            val before = File(app.folder, good.text).readBytes()
            val crypto = app.open()
            assertTrue(crypto.status().filesCanBeGivenUp)

            app.misreadOnce(good, n, wrong)
            crypto.setup.giveUpDamagedFileKeys()
            app.readsWrong = null

            val case = "${good.text}, read $n gives $what"
            assertFalse("$case: the damaged one is gone", File(app.folder, damaged.text).exists())
            assertArrayEquals("$case: the good one stays", before, File(app.folder, good.text).readBytes())
        }
    }

    @Test
    fun aDamagedFileKeyOldCanBeGivenUpButNeverOneThatOpens() {
        val app = TestApp(temporary.newFolder())
        val randomWrapped = app.open().files.wrap(randomFileId, app.open().files.newFileKey())
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val wrapped = app.open().files.wrap(fileId, app.open().files.newFileKey())
        assertFalse(app.open().status().filesCanBeGivenUp)
        try {
            app.open().setup.giveUpDamagedFileKeys()
            fail("gave up a keyset that opens")
        } catch (_: IllegalStateException) {
            // The move is only unfinished. Its keys are kept.
        }
        assertNotNull(app.open().files.unwrap(randomFileId, randomWrapped))

        val damaged = damage(File(app.folder, "file-key-old"))
        val crypto = app.open()
        assertTrue(crypto.status().filesCanBeGivenUp)
        crypto.setup.giveUpDamagedFileKeys()

        assertEquals(listOf("~file-key-old", "-file-key-old"), app.store.changes)
        assertArrayEquals(damaged, File(app.setAsideFolder, "file-key-old-1").readBytes())
        val after = app.open()
        assertFalse(after.status().filesCanBeGivenUp)
        assertTrue(after.backups.mayMakeBackup())
        assertTrue(after.appLock.canTurnOn())
        assertNotNull(after.files.unwrap(fileId, wrapped))
    }

    /**
     * The phone's Unlocked key went while files still moved to the key of
     * the words. The words come first, or a start over. Then everything
     * works but what `file-key-old` sealed, and that can be given up.
     */
    @Test
    fun aFileKeyOldWhoseHardwareKeyIsGoneCanBeGivenUpOnceTheWordsBroughtBackTheRest() {
        val ways = mapOf<String, (ShkCrypto) -> Boolean>(
            "the right words" to { it.setup.storeDerivedKeys(recoveryKey) == KeySetupResult.STORED },
            "a start over" to { it.setup.startOver(other) == StartOverResult.STORED },
        )
        for ((how, go) in ways) {
            val app = TestApp(temporary.newFolder())
            val randomWrapped = app.open().files.wrap(randomFileId, app.open().files.newFileKey())
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            val wrapped = app.open().files.wrap(fileId, app.open().files.newFileKey())
            app.hardware.lose(app.keyOf(KeysetName.FILE_KEY_OLD)!!)
            val gone = File(app.folder, "file-key-old").readBytes()
            assertTrue(how, app.open().status().let { it.keysAreMissing && it.canStartOver && !it.filesCanBeGivenUp })

            assertTrue(how, go(app.open()))

            val crypto = app.open()
            assertTrue(how, crypto.status().let { it.filesCanBeGivenUp && it.fileKeyMoveIsPending && !it.keysAreMissing && !it.filesStopEveryKey })
            assertEquals(how, BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY, TestKeys.answerOf { crypto.files.unwrap(randomFileId, randomWrapped) })
            if (how == "the right words") assertNotNull(crypto.files.unwrap(fileId, wrapped))
            val newer = crypto.files.wrap(randomFileId, crypto.files.newFileKey())
            assertFalse(how, crypto.backups.mayMakeBackup() || crypto.appLock.canTurnOn())

            crypto.setup.giveUpDamagedFileKeys()

            assertArrayEquals(how, gone, File(app.setAsideFolder, "file-key-old-1").readBytes())
            val after = app.open()
            assertFalse(how, after.status().filesCanBeGivenUp)
            assertTrue(how, after.backups.mayMakeBackup() && after.appLock.canTurnOn())
            assertNotNull(how, after.files.unwrap(randomFileId, newer))
        }
    }

    /**
     * An app whose `file-key-old` is under another Unlocked key than the
     * rest: a turn-on of the app lock that was closed left two such keys,
     * and then came a start over. Returns it with a file that only
     * `file-key-old` opens.
     */
    private fun appWithTwoUnlockedKeys(): Pair<TestApp, ByteArray> {
        val app = TestApp(temporary.newFolder())
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val crypto = app.open()
        val wrapped = crypto.files.wrap(fileId, crypto.files.newFileKey())
        crypto.appLock.beginTurnOn(crypto.setup.checkAllWords(recoveryKey)!!).cancel()
        assertTrue(File(app.folder, "record").delete())
        assertEquals(StartOverResult.STORED, app.open().setup.startOver(other))
        assertNotEquals(app.keyOf(KeysetName.FILE_KEY), app.keyOf(KeysetName.FILE_KEY_OLD))
        return app to wrapped
    }

    /** The words or a start over come first, whichever of the three is missing. */
    @Test
    fun aFileKeyOldWhoseHardwareKeyIsGoneIsNotGivenUpBeforeTheOtherKeysAreBack() {
        for (missing in listOf(KeysetName.RECORD, KeysetName.BACKUP, KeysetName.FILE_KEY)) {
            val (app, _) = appWithTwoUnlockedKeys()
            app.hardware.lose(app.keyOf(KeysetName.FILE_KEY_OLD)!!)
            assertTrue(app.open().status().filesCanBeGivenUp)
            assertTrue(File(app.folder, missing.text).delete())
            val before = app.snapshot()

            assertFalse("without $missing", app.open().status().filesCanBeGivenUp)
            assertThrows(IllegalStateException::class.java) { app.open().setup.giveUpDamagedFileKeys() }

            assertEquals("without $missing", before, app.snapshot())
        }
    }

    /** What is in memory opens its files and can be stored again. Only a new run can tell that it is lost. */
    @Test
    fun aFileKeyOldThatIsStillInMemoryIsNeverGivenUp() {
        val hurts = mapOf<String, (TestApp) -> Unit>(
            "its hardware key is gone, and the phone is full" to { app ->
                app.hardware.lose(app.keyOf(KeysetName.FILE_KEY_OLD)!!)
                app.fillPhoneFor(KeysetName.FILE_KEY_OLD)
            },
            "its file is damaged" to { app -> damage(File(app.folder, "file-key-old")) },
        )
        for ((what, hurt) in hurts) {
            val (app, wrapped) = appWithTwoUnlockedKeys()
            val crypto = app.open()
            assertNotNull(crypto.files.unwrap(fileId, wrapped))
            hurt(app)

            assertFalse(what, crypto.status().filesCanBeGivenUp)
            if (what.endsWith("full")) app.fillPhoneFor(KeysetName.FILE_KEY_OLD)
            assertThrows(what, IllegalStateException::class.java) { crypto.setup.giveUpDamagedFileKeys() }

            assertNotNull(what, crypto.files.unwrap(fileId, wrapped))
            if (what.endsWith("full")) assertNotNull("there is room again", app.open().files.unwrap(fileId, wrapped))
        }
    }

    /** The screen can show an offer that is out of date: the app may have stored the keys again since. */
    @Test
    fun givingUpStoresWhatIsOnlyInMemoryFirst() {
        val (app, wrapped) = appWithTwoUnlockedKeys()
        val crypto = app.open()
        assertNotNull(crypto.files.unwrap(fileId, wrapped))
        app.hardware.lose(app.keyOf(KeysetName.FILE_KEY_OLD)!!)

        assertThrows(IllegalStateException::class.java) { crypto.setup.giveUpDamagedFileKeys() }

        assertNotNull(app.open().files.unwrap(fileId, wrapped))
    }

    @Test
    fun aDamagedRandomFileKeyCanBeGivenUpAndTheAppCanThenBeSetUp() {
        val app = TestApp(temporary.newFolder())
        app.open().files.wrap(randomFileId, app.open().files.newFileKey())
        val damaged = damage(File(app.folder, "file-key"))
        val stuck = app.open()
        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { stuck.setup.storeDerivedKeys(recoveryKey) })
        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { stuck.files.wrap(fileId, stuck.files.newFileKey()) })
        assertTrue(stuck.status().filesCanBeGivenUp)
        assertFalse("no words can bring a random key back", stuck.status().needsRepair)

        stuck.setup.giveUpDamagedFileKeys()

        assertEquals(listOf("~file-key", "-file-key"), app.store.changes)
        assertArrayEquals(damaged, File(app.setAsideFolder, "file-key-1").readBytes())
        assertNotNull("a new file gets a new random key", app.open().files.wrap(fileId, app.open().files.newFileKey()))
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
    }

    /**
     * The file is gone, and storage cannot say that it stays gone. A key
     * that stayed in memory would seal this run's new files, and the next
     * run would have another one.
     */
    @Test
    fun aGiveUpThatFailsAfterTheFileIsGoneLeavesNoKeyThatSealsNewFiles() {
        val app = TestApp(temporary.newFolder())
        app.open().files.wrap(randomFileId, app.open().files.newFileKey())
        damage(File(app.folder, "file-key"))
        val crypto = app.open()

        app.flushFails = true
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.giveUpDamagedFileKeys() })
        assertNull("no key of a file that may be gone", app.vault.fileKeyInMemory())

        app.flushFails = false
        val wrapped = crypto.files.wrap(fileId, crypto.files.newFileKey())
        assertNotNull("a file added after it opens in the next run", app.open().files.unwrap(fileId, wrapped))
    }

    @Test
    fun aGiveUpThatCannotRemoveTheFileIsNotDoneAndCanBeTriedAgain() {
        val app = TestApp(temporary.newFolder())
        app.open().files.wrap(randomFileId, app.open().files.newFileKey())
        val damaged = damage(File(app.folder, "file-key"))
        val crypto = app.open()

        app.cannotDelete = setOf("file-key")
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.giveUpDamagedFileKeys() })
        assertArrayEquals(damaged, File(app.folder, "file-key").readBytes())
        assertTrue("the screen offers it again", crypto.status().filesCanBeGivenUp)
        assertEquals("no file is sealed by a key that storage does not hold", BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { crypto.files.wrap(fileId, crypto.files.newFileKey()) })

        app.cannotDelete = emptySet()
        crypto.setup.giveUpDamagedFileKeys()
        assertFalse(crypto.status().filesCanBeGivenUp)
        assertEquals("one copy", listOf("file-key-1"), app.setAsideFolder.list()!!.toList())
    }

    @Test
    fun aDamagedFileKeyOfAnUnfinishedSetupIsRepairedByItsWordsOrGivenUp() {
        listOf(true, false).forEach { withWords ->
            val app = TestApp(temporary.newFolder())
            val crypto = app.open()
            app.store.stopBeforeChange = 3
            try {
                crypto.setup.storeDerivedKeys(recoveryKey)
                fail("did not stop")
            } catch (_: Stopped) {
                // file-key and backup were stored, record was not.
            }
            damage(File(app.folder, "file-key"))
            val status = app.open().status()
            assertTrue(status.setupIsUnfinished)
            assertTrue("backup can prove the words", status.needsRepair)
            assertTrue(status.filesCanBeGivenUp)
            assertEquals(StartOverResult.FILE_KEYS_DAMAGED, app.open().setup.startOver(other))

            if (withWords) {
                assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
                assertEquals(listOf("~file-key", "file-key", "note", "record"), app.store.changes)
            } else {
                app.open().setup.giveUpDamagedFileKeys()
                assertEquals(StartOverResult.STORED, app.open().setup.startOver(other))
                assertEquals(other.keyId, app.open().status().keyId)
            }
            assertNull(app.keyOf(KeysetName.FILE_KEY_OLD))
            assertTrue(app.open().status().hasDerivedKeys)
        }
    }

    @Test
    fun theStatusSaysWhenNoWordsHelpBeforeTheDamagedKeysOfTheFilesAreGivenUp() {
        /** An app with a file from before its recovery key, whose setup stopped before the change [stop], or finished with null. */
        fun appWhoseSetupStoppedBefore(stop: Int?): TestApp {
            val app = TestApp(temporary.newFolder())
            app.open().files.wrap(randomFileId, app.open().files.newFileKey())
            val crypto = app.open()
            app.store.stopBeforeChange = stop
            try {
                assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
                assertNull(stop)
            } catch (_: Stopped) {
                // file-key-old is change 1, file-key 2, backup 3, the note of the recovery key 4 and record 5.
            }
            return app
        }
        val help = "the words help"
        val stopped = "no words help"
        val cases = listOf(
            Triple(1, "file-key", stopped),
            Triple(3, "file-key", stopped),
            Triple(4, "file-key", help),
            Triple(4, "file-key-old", help),
            Triple(5, "file-key", help),
            Triple(5, "file-key-old", help),
            Triple(null, "file-key", help),
            Triple(null, "file-key-old", help),
        )
        cases.forEach { (stop, damaged, expected) ->
            val case = "stopped before $stop, $damaged damaged"
            val app = appWhoseSetupStoppedBefore(stop)
            damage(File(app.folder, damaged))

            assertEquals(case, expected, if (app.open().status().filesStopEveryKey) stopped else help)
            val answer = TestKeys.answerOf { app.open().setup.storeDerivedKeys(recoveryKey) }
            assertEquals("$case: as the words then show", expected, if (answer == BlobAnswer.DAMAGED_OR_CHANGED) stopped else help)

            if (expected == stopped) {
                app.open().setup.giveUpDamagedFileKeys()
                assertFalse(case, app.open().status().filesStopEveryKey)
                assertEquals("$case, given up", KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            }
        }

        // A locked phone: nobody can tell whether backup proves the words, so they are still asked for.
        val locked = appWhoseSetupStoppedBefore(4)
        File(locked.folder, "file-key").writeBytes(ByteArray(3))
        locked.hardware.phoneLocked = true
        assertTrue(locked.open().status().filesCanBeGivenUp)
        assertFalse(locked.open().status().filesStopEveryKey)
    }

    @Test
    fun aSetAsideCopyThatCannotBeReadStopsTheGiveUpAndKeepsTheFile() {
        val app = TestApp(temporary.newFolder())
        app.open().files.wrap(randomFileId, app.open().files.newFileKey())
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        damage(File(app.folder, "file-key-old"))
        // An earlier copy is in the set-aside folder, and storage fails its read.
        app.setAsideFolder.mkdirs()
        File(app.setAsideFolder, "file-key-old-1").writeBytes(ByteArray(8))
        val before = app.snapshot()
        val files = KeysetFiles(app.folder, readFile = { file ->
            if (file.name == "file-key-old-1") throw IOException("The read stopped part way")
            file.readBytes()
        })
        val crypto = ShkCrypto(KeyVault(TestKeys.water, files, app.hardware))
        assertTrue(crypto.status().filesCanBeGivenUp)
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.giveUpDamagedFileKeys() })
        assertEquals("the damaged file stays", before, app.snapshot())
        assertEquals("nothing more is set aside", setOf("file-key-old-1"), setAside(app).keys)

        // Once the copy can be read, the give-up goes on as ever.
        app.open().setup.giveUpDamagedFileKeys()
        assertFalse(File(app.folder, "file-key-old").exists())
        assertEquals(setOf("file-key-old-1", "file-key-old-2"), setAside(app).keys)
    }

    @Test
    fun aDamagedFileKeyOfAFinishedSetupWhoseRecordCannotBeReadIsNotGivenUp() {
        val app = appWithKeys().app
        damage(File(app.folder, "file-key"))
        val before = app.snapshot()

        // The record file is there, but Android cannot read its details now: a read finds nothing.
        app.unreadable = setOf(KeysetName.RECORD)
        val crypto = app.open()
        assertEquals("the words repair this file-key", emptyList<KeysetName>(), crypto.setup.fileKeysToGiveUp())
        try {
            crypto.setup.giveUpDamagedFileKeys()
            fail("gave up the file-key of a finished setup")
        } catch (_: IllegalStateException) {
            // The record may be there.
        }
        assertEquals(before, app.snapshot())
    }

    @Test
    fun aDamagedFileKeyOfAFinishedSetupIsNeverGivenUp() {
        val app = appWithKeys().app
        damage(File(app.folder, "file-key"))
        val status = app.open().status()
        assertFalse(status.filesCanBeGivenUp)
        assertTrue("the words repair it", status.needsRepair)
        try {
            app.open().setup.giveUpDamagedFileKeys()
            fail("gave up the file-key of a finished setup")
        } catch (_: IllegalStateException) {
            // The app could never make a file-key again.
        }
        assertNotNull(File(app.folder, "file-key").takeIf { it.isFile })
    }
}
