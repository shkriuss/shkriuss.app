package app.shkriuss.core.crypto

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The move from a random `file-key` key to a derived one, stopped in the
 * middle and continued (item 7 of "What the tests must cover" in
 * crypto-design.md). The rows of a real app are sealed again through
 * `RecordWriter`. That comes with the first app that stores files. Here
 * the rows are a map in the test.
 */
class FileKeyMoveTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val recoveryKey = TestKeys.vectorRecoveryKey()
    private val otherRecoveryKey = RecoveryKey.ofBytes(ByteArray(32) { (it + 100).toByte() })
    private val fileIds = listOf(
        "00000000-0000-4000-8000-000000000001",
        "00000000-0000-4000-8000-000000000002",
        "00000000-0000-4000-8000-000000000003",
    )

    /** An app with no recovery key that already has files: the encrypted file and its wrapped key, by file ID. */
    private class Files(val encrypted: Map<String, ByteArray>, val wrapped: MutableMap<String, ByteArray>)

    private fun appWithFiles(): Pair<TestApp, Files> {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        val encrypted = mutableMapOf<String, ByteArray>()
        val wrapped = mutableMapOf<String, ByteArray>()
        fileIds.forEach { id ->
            val key = crypto.files.newFileKey()
            encrypted[id] = TestKeys.encryptFile(key, id, "the file $id".toByteArray())
            wrapped[id] = crypto.files.wrap(id, key)
        }
        return app to Files(encrypted, wrapped)
    }

    private fun assertEveryFileOpens(crypto: ShkCrypto, files: Files) = fileIds.forEach { id ->
        val key = crypto.files.unwrap(id, files.wrapped.getValue(id))
        assertArrayEquals("the file $id".toByteArray(), TestKeys.decryptFile(key, id, files.encrypted.getValue(id)))
    }

    @Test
    fun addingFilesNeedsNoRecoveryKey() {
        val (app, files) = appWithFiles()
        val crypto = app.open()
        assertEveryFileOpens(crypto, files)
        assertFalse(crypto.status().hasDerivedKeys)
        assertNull(app.keyOf(KeysetName.RECORD))
        assertEquals(HardwareKeyKind.UNLOCKED, app.keyOf(KeysetName.FILE_KEY)?.kind)
        // A file key sealed by a key that exists only on this phone must never leave it.
        assertFalse(crypto.backups.mayMakeBackup())
        assertFalse(crypto.appLock.canTurnOn())
    }

    @Test
    fun theWholeMoveWithoutAStop() {
        val (app, files) = appWithFiles()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals(listOf("file-key-old", "file-key", "backup", "note", "record"), app.store.changes)

        // The old keyset opens what it sealed. New file keys are sealed by the derived key.
        val crypto = app.open()
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertEveryFileOpens(crypto, files)
        assertFalse(crypto.backups.mayMakeBackup())
        assertFalse(crypto.appLock.canTurnOn())
        assertEquals(recoveryKey.keyId, SealedBlobs.keyIdOf(BlobKind.WRAPPED_FILE_KEY, crypto.files.wrap(fileIds[0], crypto.files.newFileKey())))

        // Seal every row again. This can stop and go on later.
        fileIds.take(2).forEach { id -> files.wrapped[id] = crypto.files.sealAgain(id, files.wrapped.getValue(id)) }
        val later = app.open()
        assertEveryFileOpens(later, files)
        val left = fileIds.filterNot { later.files.isSealedByCurrentKey(files.wrapped.getValue(it)) }
        assertEquals(listOf(fileIds[2]), left)
        val oldWrapped = files.wrapped.getValue(fileIds[2])
        left.forEach { id -> files.wrapped[id] = later.files.sealAgain(id, files.wrapped.getValue(id)) }

        // When no row is left, file-key-old is deleted.
        later.setup.finishFileKeyMove(keepOld = false)
        val done = app.open()
        assertFalse(done.setup.fileKeyMoveIsPending())
        assertNull(app.keyOf(KeysetName.FILE_KEY_OLD))
        assertNull("no damaged file needs it", app.keyOf(KeysetName.FILE_KEY_KEPT))
        assertEveryFileOpens(done, files)
        assertTrue(done.backups.mayMakeBackup())
        assertTrue(done.appLock.canTurnOn())
        fileIds.forEach { id ->
            assertEquals(recoveryKey.keyId, SealedBlobs.keyIdOf(BlobKind.WRAPPED_FILE_KEY, files.wrapped.getValue(id)))
        }
        // What only the old keyset sealed does not open any more.
        assertEquals(BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY, TestKeys.answerOf { done.files.unwrap(fileIds[2], oldWrapped) })
    }

    @Test
    fun stoppedBeforeEachChangeAndContinuedWithTheSameWords() {
        (1..5).forEach { stopBefore ->
            val (app, files) = appWithFiles()
            val crypto = app.open()
            app.store.stopBeforeChange = stopBefore
            try {
                crypto.setup.storeDerivedKeys(recoveryKey)
                fail("did not stop")
            } catch (_: Stopped) {
                // The app was killed here.
            }

            // Stopped: the app has no derived keys yet, and every file still opens.
            val stopped = app.open()
            assertFalse("stop $stopBefore", stopped.status().hasDerivedKeys)
            assertEveryFileOpens(stopped, files)
            assertFalse(stopped.backups.mayMakeBackup())
            val oldAfterStop = app.snapshot()["file-key-old"]

            // A file added now is sealed by whatever file-key holds at this moment.
            val addedId = "00000000-0000-4000-8000-0000000000aa"
            val addedKey = stopped.files.newFileKey()
            val addedWrapped = stopped.files.wrap(addedId, addedKey)

            // The same words finish the setup. Each step can be done twice without harm.
            assertEquals("stop $stopBefore", KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            val continued = app.open()
            assertTrue(continued.status().hasDerivedKeys)
            assertTrue(continued.setup.fileKeyMoveIsPending())
            assertEveryFileOpens(continued, files)
            assertTrue(TestKeys.derived(recoveryKey).fileKey.equalsKeyset((app.vault.look(KeysetName.FILE_KEY) as Stored.Open).keyset))
            // file-key-old is never written again: it still holds the random keyset.
            if (oldAfterStop != null) assertEquals(oldAfterStop, app.snapshot()["file-key-old"])
            // The file that was added in between opens too.
            val added = TestKeys.encryptFile(addedKey, addedId, "added".toByteArray())
            assertArrayEquals("added".toByteArray(), TestKeys.decryptFile(continued.files.unwrap(addedId, addedWrapped), addedId, added))
        }
    }

    /** The caller tells the user that the phone may be full. The answer of keys that cannot be used would name the recovery key. */
    @Test
    fun aFirstFileKeyThatCannotBeStoredIsAStorageErrorAndNoAnswerAboutKeys() {
        val refusals = listOf<Pair<String, (TestApp) -> Unit>>(
            "a full phone" to { it.fillPhoneFor(KeysetName.FILE_KEY) },
            "a folder that is not flushed" to { it.flushFails = true },
        )
        refusals.forEach { (what, refuse) ->
            val app = TestApp(temporary.newFolder())
            val crypto = app.open()

            refuse(app)
            val failed = assertThrows(what, IOException::class.java) { crypto.files.wrap(fileIds.first(), crypto.files.newFileKey()) }

            assertFalse(what, failed is BlobException)
            assertNull("$what: nothing in memory seals a file now", app.vault.fileKeyInMemory())
            app.flushFails = false
            val key = crypto.files.newFileKey()
            val wrapped = crypto.files.wrap(fileIds.first(), key)
            val file = TestKeys.encryptFile(key, fileIds.first(), "added".toByteArray())
            assertArrayEquals(what, "added".toByteArray(), TestKeys.decryptFile(app.open().files.unwrap(fileIds.first(), wrapped), fileIds.first(), file))
        }
    }

    @Test
    fun aFirstFileKeyThatCannotBeMadeNowIsTheAnswerAboutKeys() {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        app.hardware.phoneLocked = true

        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.files.wrap(fileIds.first(), crypto.files.newFileKey()) })
    }

    @Test
    fun aFullPhoneAtEachWriteOfTheSetupIsReportedAndTheSameWordsFinishIt() {
        listOf(KeysetName.FILE_KEY_OLD, KeysetName.FILE_KEY, KeysetName.BACKUP, KeysetName.RECORD).forEach { name ->
            val (app, files) = appWithFiles()
            val crypto = app.open()
            assertEveryFileOpens(crypto, files)

            app.fillPhoneFor(name)
            assertEquals(name.text, BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.storeDerivedKeys(recoveryKey) })

            assertFalse("${name.text}: it does not look set up", crypto.status().hasDerivedKeys)
            assertNull(name.text, app.keyOf(name).takeIf { name != KeysetName.FILE_KEY })
            assertEveryFileOpens(crypto, files)
            assertEveryFileOpens(app.open(), files)
            // In the same run too: the user tries again once there is room.
            assertEquals(name.text, KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
            assertTrue(app.open().status().hasDerivedKeys)
            assertEveryFileOpens(app.open(), files)
        }
    }

    /**
     * Each write puts its new file in place, and storage cannot say that it
     * stays. The old file-key must not stay in memory: the move would take
     * it for the current one, find nothing to seal again, and delete the
     * only keyset that opens the files.
     */
    @Test
    fun aSetupWhoseWritesFailAfterTheirRenameLeavesNoOldKeyInMemory() {
        val (app, files) = appWithFiles()
        val crypto = app.open()
        app.flushFails = true
        repeat(4) { write ->
            assertEveryFileOpens(crypto, files)
            assertEquals("write $write", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.storeDerivedKeys(recoveryKey) })
            assertNull("write $write: the keysets left memory", app.vault.fileKeyInMemory())
        }

        assertTrue("record is there, whatever the last answer was", crypto.status().hasDerivedKeys)
        fileIds.forEach { id -> assertFalse("sealed by the old key", crypto.files.isSealedByCurrentKey(files.wrapped.getValue(id))) }
        assertEveryFileOpens(crypto, files)
        assertEveryFileOpens(app.open(), files)
    }

    @Test
    fun aMoveWhoseOldKeysetCannotBeRemovedNowIsStillPending() {
        val (app, files) = appWithFiles()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val crypto = app.open()
        fileIds.forEach { id -> files.wrapped[id] = crypto.files.sealAgain(id, files.wrapped.getValue(id)) }

        app.cannotDelete = setOf("file-key-old")
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.finishFileKeyMove(keepOld = false) })

        assertNull("the keysets left memory", app.vault.fileKeyInMemory())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertFalse(crypto.backups.mayMakeBackup())
        assertFalse(crypto.appLock.canTurnOn())
        assertEveryFileOpens(crypto, files)

        app.cannotDelete = emptySet()
        crypto.setup.finishFileKeyMove(keepOld = false)
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEveryFileOpens(crypto, files)
    }

    @Test
    fun doingTheSetupTwiceChangesNothing() {
        val (app, files) = appWithFiles()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val before = app.snapshot()

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals(emptyList<String>(), app.store.changes)
        assertEquals(before, app.snapshot())
        assertEveryFileOpens(app.open(), files)
    }

    @Test
    fun aSetupThatStoredADerivedKeysetIsNotFinishedByADifferentRecoveryKey() {
        val other = RecoveryKey.ofBytes(ByteArray(32) { 0x42 })
        (3..5).forEach { stopBefore ->
            val (app, files) = appWithFiles()
            val crypto = app.open()
            app.store.stopBeforeChange = stopBefore
            try {
                crypto.setup.storeDerivedKeys(recoveryKey)
                fail("did not stop")
            } catch (_: Stopped) {
                // The app was killed here: file-key is already derived from the first key.
            }
            // A file added now is sealed by a key of the first recovery key.
            val addedId = "00000000-0000-4000-8000-0000000000aa"
            val addedKey = app.open().files.newFileKey()
            val addedWrapped = app.open().files.wrap(addedId, addedKey)
            val before = app.snapshot()

            assertEquals("stop $stopBefore", KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(other))
            assertEquals("nothing was stored, stop $stopBefore", before, app.snapshot())
            assertEquals(emptyList<String>(), app.store.changes)
            assertFalse(app.open().status().hasDerivedKeys)

            // The first words still finish it, and nothing was lost.
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            val finished = app.open()
            assertEveryFileOpens(finished, files)
            val added = TestKeys.encryptFile(addedKey, addedId, "added".toByteArray())
            assertArrayEquals("added".toByteArray(), TestKeys.decryptFile(finished.files.unwrap(addedId, addedWrapped), addedId, added))
        }
    }

    @Test
    fun aSetupThatStoredNoDerivedKeysetYetCanBeFinishedByOtherWords() {
        // Stopped after file-key-old, before file-key: nothing of the first key is stored.
        // file-key is still the random keyset that file-key-old holds too.
        val other = RecoveryKey.ofBytes(ByteArray(32) { 0x42 })
        val (app, files) = appWithFiles()
        val crypto = app.open()
        app.store.stopBeforeChange = 2
        try {
            crypto.setup.storeDerivedKeys(recoveryKey)
            fail("did not stop")
        } catch (_: Stopped) {
            // The app was killed here.
        }
        val oldBefore = app.snapshot().getValue("file-key-old")

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(other))
        assertEquals(listOf("file-key", "backup", "note", "record"), app.store.changes)
        assertEquals("file-key-old is never written again", oldBefore, app.snapshot().getValue("file-key-old"))
        val after = app.open()
        assertEquals(other.keyId, after.status().keyId)
        assertEveryFileOpens(after, files)
        // Now the app has its keys, and the first words are a different recovery key.
        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(recoveryKey))
    }

    @Test
    fun aRandomKeyFileThatAndroidCannotReadNowIsNeverWrittenOver() {
        val (app, files) = appWithFiles()
        val before = app.snapshot()
        // The file is there, but Android cannot read its details now: a read finds nothing.
        app.unreadable = setOf(KeysetName.FILE_KEY)

        val crypto = app.open()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.storeDerivedKeys(recoveryKey) })
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.files.wrap(fileIds[0], crypto.files.newFileKey()) })
        assertEquals("nothing is written", emptyList<String>(), app.store.changes)
        assertEquals(before, app.snapshot())

        // Once Android can read it again, the words move the files as ever.
        app.unreadable = emptySet()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEveryFileOpens(app.open(), files)
    }

    @Test
    fun anOldFileKeyFileThatAndroidCannotLookAtKeepsTheMovePendingAndItsKey() {
        val (app, files) = appWithFiles()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val before = app.snapshot()
        val keysBefore = app.hardware.existing()

        // The file is there, but Android cannot read its details now: a read finds nothing.
        app.unreadable = setOf(KeysetName.FILE_KEY_OLD)
        val crypto = app.open()
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertTrue(crypto.status().fileKeyMoveIsPending)
        assertFalse("its file keys may still be sealed by a key that only this phone has", crypto.backups.mayMakeBackup())
        assertFalse(crypto.appLock.canTurnOn())
        try {
            crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId))
            fail("turned the app lock on while file-key-old may still be there")
        } catch (_: IllegalStateException) {
            // Turning it on would delete the hardware key that wraps file-key-old.
        }
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.finishFileKeyMove(keepOld = false) })
        assertEquals("nothing is written", emptyList<String>(), app.store.changes)
        assertEquals(before, app.snapshot())
        assertEquals("no hardware key is deleted", keysBefore, app.hardware.existing())

        // Once Android can read it again, every file opens, and the move goes on as ever.
        app.unreadable = emptySet()
        val later = app.open()
        assertEveryFileOpens(later, files)
        fileIds.forEach { id -> files.wrapped[id] = later.files.sealAgain(id, files.wrapped.getValue(id)) }
        later.setup.finishFileKeyMove(keepOld = false)
        val done = app.open()
        assertEveryFileOpens(done, files)
        assertTrue(done.appLock.canTurnOn())
    }

    @Test
    fun theMoveIsNotFinishedWhileTheRecordFileCannotBeRead() {
        val (app, _) = appWithFiles()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val crypto = app.open()
        val before = app.snapshot()

        // Every read of record fails, as a read of storage can. The answer is "try again", not a crash.
        app.readFails = { it == KeysetName.RECORD }
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.finishFileKeyMove(keepOld = false) })
        assertEquals("nothing is written", before, app.snapshot())

        app.readFails = null
        crypto.setup.finishFileKeyMove(keepOld = false)
        assertFalse(app.open().setup.fileKeyMoveIsPending())
    }

    @Test
    fun noRandomFileKeyIsMadeWhileARecordThatAndroidCannotLookAtMayBeThere() {
        val app = TestApp(temporary.newFolder())
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))

        // file-key is gone. record is there, but Android cannot read its details now: a read finds nothing.
        assertTrue(File(app.folder, "file-key").delete())
        app.unreadable = setOf(KeysetName.RECORD)
        val crypto = app.open()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.files.wrap(fileIds[0], crypto.files.newFileKey()) })
        assertEquals("a random key could never come back from the words", emptyList<String>(), app.store.changes)
        assertFalse(File(app.folder, "file-key").exists())
    }

    @Test
    fun withoutARandomKeyNoFileKeyOldIsMade() {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        app.store.stopBeforeChange = 2
        try {
            crypto.setup.storeDerivedKeys(recoveryKey)
            fail("did not stop")
        } catch (_: Stopped) {
            // Stopped after file-key, which is already the derived keyset.
        }
        assertEquals(listOf("file-key"), app.store.changes)

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals(listOf("backup", "note", "record"), app.store.changes)
        assertNull(app.keyOf(KeysetName.FILE_KEY_OLD))
        assertFalse(app.open().setup.fileKeyMoveIsPending())
    }

    @Test
    fun aFileKeyOfAnAbandonedSetupBecomesTheOldOne() {
        // No random key, a stop right after file-key, and then other words. No file-key-old
        // exists yet, so the stored file-key is kept as file-key-old and nothing is lost.
        val other = RecoveryKey.ofBytes(ByteArray(32) { 0x42 })
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        app.store.stopBeforeChange = 2
        try {
            crypto.setup.storeDerivedKeys(recoveryKey)
            fail("did not stop")
        } catch (_: Stopped) {
            // Stopped after file-key.
        }
        val id = fileIds[0]
        val key = app.open().files.newFileKey()
        val wrapped = app.open().files.wrap(id, key)
        assertEquals(recoveryKey.keyId, SealedBlobs.keyIdOf(BlobKind.WRAPPED_FILE_KEY, wrapped))

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(other))
        assertEquals(listOf("file-key-old", "file-key", "backup", "note", "record"), app.store.changes)
        val after = app.open()
        assertTrue(after.setup.fileKeyMoveIsPending())
        assertEquals(other.keyId, after.status().keyId)
        val file = TestKeys.encryptFile(key, id, "kept".toByteArray())
        assertArrayEquals("kept".toByteArray(), TestKeys.decryptFile(after.files.unwrap(id, wrapped), id, file))
    }

    /**
     * An app whose move is done but for its end, while a damaged database
     * file is put aside. The rows of that file cannot be sealed again:
     * [Files.wrapped] is what they hold.
     */
    private fun appWithADamagedFileAside(): Pair<TestApp, Files> = appWithFiles().also { (app, _) ->
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
    }

    /** Checks that `file-key-kept` opens every file whose row is in the damaged file. */
    private fun assertTheKeptKeysetOpens(app: TestApp, files: Files) {
        app.open()
        val kept = (app.vault.look(KeysetName.FILE_KEY_KEPT) as Stored.Open).keyset
        fileIds.forEach { id ->
            val plain = SealedBlobs.open(BlobKind.WRAPPED_FILE_KEY, kept, AssociatedData.forId(BlobKind.WRAPPED_FILE_KEY, id), files.wrapped.getValue(id))
            val key = FileKey(KeysetCodec.parse(plain, KeysetType.STREAMING, exactCount = 1))
            assertArrayEquals("the file $id".toByteArray(), TestKeys.decryptFile(key, id, files.encrypted.getValue(id)))
        }
    }

    @Test
    fun theOldKeysetIsKeptForADamagedFileAndTheMoveIsDone() {
        val (app, files) = appWithADamagedFileAside()

        app.open().setup.finishFileKeyMove(keepOld = true)

        assertEquals("kept before it is removed", listOf("file-key-kept", "-file-key-old"), app.store.changes)
        assertTheKeptKeysetOpens(app, files)
        val done = app.open()
        assertFalse(done.setup.fileKeyMoveIsPending())
        assertTrue(done.backups.mayMakeBackup())
        assertTrue(done.appLock.canTurnOn())
        assertEquals(HardwareKeyKind.UNLOCKED, app.keyOf(KeysetName.FILE_KEY_KEPT)?.kind)
        // The app itself never uses it: a row that comes back with such a key is not one of its own.
        assertEquals(BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY, TestKeys.answerOf { done.files.unwrap(fileIds[0], files.wrapped.getValue(fileIds[0])) })
        // A new recovery key avoids its key IDs, as those of every stored keyset.
        val kept = (app.vault.look(KeysetName.FILE_KEY_KEPT) as Stored.Open).keyset
        assertTrue(app.vault.locked { KeySetup(app.vault).knownKeyIds() }.containsAll(KeysetCodec.keyIds(kept)))
    }

    @Test
    fun aStopWhileTheOldKeysetIsKeptLosesNoKey() {
        (1..2).forEach { stopBefore ->
            val (app, files) = appWithADamagedFileAside()
            val crypto = app.open()
            app.store.stopBeforeChange = stopBefore
            try {
                crypto.setup.finishFileKeyMove(keepOld = true)
                fail("did not stop")
            } catch (_: Stopped) {
                // The app was killed here.
            }
            assertTrue("stop $stopBefore", app.open().setup.fileKeyMoveIsPending())
            assertEveryFileOpens(app.open(), files)

            app.open().setup.finishFileKeyMove(keepOld = true)

            assertFalse(app.open().setup.fileKeyMoveIsPending())
            assertTheKeptKeysetOpens(app, files)
        }
    }

    /** Its file, or its hardware key, went away while the app runs. */
    @Test
    fun anOldKeysetThatIsOnlyInMemoryIsKeptForADamagedFileToo() {
        val losses = mapOf<String, (TestApp) -> Unit>(
            "its file" to { assertTrue(File(it.folder, "file-key-old").delete()) },
            "its hardware key" to { it.hardware.lose(it.keyOf(KeysetName.FILE_KEY_OLD)!!) },
        )
        for ((what, lose) in losses) {
            val (app, files) = appWithADamagedFileAside()
            val crypto = app.open()
            assertEveryFileOpens(crypto, files)
            lose(app)
            app.fillPhoneFor(KeysetName.FILE_KEY_OLD)

            assertEquals(what, BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.finishFileKeyMove(keepOld = true) })
            assertTrue("$what, on a full phone", crypto.setup.fileKeyMoveIsPending())

            crypto.setup.finishFileKeyMove(keepOld = true)
            assertTheKeptKeysetOpens(app, files)
            assertFalse(what, app.open().setup.fileKeyMoveIsPending())
        }
    }

    /** What the end of the move removed was in memory too. If it came back, the move would never end. */
    @Test
    fun anOldKeysetThatTheEndOfTheMoveRemovedStaysAway() {
        for (keepOld in listOf(false, true)) {
            val (app, files) = appWithADamagedFileAside()
            val crypto = app.open()
            assertEveryFileOpens(crypto, files)

            crypto.setup.finishFileKeyMove(keepOld)
            assertFalse(crypto.status().fileKeyMoveIsPending)

            assertFalse(app.open().setup.fileKeyMoveIsPending())
        }
    }

    @Test
    fun theKeptKeysetOnlyGainsKeys() {
        val (app, files) = appWithADamagedFileAside()
        app.open().setup.finishFileKeyMove(keepOld = true)
        val other = KeysetCodec.newRandom(KeysetType.SEALING)
        val key = checkNotNull(app.keyOf(KeysetName.FILE_KEY_KEPT))
        app.vault.wrapAndStore(KeysetName.FILE_KEY_OLD, other, key)

        app.open().setup.finishFileKeyMove(keepOld = true)

        assertTheKeptKeysetOpens(app, files)
        val kept = (app.vault.look(KeysetName.FILE_KEY_KEPT) as Stored.Open).keyset
        assertTrue(KeysetCodec.keyIds(kept).containsAll(KeysetCodec.keyIds(other)))
        assertEquals(2, kept.size())
    }

    /** Stops [change] before its write number [before], as if the app was killed there. */
    private fun stopBefore(app: TestApp, before: Int, change: (KeySetup) -> Unit) {
        app.open()
        app.store.stopBeforeChange = before
        try {
            app.vault.locked { change(KeySetup(app.vault)) }
            fail("did not stop")
        } catch (_: Stopped) {
            // The app was killed here.
        }
    }

    private fun idsOf(app: TestApp, name: KeysetName): Set<KeyId> =
        KeysetCodec.keyIds((app.vault.look(name) as Stored.Open).keyset).toSet()

    /**
     * Two setups that stopped, and then the first words again: now
     * `file-key-old` also holds the key that `file-key` holds. Kept, that
     * key would open every file without the prompt of the app lock.
     */
    @Test
    fun theKeptKeysetNeverHoldsAKeyThatIsInUse() {
        val (app, files) = appWithFiles()
        stopBefore(app, 4) { it.storeDerivedKeys(recoveryKey) }
        stopBefore(app, 2) { it.startOver(otherRecoveryKey) }
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val inUse = idsOf(app, KeysetName.FILE_KEY)
        assertTrue("the state of this test", idsOf(app, KeysetName.FILE_KEY_OLD).containsAll(inUse))

        app.open().setup.finishFileKeyMove(keepOld = true)

        assertTheKeptKeysetOpens(app, files)
        assertEquals(emptySet<KeyId>(), idsOf(app, KeysetName.FILE_KEY_KEPT) intersect inUse)
    }

    @Test
    fun theKeptKeysetStillOpensItsFilesWhenItsPrimaryWasInUse() {
        val app = TestApp(temporary.newFolder())
        stopBefore(app, 3) { it.storeDerivedKeys(recoveryKey) }
        stopBefore(app, 3) { it.startOver(otherRecoveryKey) }
        val crypto = app.open()
        val wrapped = fileIds.associateWith { crypto.files.wrap(it, crypto.files.newFileKey()) }
        assertEquals(StartOverResult.STORED, app.open().setup.startOver(recoveryKey))
        val inUse = idsOf(app, KeysetName.FILE_KEY)
        val old = (app.vault.look(KeysetName.FILE_KEY_OLD) as Stored.Open).keyset
        assertEquals("the state of this test", inUse, setOf(KeysetCodec.primaryId(old)))

        app.open().setup.finishFileKeyMove(keepOld = true)

        app.open()
        val kept = (app.vault.look(KeysetName.FILE_KEY_KEPT) as Stored.Open).keyset
        assertEquals(KeysetCodec.keyIds(old).toSet() - inUse, KeysetCodec.keyIds(kept).toSet())
        wrapped.forEach { (id, blob) ->
            SealedBlobs.open(BlobKind.WRAPPED_FILE_KEY, kept, AssociatedData.forId(BlobKind.WRAPPED_FILE_KEY, id), blob)
        }
    }

    @Test
    fun nothingIsKeptIfEveryOldKeyIsInUse() {
        val app = TestApp(temporary.newFolder())
        stopBefore(app, 3) { it.storeDerivedKeys(recoveryKey) }
        stopBefore(app, 2) { it.startOver(otherRecoveryKey) }
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals("the state of this test", idsOf(app, KeysetName.FILE_KEY), idsOf(app, KeysetName.FILE_KEY_OLD))

        app.open().setup.finishFileKeyMove(keepOld = true)

        assertEquals(listOf("-file-key-old"), app.store.changes)
        assertNull(app.keyOf(KeysetName.FILE_KEY_KEPT))
    }

    /** Which keys are in use cannot be told then, so none may be kept yet. The words repair it. */
    @Test
    fun aDamagedFileKeyKeysetKeepsTheMovePendingUntilTheWordsRepairIt() {
        val (app, files) = appWithADamagedFileAside()
        damage(app, KeysetName.FILE_KEY)
        val before = app.snapshot()

        val crypto = app.open()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.finishFileKeyMove(keepOld = true) })
        assertEquals("nothing is written", before, app.snapshot())

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        app.open().setup.finishFileKeyMove(keepOld = true)
        assertTheKeptKeysetOpens(app, files)
        assertFalse(app.open().setup.fileKeyMoveIsPending())
    }

    @Test
    fun aKeptKeysetThatHoldsAnotherKeyUnderTheSameIdKeepsTheMovePending() {
        val (app, files) = appWithADamagedFileAside()
        val old = (app.also { it.open() }.vault.look(KeysetName.FILE_KEY_OLD) as Stored.Open)
        val other = TestKeys.sealingKeysetWithId(KeysetCodec.primaryId(old.keyset).value)
        app.vault.wrapAndStore(KeysetName.FILE_KEY_KEPT, other, old.key)
        val before = app.snapshot()

        val crypto = app.open()
        try {
            crypto.setup.finishFileKeyMove(keepOld = true)
            fail("One ID cannot stand for two keys")
        } catch (_: IllegalStateException) {
            // Expected.
        }

        assertEquals("nothing is written", before, app.snapshot())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertEveryFileOpens(crypto, files)
    }

    @Test
    fun aKeptKeysetThatIsDamagedIsCopiedAsideBeforeTheNextOneTakesItsPlace() {
        val (app, files) = appWithADamagedFileAside()
        val old = (app.also { it.open() }.vault.look(KeysetName.FILE_KEY_OLD) as Stored.Open)
        app.vault.wrapAndStore(KeysetName.FILE_KEY_KEPT, KeysetCodec.newRandom(KeysetType.SEALING), old.key)
        val damaged = damage(app, KeysetName.FILE_KEY_KEPT)

        app.open().setup.finishFileKeyMove(keepOld = true)

        assertEquals(listOf("~file-key-kept", "file-key-kept", "-file-key-old"), app.store.changes)
        assertArrayEquals(damaged, File(app.setAsideFolder, "file-key-kept-1").readBytes())
        assertTheKeptKeysetOpens(app, files)
    }

    @Test
    fun aKeptKeysetThatAndroidCannotLookAtNowKeepsTheMovePending() {
        val (app, files) = appWithADamagedFileAside()
        val before = app.snapshot()
        app.unreadable = setOf(KeysetName.FILE_KEY_KEPT)

        val crypto = app.open()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.finishFileKeyMove(keepOld = true) })

        assertEquals("nothing is written", before, app.snapshot())
        app.unreadable = emptySet()
        app.open().setup.finishFileKeyMove(keepOld = true)
        assertTheKeptKeysetOpens(app, files)
    }

    @Test
    fun theKeptKeysetGoesOnItsOwn() {
        val (app, _) = appWithADamagedFileAside()
        app.open().setup.finishFileKeyMove(keepOld = true)
        val before = app.snapshot()

        app.open().setup.deleteKeptFileKeys()

        assertEquals(listOf("-file-key-kept"), app.store.changes)
        assertEquals(before - "file-key-kept", app.snapshot())
        // Without one, nothing happens: every start asks.
        app.open().setup.deleteKeptFileKeys()
        assertEquals(emptyList<String>(), app.store.changes)
    }

    @Test
    fun theAppLockTakesTheKeptKeysetToItsNewKey() {
        val (app, files) = appWithADamagedFileAside()
        app.open().setup.finishFileKeyMove(keepOld = true)

        app.open().appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()

        assertEquals(HardwareKeyRef(HardwareKeyKind.UNLOCKED, 2), app.keyOf(KeysetName.FILE_KEY_KEPT))
        assertFalse("the key from before is gone", "shk.unlocked.1" in app.hardware.existing())
        assertTheKeptKeysetOpens(app, files)
    }

    @Test
    fun deletingTheKeptKeysetLocksNothing() {
        val (app, _) = appWithADamagedFileAside()
        app.open().setup.finishFileKeyMove(keepOld = true)
        val crypto = app.open()
        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()
        assertFalse(crypto.appLock.isLocked())

        crypto.setup.deleteKeptFileKeys()

        assertNull(app.keyOf(KeysetName.FILE_KEY_KEPT))
        assertFalse("the file keys are still in memory", crypto.appLock.isLocked())
    }

    @Test
    fun aKeptKeysetThatCannotBeDeletedNowIsReportedAndLocksNothing() {
        val (app, _) = appWithADamagedFileAside()
        app.open().setup.finishFileKeyMove(keepOld = true)
        val crypto = app.open()
        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()

        app.cannotDelete = setOf("file-key-kept")
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.deleteKeptFileKeys() })
        assertFalse("the file keys are still in memory", crypto.appLock.isLocked())

        app.cannotDelete = emptySet()
        app.open().setup.deleteKeptFileKeys()
        assertNull("the next start tries again", app.keyOf(KeysetName.FILE_KEY_KEPT))
    }

    @Test
    fun aDamagedKeptKeysetDoesNotHoldTheAppLockBack() {
        val (app, _) = appWithADamagedFileAside()
        app.open().setup.finishFileKeyMove(keepOld = true)
        val damaged = damage(app, KeysetName.FILE_KEY_KEPT)

        val crypto = app.open()
        crypto.appLock.beginTurnOn(WordsProof(recoveryKey.keyId)).finish()

        assertEquals(AppLockState.ON, crypto.appLock.state())
        assertArrayEquals("its bytes stay", damaged, File(app.setAsideFolder, "file-key-kept-1").readBytes())
        assertFalse("no file names the key from before, so it is gone", "shk.unlocked.1" in app.hardware.existing())
    }

    /** Changes the last byte of the file of [name], which its hardware key then refuses. Returns its bytes. */
    private fun damage(app: TestApp, name: KeysetName): ByteArray {
        val file = File(app.folder, name.text)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        return file.readBytes()
    }
}
