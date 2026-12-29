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
 * Keyset files that are missing after a finished setup (item 10 of "What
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
    private val otherFileId = "1f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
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
        val canStartOver get() = (unfinished || !lacks(KeysetName.RECORD)) && !kept && !(locked && !lacks(KeysetName.FILE_KEY))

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
        val old = listOf("record", "backup").associateWith { File(phone.app.folder, it).takeIf(File::exists)?.readBytes() }

        val result = crypto.setup.startOver(other)

        if (!case.canStartOver) {
            assertEquals("$case", StartOverResult.NOT_OFFERED, result)
            assertEquals("$case: nothing is written", before, phone.app.snapshot())
            return@forEach
        }
        assertEquals("$case", StartOverResult.STORED, result)
        val after = opened(phone)
        assertEquals("$case", other.keyId, after.statusForSetup().keyId)
        assertFalse("$case", after.status().setupIsUnfinished || after.status().keysAreMissing)
        assertEquals("$case", !case.lacks(KeysetName.FILE_KEY) || case.moving, fileOpens(phone, after))
        old.forEach { (name, bytes) ->
            val setAside = File(phone.app.setAsideFolder, "$name-1")
            if (bytes == null) assertFalse("$case: $name", setAside.exists()) else assertArrayEquals("$case: $name", bytes, setAside.readBytes())
        }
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

        val noted = appWith(KeysetName.RECORD, listOf(KeysetName.FILE_KEY, KeysetName.BACKUP))
        assertTrue("the note can prove them", noted.open().status().let { it.keysAreMissing && it.needsRepair })
        assertEquals(KeySetupResult.STORED, noted.open().setup.storeDerivedKeys(recoveryKey))
        assertFalse(noted.open().status().let { it.keysAreMissing || it.needsRepair })

        val unproven = appWith(KeysetName.RECORD, listOf(KeysetName.FILE_KEY, KeysetName.BACKUP))
        assertTrue(unproven.note.delete())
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

    @Test
    fun aBackupThatOpensProvesTheWordsOfALockedAppWithNoNoteWithoutAnUnlock() {
        val phone = phone(Case(kept = false, locked = true, moving = false, noted = false, missing = setOf(KeysetName.RECORD)))

        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, phone.app.open().setup.storeDerivedKeys(other))
        assertEquals(KeySetupResult.STORED, phone.app.open().setup.storeDerivedKeys(recoveryKey))
        assertTrue(fileOpens(phone, opened(phone)))
    }

    /** The keys kept for a damaged database are there only after a finished setup. */
    @Test
    fun keptFileKeysAloneShowThatTheAppHadARecoveryKey() {
        val phone = phone(Case(kept = false, locked = false, moving = true, noted = false, missing = emptySet()))
        phone.app.open().setup.finishFileKeyMove(keepOld = true)
        derivedFiles.forEach { assertTrue(File(phone.app.folder, it.text).delete()) }
        // The start of finishFileKeyMove wrote a note, because record was there.
        assertTrue(phone.app.note.delete())
        assertEquals(listOf("file-key-kept"), phone.app.folder.list()?.toList())

        assertTrue(phone.app.open().statusForSetup().setupIsUnfinished)

        assertTrue(File(phone.app.folder, "file-key-kept").delete())
        assertFalse("nothing else shows it", phone.app.open().statusForSetup().setupIsUnfinished)
    }

    // What the screen says before a start over: whether files are lost.

    /** A `file-key` is there again after the stop, but it is the one of the new words. */
    @Test
    fun aStartOverThatStoppedStillSaysThatTheFilesAreLost() {
        val losses = listOf(setOf(KeysetName.RECORD, KeysetName.FILE_KEY), derivedFiles.toSet())
        // An app without the note and without a backup has nothing that shows a recovery key: it is no unfinished setup.
        for (missing in losses) for (noted in listOf(true, false)) if (noted || KeysetName.BACKUP !in missing) {
            val order = listOfNotNull("file-key", "~backup".takeIf { KeysetName.BACKUP !in missing }, "backup", "note")
            order.indices.forEach { made ->
                val phone = phone(Case(kept = false, locked = false, moving = false, noted = noted, missing = missing))
                stopStartOverAfter(phone.app, made + 1)
                val case = "$missing, noted $noted, stopped after ${phone.app.store.changes}"
                assertEquals(case, order.take(made + 1), phone.app.store.changes)

                val crypto = phone.app.open()
                assertTrue(case, crypto.statusForSetup().canStartOver)
                assertFalse(case, fileOpens(phone, crypto))
                // Once backup and note are those of the new words, nothing on the phone names the old ones.
                val namesTheOldWords = if (noted) "note" !in order.take(made + 1) else "backup" !in order.take(made + 1)
                assertEquals(case, namesTheOldWords, crypto.statusForSetup().startingOverLosesFiles)
                if ("backup" !in order.take(made + 1)) {
                    assertEquals(case, KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
                    assertTrue("$case: the old words still bring the file back", fileOpens(phone, phone.app.open()))
                }
            }
        }
    }

    /** Versions before the note made a random `file-key` when a file was added after the loss. */
    @Test
    fun aRandomFileKeyMadeAfterTheLossDoesNotHideThatFilesAreLost() {
        val phone = phone(Case(kept = false, locked = false, moving = false, noted = false, missing = setOf(KeysetName.RECORD, KeysetName.FILE_KEY)))
        phone.app.open()
        phone.app.vault.locked {
            val random = KeysetCodec.newRandom(KeysetType.SEALING)
            phone.app.vault.wrapAndStore(KeysetName.FILE_KEY, random, phone.app.vault.keyFor(HardwareKeyKind.UNLOCKED))
        }
        val laterId = "1f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
        val later = phone.app.open().files.let { it.wrap(laterId, it.newFileKey()) }

        val crypto = phone.app.open()
        assertFalse(fileOpens(phone, crypto))
        assertTrue(crypto.statusForSetup().startingOverLosesFiles)

        assertEquals(StartOverResult.STORED, crypto.setup.startOver(other))
        assertFalse(fileOpens(phone, phone.app.open()))
        phone.app.open().files.unwrap(laterId, later)
    }

    @Test
    fun noScreenPromisesThatFilesStayWhileTheAppCannotTell() {
        val phone = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = setOf(KeysetName.RECORD)))
        assertFalse(phone.app.open().status().startingOverLosesFiles)

        phone.app.noteIsUnreadable = true
        assertFalse("the note: nothing is offered", phone.app.open().status().canStartOver)
        phone.app.noteIsUnreadable = false
        val crypto = phone.app.open()
        phone.app.hardware.keystoreFails = true
        assertTrue("file-key", crypto.status().startingOverLosesFiles)
        phone.app.hardware.keystoreFails = false
        assertFalse(crypto.status().startingOverLosesFiles)
    }

    /** Storage that fails for a moment, at any one read while the app looks what it has. */
    @Test
    fun aReadThatFailsOnceNeverMakesTheScreenPromiseThatFilesStay() {
        fun lacking(noted: Boolean, vararg missing: KeysetName) = phone(Case(kept = false, locked = false, moving = false, noted = noted, missing = missing.toSet()))
        val phones = mapOf(
            "no hardware key" to lacking(noted = true).also { it.app.hardware.lose(it.app.keyOf(KeysetName.FILE_KEY)!!) },
            "no file-key" to lacking(noted = true, KeysetName.FILE_KEY),
            "no backup and file-key" to lacking(noted = true, KeysetName.BACKUP, KeysetName.FILE_KEY),
            // The file-key that opens is that of the new words. Only the backup, or the note, names the old ones.
            "a start over that stopped, no note" to lacking(noted = false, KeysetName.RECORD, KeysetName.FILE_KEY).also { stopStartOverAfter(it.app, 1) },
            "a start over that stopped" to lacking(noted = true, KeysetName.RECORD, KeysetName.FILE_KEY).also { stopStartOverAfter(it.app, 1) },
        )
        for ((what, phone) in phones) {
            assertTrue(what, phone.app.open().statusForSetup().let { it.canStartOver && it.startingOverLosesFiles })
            for (name in KeysetName.entries) for (n in 1..16) {
                val crypto = phone.app.open()
                phone.app.failOnlyRead(name, n)
                val status = try {
                    crypto.statusForSetup()
                } catch (_: BlobException) {
                    null
                }
                phone.app.readFails = null
                if (status != null && status.canStartOver) assertTrue("$what, read $n of $name fails", status.startingOverLosesFiles)
            }
        }
    }

    private fun stopStartOverAfter(app: TestApp, changes: Int) {
        app.open()
        app.store.stopBeforeChange = changes + 1
        try {
            app.vault.locked { KeySetup(app.vault).startOver(other) }
            fail("did not stop")
        } catch (_: Stopped) {
            // The app was killed here.
        }
    }

    // Starting over from a finished setup that lost key files.

    /**
     * Every loss of a finished setup that keeps its `record`: a file, or a
     * hardware key. The Unlocked key wraps `backup` and `file-key`.
     */
    private val lossesBesideRecord: Map<String, (Phone) -> Unit> = mapOf(
        "backup missing" to { phone -> delete(phone, KeysetName.BACKUP) },
        "file-key missing" to { phone -> delete(phone, KeysetName.FILE_KEY) },
        "backup and file-key missing" to { phone -> delete(phone, KeysetName.BACKUP, KeysetName.FILE_KEY) },
        "the Background key gone" to { phone -> phone.app.hardware.lose(phone.app.keyOf(KeysetName.RECORD)!!) },
        "the Unlocked key gone" to { phone -> phone.app.hardware.lose(phone.app.keyOf(KeysetName.BACKUP)!!) },
        "every hardware key gone" to { phone -> derivedFiles.forEach { phone.app.hardware.lose(phone.app.keyOf(it)!!) } },
        "backup missing and the Background key gone" to { phone ->
            delete(phone, KeysetName.BACKUP)
            phone.app.hardware.lose(phone.app.keyOf(KeysetName.RECORD)!!)
        },
    )

    private fun delete(phone: Phone, vararg names: KeysetName) = names.forEach { assertTrue(File(phone.app.folder, it.text).delete()) }

    private fun damage(phone: Phone, name: KeysetName) = File(phone.app.folder, name.text).let { file ->
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
    }

    /** The recovery keys, by key ID, whose derived keysets this app stores and can open. */
    private fun recoveryKeysOf(app: TestApp): Set<KeyId> {
        app.open()
        return derivedFiles.mapNotNull { (app.vault.look(it) as? Stored.Open)?.keyset }.map { KeysetCodec.primaryId(it) }.toSet()
    }

    /**
     * Wherever it stops, the app never counts as finished with keysets of
     * two recovery keys, every file that opened still opens, and starting
     * over again finishes, with the same words or with others.
     */
    @Test
    fun aStartOverOfAFinishedSetupStoppedBeforeEachChange() {
        val third = RecoveryKey.ofBytes(ByteArray(32) { (it + 200).toByte() })
        for ((loss, lose) in lossesBesideRecord) for (moving in listOf(false, true)) for (again in listOf(other, third)) {
            var stopBefore = 0
            do {
                stopBefore++
                val phone = phone(Case(kept = false, locked = false, moving = moving, noted = true, missing = emptySet())).also(lose)
                val case = "$loss, moving $moving, stopped before change $stopBefore"
                val opened = fileOpens(phone, phone.app.open())
                val status = phone.app.open().statusForSetup()
                val oldKeyOpens = phone.app.vault.look(KeysetName.FILE_KEY_OLD) is Stored.Open
                assertTrue(case, status.canStartOver && status.keysAreMissing && status.hasDerivedKeys)
                if (!moving) assertEquals("$case: the file is lost only if its key is gone", !opened, status.startingOverLosesFiles)

                val stopped = startOverStopsBefore(phone.app, stopBefore)

                val changes = phone.app.store.changes.toList()
                val after = phone.app.open().statusForSetup()
                assertEquals("$case, after $changes", "record" !in changes && "-record" in changes, after.setupIsUnfinished)
                if (after.hasDerivedKeys) assertTrue("$case, after $changes", recoveryKeysOf(phone.app).size <= 1)
                if (opened) assertTrue("$case, after $changes", fileOpens(phone, phone.app.open()))
                if (stopped) {
                    assertTrue("$case, after $changes", after.canStartOver)
                    assertEquals("$case, after $changes", StartOverResult.STORED, phone.app.open().setup.startOver(again))
                }
                val done = phone.app.open().statusForSetup()
                assertEquals(case, if (stopped) again.keyId else other.keyId, done.keyId)
                assertEquals(case, setOf(done.keyId), recoveryKeysOf(phone.app))
                assertFalse(case, done.setupIsUnfinished || done.keysAreMissing || done.needsRepair)
                // The random key of a file that was still moving opens it again, once there is a file-key beside it.
                assertEquals(case, opened || oldKeyOpens, fileOpens(phone, phone.app.open()))
            } while (stopped)
        }
    }

    /** Starts over with [other] and stops the app before change [number]. False if it finished before that. */
    private fun startOverStopsBefore(app: TestApp, number: Int): Boolean {
        app.open()
        app.store.stopBeforeChange = app.store.changes.size + number
        return try {
            assertEquals(StartOverResult.STORED, app.vault.locked { KeySetup(app.vault).startOver(other) })
            false
        } catch (_: Stopped) {
            true
        }
    }

    /** Until `file-key` is the new one, the words that were thought lost bring everything back. */
    @Test
    fun theOldWordsStillFinishAStartOverThatStoppedBeforeTheNewFileKey() = lossesBesideRecord.forEach { (loss, lose) ->
        var stopBefore = 0
        do {
            stopBefore++
            val phone = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = emptySet())).also(lose)
            // One of them opens and proves the words. Without a record that opens, the note names them.
            assertTrue(loss, startOverStopsBefore(phone.app, stopBefore))
            val changes = phone.app.store.changes.toList()

            assertEquals("$loss, after $changes", KeySetupResult.STORED, phone.app.open().setup.storeDerivedKeys(recoveryKey))

            assertEquals("$loss, after $changes", recoveryKey.keyId, phone.app.open().status().keyId)
            assertTrue("$loss, after $changes", fileOpens(phone, phone.app.open()))
        } while ("-record" !in changes)
    }

    @Test
    fun aFinishedSetupMadeUnfinishedGetsANoteThatNamesItsOwnWords() {
        val notes = mapOf<String, (File) -> Unit>("missing" to { it.delete() }, "wrong" to { it.writeBytes(ByteArray(4) { 7 }) }, "damaged" to { it.writeBytes(ByteArray(2)) })
        notes.forEach { (what, hurt) ->
            val phone = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = setOf(KeysetName.BACKUP)))
            phone.app.open()
            hurt(phone.app.note)
            phone.app.store.stopBeforeChange = 4
            try {
                phone.app.vault.locked { KeySetup(phone.app.vault).startOver(other) }
                fail("did not stop")
            } catch (_: Stopped) {
                assertEquals(what, listOf("note", "~record", "-record"), phone.app.store.changes)
            }
            assertArrayEquals(what, recoveryKey.keyId.toBytes(), phone.app.note.readBytes())
        }
    }

    @Test
    fun aFinishedSetupThatLacksNothingOrMayLackNothingCannotStartOver() {
        fun refused(what: String, phone: Phone) {
            val before = phone.app.snapshot()
            assertFalse(what, phone.app.open().setup.canStartOver())
            assertEquals(what, StartOverResult.NOT_OFFERED, phone.app.open().setup.startOver(other))
            assertEquals(what, before, phone.app.snapshot())
        }
        fun finished(missing: Set<KeysetName>) = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = missing))

        refused("nothing is missing", finished(emptySet()))
        derivedFiles.forEach { name ->
            refused("$name may be there", finished(emptySet()).also { it.app.unreadable = setOf(name) })
            refused("$name is damaged, and nothing is missing", finished(emptySet()).also { damage(it, name) })
        }
        refused("record may be there beside a loss", finished(setOf(KeysetName.BACKUP)).also { it.app.unreadable = setOf(KeysetName.RECORD) })
        refused("file-key may be there beside a loss", finished(setOf(KeysetName.BACKUP)).also { it.app.unreadable = setOf(KeysetName.FILE_KEY) })
        for (missing in derivedFiles - KeysetName.RECORD) for (damaged in derivedFiles - missing) {
            refused("$missing is missing and $damaged is damaged: only the words repair it", finished(setOf(missing)).also { damage(it, damaged) })
        }
    }

    /** Starting over needs these two, and the words of a finished setup do not: no screen may stop before them. */
    @Test
    fun aFileThatOnlyStartingOverNeedsStopsNothingElse() {
        val unreadable = mapOf<String, (TestApp) -> Unit>(
            "file-key-old" to { it.unreadable = setOf(KeysetName.FILE_KEY_OLD) },
            "the note" to { it.noteIsUnreadable = true },
        )
        for ((what, hurt) in unreadable) for ((loss, lose) in lossesBesideRecord) {
            val phone = phone(Case(kept = false, locked = false, moving = true, noted = true, missing = emptySet())).also(lose)
            hurt(phone.app)
            val before = phone.app.snapshot()

            val status = phone.app.open().statusForSetup()
            assertTrue("$what, $loss", status.hasDerivedKeys && status.keysAreMissing)
            assertFalse("$what, $loss", status.canStartOver || status.startingOverLosesFiles)
            assertEquals("$what, $loss", StartOverResult.NOT_OFFERED, phone.app.open().setup.startOver(other))
            assertEquals("$what, $loss: nothing changes", before, phone.app.snapshot())
        }

        val phone = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = setOf(KeysetName.BACKUP, KeysetName.FILE_KEY)))
        phone.app.noteIsUnreadable = true
        assertEquals("the right words need no note", KeySetupResult.STORED, phone.app.open().setup.storeDerivedKeys(recoveryKey))
        assertTrue(fileOpens(phone, phone.app.open()))
    }

    /** Another app that keeps a recovery key can bring the keys back exactly if its keys would be taken. */
    @Test
    fun theAppKnowsWhoseKeysItWouldTakeWithoutTryingThem() {
        fun check(what: String, key: RecoveryKey, make: () -> Phone) {
            val may = make().app.open().setup.mayTakeKeysOf(key.keyId.toString())
            val stored = try {
                make().app.open().setup.storeDerivedKeys(key) == KeySetupResult.STORED
            } catch (_: BlobException) {
                false
            }
            assertEquals("$what, the keys of ${if (key == recoveryKey) "this app" else "another one"}", stored, may)
        }
        for (key in listOf(recoveryKey, other)) {
            for (stopBefore in 1..5) check("a first setup stopped before change $stopBefore", key) { firstSetupStoppedBefore(stopBefore) }
            cases.filter { it.canStartOver }.forEach { case -> check("$case", key) { phone(case) } }
            for ((loss, lose) in lossesBesideRecord) for (moving in listOf(false, true)) for (stopBefore in 1..9) {
                check("$loss, moving $moving, stopped before change $stopBefore", key) {
                    phone(Case(kept = false, locked = false, moving = moving, noted = true, missing = emptySet())).also(lose).also { startOverStopsBefore(it.app, stopBefore) }
                }
            }
            for (missing in cases.map { it.missing }.distinct()) for (damaged in derivedFiles + KeysetName.FILE_KEY_OLD - missing) for (noted in listOf(false, true)) {
                check("$missing is missing and $damaged is damaged, noted $noted", key) {
                    phone(Case(kept = false, locked = false, moving = true, noted = noted, missing = missing)).also { damage(it, damaged) }
                }
            }
        }
    }

    @Test
    fun whileNobodyCanTellTheKeysOfAnotherAppMayBeTheRightOnes() {
        val unreadableNote = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = setOf(KeysetName.RECORD, KeysetName.BACKUP)))
        unreadableNote.app.noteIsUnreadable = true
        val unreadableFiles = phone(Case(kept = false, locked = false, moving = false, noted = false, missing = emptySet()))
        unreadableFiles.app.unreadable = derivedFiles.toSet()
        listOf(unreadableNote, unreadableFiles).forEach { phone ->
            listOf(recoveryKey, other).forEach { assertTrue(phone.app.open().setup.mayTakeKeysOf(it.keyId.toString())) }
        }

        // A start over that stopped with only the new `backup` to say which words finish it, and a Keystore that fails now.
        val stopped = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = emptySet()))
        delete(stopped, KeysetName.BACKUP, KeysetName.FILE_KEY)
        assertTrue(startOverStopsBefore(stopped.app, 5))
        assertTrue(stopped.app.open().setup.mayTakeKeysOf(other.keyId.toString()))
        stopped.app.hardware.keystoreFails = true
        assertTrue(stopped.app.open().setup.mayTakeKeysOf(other.keyId.toString()))
    }

    /** An app with a file from before the recovery key, whose first setup stopped before change [number]. */
    private fun firstSetupStoppedBefore(number: Int): Phone {
        val app = TestApp(temporary.newFolder(), SoftwareHardwareKeys())
        val crypto = app.open()
        val key = crypto.files.newFileKey()
        val wrapped = crypto.files.wrap(fileId, key)
        app.open()
        app.store.stopBeforeChange = number
        runCatching { app.vault.locked { KeySetup(app.vault).storeDerivedKeys(recoveryKey) } }
        return Phone(app, TestKeys.encryptFile(key, fileId, "a file".toByteArray()), wrapped)
    }

    /** Before `record` goes, everything that can be tried first has worked. */
    @Test
    fun aStartOverThatCannotBeginLeavesTheFinishedSetupAsItWas() {
        fun unchanged(what: String, phone: Phone, start: () -> Unit) {
            val before = phone.app.snapshot()
            start()
            assertEquals(what, before, phone.app.snapshot())
            assertEquals(what, recoveryKey.keyId, phone.app.open().status().keyId ?: recoveryKey.keyId)
            assertTrue(what, phone.app.open().status().hasDerivedKeys)
        }
        fun lacking(vararg missing: KeysetName) = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = missing.toSet()))

        val noNewKeys = lacking(KeysetName.BACKUP)
        noNewKeys.app.hardware.lose(noNewKeys.app.keyOf(KeysetName.RECORD)!!)
        noNewKeys.app.hardware.cannotMake = true
        unchanged("Android cannot make a key", noNewKeys) {
            try {
                noNewKeys.app.open().setup.startOver(other)
                fail("made a key")
            } catch (_: CannotMakeHardwareKeyException) {
                // The screen says so.
            }
        }

        val full = lacking(KeysetName.BACKUP)
        assertTrue(full.app.setAsideFolder.createNewFile())
        unchanged("record cannot be copied aside", full) {
            assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { full.app.open().setup.startOver(other) })
        }
        assertTrue(full.app.setAsideFolder.delete())

        val stuck = lacking(KeysetName.BACKUP)
        stuck.app.cannotDelete = setOf("record")
        val record = File(stuck.app.folder, "record").readBytes()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { stuck.app.open().setup.startOver(other) })
        assertArrayEquals("record cannot be removed", record, File(stuck.app.folder, "record").readBytes())
        assertEquals(setOf(recoveryKey.keyId), recoveryKeysOf(stuck.app))
    }

    /** The Lock key went with the phone's screen lock, and so did the only key of the files. */
    @Test
    fun startingOverAfterAResetOfTheAppLockTurnsItOffAndLosesTheFiles() {
        val phone = phone(Case(kept = true, locked = true, moving = false, noted = true, missing = emptySet()))
        assertFalse("the app lock is on", opened(phone).status().canStartOver)
        phone.app.hardware.removeScreenLock()
        val status = phone.app.open().status()
        assertEquals(AppLockState.RESET, status.appLock)
        assertTrue("the kept key went too", status.canStartOver && !status.keysAreMissing)
        assertTrue(status.startingOverLosesFiles)

        assertEquals(StartOverResult.STORED, phone.app.open().setup.startOver(other))

        val after = phone.app.open().status()
        assertEquals(AppLockState.OFF, after.appLock)
        assertEquals(other.keyId, after.keyId)
        assertFalse(after.canStartOver || after.keysAreMissing || after.fileKeyMoveIsPending)
        assertFalse(fileOpens(phone, phone.app.open()))
        phone.app.hardware.screenLock = true
        phone.app.open().setup.beginKeepRecoveryKey(other)!!.finish()
        assertTrue("backups work again", phone.app.open().backups.hasKey(other.keyId) && phone.app.open().setup.keepsRecoveryKey())
    }

    /**
     * The `file-key` is in memory and nowhere else, because the screen lock
     * of an unlocked app was removed, or its file went missing while the
     * app runs. It is stored again, and starting over keeps it.
     */
    @Test
    fun aFileKeyThatIsOnlyInMemoryIsNeverLostToAStartOver() {
        val losses = mapOf<String, (Phone) -> Unit>("its Lock key" to { it.app.hardware.removeScreenLock() }, "its file" to { delete(it, KeysetName.FILE_KEY) })
        for ((what, lose) in losses) for (locked in listOf(true, false)) {
            if (what == "its Lock key" && !locked) continue
            val phone = phone(Case(kept = false, locked = locked, moving = false, noted = true, missing = setOf(KeysetName.BACKUP)))
            val case = "$what is gone, app lock $locked"
            val crypto = opened(phone)
            assertTrue(case, fileOpens(phone, crypto))
            lose(phone)
            val before = phone.app.snapshot()
            phone.app.fillPhoneFor(KeysetName.FILE_KEY)

            assertEquals(case, BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.startOver(other) })
            assertEquals("$case, and the phone is full", before, phone.app.snapshot())

            assertEquals("$case, and there is room again", StartOverResult.STORED, crypto.setup.startOver(other))
            assertTrue(case, fileOpens(phone, crypto))
            assertTrue(case, fileOpens(phone, phone.app.open()))
            assertEquals(case, other.keyId, phone.app.open().status().keyId)
        }
    }

    /**
     * The same for whoever enters words, also while files still move to the
     * key of the words. `file-key-old` is in no words at all.
     */
    @Test
    fun fileKeysThatAreOnlyInMemoryAreNeverLostToWordsOrAStartOver() {
        val ways = mapOf<String, (ShkCrypto) -> Boolean>(
            "the right words" to { it.setup.storeDerivedKeys(recoveryKey) == KeySetupResult.STORED },
            "a start over" to { it.setup.startOver(other) == StartOverResult.STORED },
        )
        val current = setOf(KeysetName.FILE_KEY)
        val old = setOf(KeysetName.FILE_KEY_OLD)
        for ((how, go) in ways) for (files in listOf(current, old, current + old)) for (theirKey in listOf(true, false)) for (full in setOf(files, current intersect files)) {
            val moving = KeysetName.FILE_KEY_OLD in files
            val case = "$files, only their hardware key $theirKey, no room for $full, $how"
            val phone = phone(Case(kept = false, locked = false, moving = moving, noted = true, missing = setOf(KeysetName.BACKUP)))
            val crypto = phone.app.open()
            assertTrue(case, fileOpens(phone, crypto))
            val newer = crypto.files.wrap(otherFileId, crypto.files.newFileKey())
            if (theirKey) phone.app.hardware.lose(phone.app.keyOf(files.first())!!) else delete(phone, *files.toTypedArray())
            val before = phone.app.snapshot()
            // Both go with their hardware key.
            (if (theirKey && moving && full.isNotEmpty()) current + old else full).forEach(phone.app::fillPhoneFor)

            if (full.isNotEmpty()) {
                assertEquals(case, BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { go(crypto) })
                if (full == files) assertEquals("$case: nothing changes", before, phone.app.snapshot())
            }
            assertTrue(case, go(crypto))

            listOf(crypto, phone.app.open()).forEach {
                assertTrue(case, fileOpens(phone, it))
                it.files.unwrap(otherFileId, newer)
            }
        }
    }

    /** If the app stops between the two, the words still bring `file-key` back. */
    @Test
    fun theOldFileKeyThatIsOnlyInMemoryIsStoredFirst() {
        val phone = phone(Case(kept = false, locked = false, moving = true, noted = true, missing = emptySet()))
        val crypto = phone.app.open()
        assertTrue(fileOpens(phone, crypto))
        phone.app.hardware.lose(phone.app.keyOf(KeysetName.FILE_KEY_OLD)!!)

        crypto.status()

        assertEquals(listOf("file-key-old", "file-key"), phone.app.store.changes)
    }

    /** Each try makes a hardware key first. One that no file names is of no use to anybody. */
    @Test
    fun aFileKeyThatCannotBeStoredAgainLeavesNoHardwareKeyBehind() {
        val phone = phone(Case(kept = false, locked = false, moving = true, noted = true, missing = emptySet()))
        val crypto = phone.app.open()
        assertTrue(fileOpens(phone, crypto))
        phone.app.hardware.lose(phone.app.keyOf(KeysetName.FILE_KEY)!!)
        val before = phone.app.hardware.existing()

        repeat(3) {
            listOf(KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD).forEach(phone.app::fillPhoneFor)
            assertTrue(fileOpens(phone, crypto))
            assertEquals(before, phone.app.hardware.existing())
        }
        assertTrue("there is room again", fileOpens(phone, crypto))
        assertTrue(fileOpens(phone, phone.app.open()))
    }

    /** The words would not open those files, and the app lock would drop the only copy of their key. */
    @Test
    fun whileTheOldFileKeyIsOnlyInMemoryFilesStillMove() {
        val phone = phone(Case(kept = false, locked = false, moving = true, noted = true, missing = emptySet()))
        val crypto = phone.app.open()
        assertTrue(fileOpens(phone, crypto))
        delete(phone, KeysetName.FILE_KEY_OLD)

        assertFalse("just gone", crypto.backups.mayMakeBackup())
        phone.app.fillPhoneFor(KeysetName.FILE_KEY_OLD)
        assertTrue("on a full phone", crypto.status().fileKeyMoveIsPending)
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertFalse(crypto.backups.mayMakeBackup())
        assertFalse(crypto.appLock.canTurnOn())

        assertTrue(fileOpens(phone, crypto))
        assertTrue(fileOpens(phone, phone.app.open()))
    }

    /** Keeping the recovery key writes its own file, and nothing that the others need goes with that. */
    @Test
    fun theChangeOfAnotherKeysetFileDropsNoFileKeyThatIsOnlyInMemory() {
        for (lost in listOf(KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD)) for (full in listOf(true, false)) {
            val phone = phone(Case(kept = false, locked = false, moving = true, noted = true, missing = emptySet()))
            val crypto = phone.app.open()
            assertTrue(fileOpens(phone, crypto))
            val newer = crypto.files.wrap(otherFileId, crypto.files.newFileKey())
            delete(phone, lost)
            if (full) phone.app.fillPhoneFor(lost)

            crypto.setup.beginKeepRecoveryKey(recoveryKey)!!.finish()
            if (full) crypto.status()

            crypto.status()
            listOf(crypto, phone.app.open()).forEach {
                assertTrue("$lost, full $full", fileOpens(phone, it))
                it.files.unwrap(otherFileId, newer)
            }
        }
    }

    /** One read that fails says nothing about the file, and the keyset in memory can be the only one left. */
    @Test
    fun oneReadThatFailsWhileAnotherFileChangesCostsNoFileKeyThatIsOnlyInMemory() {
        for (lost in listOf(KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD)) for (theirKey in listOf(true, false)) for (n in 1..4) {
            val case = "$lost, only its hardware key $theirKey, read $n"
            val phone = phone(Case(kept = false, locked = false, moving = true, noted = true, missing = emptySet()))
            val crypto = phone.app.open()
            assertTrue(case, fileOpens(phone, crypto))
            val newer = crypto.files.wrap(otherFileId, crypto.files.newFileKey())
            val step = crypto.setup.beginKeepRecoveryKey(recoveryKey)!!
            if (theirKey) phone.app.hardware.lose(phone.app.keyOf(lost)!!) else delete(phone, lost)

            if (theirKey) phone.app.failOnlyRead(lost, n) else phone.app.store.failOnlyLook(lost, n)
            step.finish()
            phone.app.readFails = null
            phone.app.store.lookFails = null

            listOf(crypto, phone.app.open()).forEach {
                assertTrue(case, fileOpens(phone, it))
                it.files.unwrap(otherFileId, newer)
            }
        }
    }

    /** What the app would store first counts too, in every answer. */
    @Test
    fun aFileKeyThatIsOnlyInMemoryProvesTheKeysOfAnotherApp() {
        val phone = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = setOf(KeysetName.RECORD)))
        val crypto = phone.app.open()
        assertTrue(fileOpens(phone, crypto))
        damage(phone, KeysetName.BACKUP)
        delete(phone, KeysetName.FILE_KEY)

        assertTrue(crypto.setup.mayTakeKeysOf(recoveryKey.keyId.toString()))
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
    }

    /** The random key of an app with no recovery key yet is in no words either. */
    @Test
    fun aRandomFileKeyThatIsOnlyInMemorySurvivesTheFirstSetup() {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        val wrapped = crypto.files.wrap(fileId, crypto.files.newFileKey())
        app.hardware.lose(app.keyOf(KeysetName.FILE_KEY)!!)

        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))

        app.open().files.unwrap(fileId, wrapped)
    }

    /** Only what is gone for certain is stored again: anything else may be there, and stays as it is. */
    @Test
    fun aFileKeyFileThatMayBeThereIsNotWrittenOver() {
        val hurts = mapOf<String, (TestApp, Boolean) -> Unit>(
            "file-key cannot be read" to { app, on -> app.store.unreadable = if (on) setOf(KeysetName.FILE_KEY) else emptySet() },
            "file-key-old cannot be read" to { app, on -> app.store.unreadable = if (on) setOf(KeysetName.FILE_KEY_OLD) else emptySet() },
            "the Keystore fails" to { app, on -> app.hardware.keystoreFails = on },
        )
        for ((what, hurt) in hurts) {
            val phone = phone(Case(kept = false, locked = false, moving = true, noted = true, missing = emptySet()))
            val crypto = phone.app.open()
            assertTrue(what, fileOpens(phone, crypto))
            val before = phone.app.snapshot()

            hurt(phone.app, true)
            crypto.appLock.read()
            fileOpens(phone, crypto)
            hurt(phone.app, false)

            assertEquals(what, before, phone.app.snapshot())
            assertTrue(what, phone.app.store.changes.isEmpty() && fileOpens(phone, crypto))
        }
    }

    @Test
    fun aFileKeyWhoseFileWentMissingWhileTheAppRunsIsStoredAgainAtOnce() {
        for (hasRecoveryKey in listOf(true, false)) {
            val app = TestApp(temporary.newFolder())
            if (hasRecoveryKey) app.open().setup.storeDerivedKeys(recoveryKey)
            val crypto = app.open()
            val wrapped = crypto.files.wrap(fileId, crypto.files.newFileKey())
            assertTrue(File(app.folder, "file-key").delete())

            val status = crypto.status()

            assertFalse("no words are needed", status.keysAreMissing || status.setupIsUnfinished)
            app.open().files.unwrap(fileId, wrapped)
        }
    }

    // The note of the recovery key.

    /** Nothing checks the bytes of the note. A `backup` that opens is the better proof. */
    @Test
    fun aNoteWithWrongBytesNeverRefusesTheWordsThatTheBackupProves() {
        val hurts = mapOf<String, (TestApp) -> Unit>(
            "missing" to { app -> assertTrue(File(app.folder, "record").delete()) },
            "damaged" to { app -> File(app.folder, "record").let { file -> file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) } },
            "its hardware key is gone" to { app -> app.hardware.lose(app.keyOf(KeysetName.RECORD)!!) },
        )
        for (kept in listOf(false, true)) for (locked in listOf(false, true)) for ((what, hurt) in hurts) {
            val phone = phone(Case(kept, locked, moving = false, noted = true, missing = emptySet()))
            phone.app.note.writeBytes(byteArrayOf(1, 2, 3, 4))
            hurt(phone.app)
            val case = "record $what, kept $kept, locked $locked"

            assertEquals(case, KeySetupResult.DIFFERENT_RECOVERY_KEY, opened(phone).setup.storeDerivedKeys(other))
            assertEquals(case, KeySetupResult.STORED, opened(phone).setup.storeDerivedKeys(recoveryKey))

            assertTrue(case, fileOpens(phone, opened(phone)))
            assertArrayEquals(case, recoveryKey.keyId.toBytes(), phone.app.note.readBytes())
        }
    }

    /** One look at `record` that fails turns no unfinished setup into a new app: a random `file-key` would stop the right words. */
    @Test
    fun oneLookThatFailsNeverMakesAnUnfinishedSetupLookLikeANewApp() {
        for (n in 1..8) {
            val phone = phone(Case(kept = false, locked = false, moving = false, noted = true, missing = setOf(KeysetName.RECORD, KeysetName.FILE_KEY)))
            val crypto = phone.app.open()

            phone.app.store.failOnlyLook(KeysetName.RECORD, n)
            assertEquals("look $n", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.files.wrap(otherFileId, crypto.files.newFileKey()) })
            phone.app.store.failOnlyLook(KeysetName.RECORD, n)
            val asksForTheWords = try {
                crypto.status().setupIsUnfinished
            } catch (_: BlobException) {
                true
            }
            phone.app.store.lookFails = null

            assertTrue("look $n: the status asks for the words, or to try again", asksForTheWords)
            assertEquals("look $n", KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
            assertTrue("look $n", fileOpens(phone, phone.app.open()))
        }
    }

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
