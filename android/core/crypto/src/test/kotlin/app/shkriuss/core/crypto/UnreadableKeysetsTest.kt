package app.shkriuss.core.crypto

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A keyset file that is there and can never be read again, because the
 * storage is broken at that place (item 17 of "What the tests must cover"
 * in crypto-design.md): proven recovery words write it again, but never
 * where it could be the only copy of a key.
 */
class UnreadableKeysetsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val recoveryKey = TestKeys.vectorRecoveryKey()
    private val other = RecoveryKey.ofBytes(ByteArray(32) { (it + 100).toByte() })
    private val recordId = "00112233-4455-4677-8899-aabbccddeeff"
    private val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
    private val randomFileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e000"
    private val derived = listOf(KeysetName.RECORD, KeysetName.BACKUP, KeysetName.FILE_KEY)

    /** An app with its keys from [recoveryKey], one sealed record and one file. */
    private class Fixture(val app: TestApp, val record: ByteArray, val wrapped: ByteArray)

    private fun appWithKeys(locked: Boolean = false): Fixture {
        val app = TestApp(temporary.newFolder())
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val crypto = app.open()
        val fixture = Fixture(
            app,
            record = crypto.records.seal(recordId, "a record".toByteArray()),
            wrapped = crypto.files.wrap(fileId, crypto.files.newFileKey()),
        )
        if (locked) crypto.appLock.beginTurnOn(crypto.setup.checkAllWords(recoveryKey)!!).finish()
        return fixture
    }

    /** An app with a file that only its random `file-key` opens. */
    private fun appWithRandomFileKey(): Pair<TestApp, ByteArray> {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        return app to crypto.files.wrap(randomFileId, crypto.files.newFileKey())
    }

    /** A new run of the app, unlocked if the app lock is on. */
    private fun unlocked(app: TestApp): ShkCrypto =
        app.open().also { if (it.appLock.state() == AppLockState.ON) it.appLock.beginUnlock().finish() }

    private fun assertEverythingWorks(case: String, fixture: Fixture) {
        val crypto = unlocked(fixture.app)
        assertEquals(case, "a record", String(crypto.records.open(recordId, fixture.record)))
        assertNotNull(case, crypto.files.unwrap(fileId, fixture.wrapped))
        assertTrue(case, crypto.backups.mayMakeBackup())
        assertTrue(case, crypto.statusForSetup().let { !it.canWriteUnreadableAgain && !it.needsRepair && !it.keysAreMissing && it.hardwareKeysAreCertain })
    }

    private fun damage(file: File) = file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })

    @Test
    fun provenWordsWriteAKeyFileAgainThatCanNeverBeRead() {
        for (name in derived) {
            val fixture = appWithKeys()
            val app = fixture.app
            app.breakStorageUnder(name)
            val before = app.snapshot()
            val status = app.open().statusForSetup()
            assertTrue("$name: the screen offers the words", status.canWriteUnreadableAgain)
            assertTrue("$name: the app still has its keys", status.hasDerivedKeys)
            assertFalse(name.text, status.needsRepair || status.keysAreMissing || status.setupIsUnfinished || status.canStartOver || status.filesCanBeGivenUp)

            assertEquals("$name: other words", KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(other))
            assertEquals("$name: other words write nothing", before, app.snapshot())

            assertEquals(name.text, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))

            assertEquals("$name: only this file is written", before.keys, app.snapshot().filter { (file, bytes) -> before[file] == bytes || file == name.text }.keys)
            assertFalse("$name: no copy can be made", app.setAsideFolder.exists())
            assertEverythingWorks(name.text, fixture)
        }
    }

    /** The file of the kept recovery key can be broken too. It names no key that the words need, so it holds nothing back. */
    @Test
    fun anUnreadableKeptRecoveryKeyHoldsNoWordsBack() {
        val losses = mapOf<String, (TestApp, KeysetName) -> Unit>(
            "unreadable" to { app, name -> app.breakStorageUnder(name) },
            "damaged" to { app, name -> damage(File(app.folder, name.text)) },
            "missing" to { app, name -> assertTrue(File(app.folder, name.text).delete()) },
            "without its hardware key" to { app, name -> app.hardware.lose(app.keyOf(name)!!) },
        )
        for ((how, lose) in losses) for (name in derived) {
            val case = "$name is $how"
            val fixture = appWithKeys()
            val app = fixture.app
            app.open().setup.beginKeepRecoveryKey(recoveryKey)!!.finish()
            lose(app, name)
            app.breakStorageUnder(KeysetName.RECOVERY)
            assertTrue("$case: the screen offers the words", app.open().status().let { it.canWriteUnreadableAgain || it.needsRepair || it.keysAreMissing || it.setupIsUnfinished })

            assertEquals(case, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))

            val crypto = app.open()
            assertEquals(case, "a record", String(crypto.records.open(recordId, fixture.record)))
            assertNotNull(case, crypto.files.unwrap(fileId, fixture.wrapped))
            assertTrue(case, crypto.backups.mayMakeBackup())
        }
    }

    /** Each use of a `file-key` that only memory still holds tries to store it, on a full phone in vain. */
    @Test
    fun triesThatFailBesideAnUnreadableKeptRecoveryKeyLeaveNoHardwareKeysBehind() {
        val fixture = appWithKeys()
        val app = fixture.app
        app.open().setup.beginKeepRecoveryKey(recoveryKey)!!.finish()
        app.breakStorageUnder(KeysetName.RECOVERY)
        val crypto = app.open()
        assertNotNull(crypto.files.unwrap(fileId, fixture.wrapped))
        app.hardware.lose(app.keyOf(KeysetName.FILE_KEY)!!)
        val keys = app.hardware.existing()

        repeat(5) {
            app.fillPhoneFor(KeysetName.FILE_KEY)
            assertNotNull(crypto.files.unwrap(fileId, fixture.wrapped))
            File(app.folder, "file-key.tmp").delete()
            assertEquals("try $it", keys, app.hardware.existing())
        }
        assertNotNull(crypto.files.unwrap(fileId, fixture.wrapped))
        assertEquals("with room on the phone it is stored", app.hardware.existing(), keys + app.keyOf(KeysetName.FILE_KEY)!!.alias)
    }

    @Test
    fun keysFromAKeeperWriteItAgainToo() {
        for (name in derived) {
            val fixture = appWithKeys()
            fixture.app.breakStorageUnder(name)
            val keys = HandedOverKeys(RecoveryKeyDeriver.derive(RecoveryKeyDeriver.recoveryKeyset(listOf(recoveryKey), recoveryKey), TestKeys.water), wordsChecked = false)
            assertTrue(fixture.app.open().setup.mayTakeKeysOf(recoveryKey.keyId.toString()))
            assertEquals(name.text, KeySetupResult.STORED, fixture.app.open().setup.storeHandedOverKeys(keys))
            assertEverythingWorks(name.text, fixture)
        }
    }

    /**
     * Every mix of whole, damaged, missing and unreadable files, with the
     * app lock on or off and with or without the note. The right words work
     * whenever something can prove them, and then bring back everything.
     * Where they do not work, and for other words, nothing is written while
     * a file is broken. The status promises just what the words then do.
     */
    @Test
    fun everyMixOfBrokenFilesIsRepairedByTheRightWordsOrLeftAlone() {
        val states = listOf("whole", "damaged", "missing", "unreadable")
        for (locked in listOf(false, true)) for (noted in listOf(true, false)) for (r in states) for (b in states) for (f in states) {
            val case = "locked $locked, noted $noted, record $r, backup $b, file-key $f"
            val fixture = appWithKeys(locked)
            val app = fixture.app
            derived.zip(listOf(r, b, f)).forEach { (name, state) ->
                val file = File(app.folder, name.text)
                when (state) {
                    "damaged" -> if (locked && name == KeysetName.FILE_KEY) file.writeBytes(ByteArray(40)) else damage(file)
                    "missing" -> assertTrue(file.delete())
                    "unreadable" -> app.breakStorageUnder(name)
                }
            }
            if (!noted) assertTrue(app.note.delete())
            val isBroken = "damaged" in listOf(r, b, f) || "unreadable" in listOf(r, b, f)
            val opens = r == "whole" || b == "whole" || (f == "whole" && !locked)
            val works = when {
                f == "unreadable" && r == "missing" -> false
                isBroken -> opens || app.note.exists()
                // Nothing but the locked file-key could check the words, and it is not in memory.
                else -> opens || app.note.exists() || !(locked && f == "whole")
            }
            // With the note gone and every key file with it, nothing tells the app from a new one.
            val looksNew = !app.note.exists() && r == "missing" && b == "missing" && (f == "missing" || (f == "whole" && !locked))
            val before = app.snapshot()

            val status = try {
                app.open().statusForSetup()
            } catch (_: BlobException) {
                null
            }
            val offersRepair = status != null && (status.needsRepair || status.canWriteUnreadableAgain || status.keysAreMissing)
            if (isBroken && r != "missing") assertEquals("$case: the status offers the words", works, offersRepair)
            if (isBroken && r == "missing" && works) {
                // Without the note, only an unreadable backup could show that the app had a recovery key: then nobody can tell.
                if (noted || b != "unreadable") assertNotNull(case, status)
                assertTrue("$case: the status asks for the words", status == null || (status.setupIsUnfinished && !status.filesStopEveryKey))
            }

            if (!looksNew) {
                val answer = resultOf { app.open().setup.storeDerivedKeys(other) }
                assertFalse("$case: other words were taken", answer == KeySetupResult.STORED)
                assertEquals("$case: other words write nothing", before, app.snapshot())
            }

            val result = resultOf { app.open().setup.storeDerivedKeys(recoveryKey) }
            assertEquals("$case: the right words", works, result == KeySetupResult.STORED)
            if (works) {
                assertEverythingWorks(case, fixture)
            } else {
                assertEquals("$case: nothing is written", before, app.snapshot())
                assertFalse("$case: nothing is set aside", app.setAsideFolder.exists())
            }
        }
    }

    /** The answer of [work], or null if it was refused. */
    private fun <T> resultOf(work: () -> T): T? = try {
        work()
    } catch (_: BlobException) {
        null
    }

    /**
     * Without a `record`, a `file-key` can be the random one: a version of
     * the app from before the note could make one after `record` and
     * `file-key` went missing. A read that fails must not cost its files.
     */
    @Test
    fun aFileKeyThatMayBeTheRandomOneIsNeverWrittenOver() {
        for (proof in listOf("backup", "note")) {
            val (app, wrapped) = appWithRandomFileKey()
            val random = File(app.folder, "file-key").readBytes()
            assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            listOf("record", "file-key-old", if (proof == "backup") "none" else "backup").forEach { File(app.folder, it).delete() }
            if (proof == "backup") assertTrue(app.note.delete())
            File(app.folder, "file-key").writeBytes(random)
            val putBack = app.breakStorageUnder(KeysetName.FILE_KEY)
            val before = app.snapshot()

            assertEquals(proof, BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().statusForSetup() })
            assertFalse("$proof: no screen promises it", app.open().status().canWriteUnreadableAgain)
            assertEquals(proof, BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.storeDerivedKeys(recoveryKey) })
            assertEquals(proof, before, app.snapshot())

            // The read works again: the words keep the random key, and its file still opens.
            putBack()
            assertEquals(proof, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            assertNotNull(proof, app.open().files.unwrap(randomFileId, wrapped))
        }
    }

    /** It is the random one only without a `record`. While nobody can tell whether there is one, it is not written over either. */
    @Test
    fun anUnreadableFileKeyStaysWhileNobodyCanTellWhetherThereIsARecord() {
        val app = appWithKeys().app
        app.breakStorageUnder(KeysetName.FILE_KEY)
        val before = app.snapshot()
        app.unreadable = setOf(KeysetName.RECORD)

        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.storeDerivedKeys(recoveryKey) })

        assertEquals(before, app.snapshot())
    }

    /** The app still holds the key in memory. It is the one that the words derive, so it stops nothing. */
    @Test
    fun provenWordsWriteAFileKeyAgainThatIsStillInMemory() {
        val fixture = appWithKeys()
        val crypto = fixture.app.open()
        assertNotNull(crypto.files.unwrap(fileId, fixture.wrapped))
        fixture.app.breakStorageUnder(KeysetName.FILE_KEY)
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
        assertEverythingWorks("in memory", fixture)
    }

    /** No words bring back the keys of `file-key-old`, so nobody writes over it, and nothing is written beside it. */
    @Test
    fun anUnreadableFileKeyOldStaysAsItIs() {
        val (app, wrapped) = appWithRandomFileKey()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val putBack = app.breakStorageUnder(KeysetName.FILE_KEY_OLD)
        app.breakStorageUnder(KeysetName.BACKUP)
        val before = app.snapshot()

        assertFalse(app.open().status().filesCanBeGivenUp)
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.storeDerivedKeys(recoveryKey) })
        assertEquals(before, app.snapshot())

        putBack()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertNotNull(app.open().files.unwrap(randomFileId, wrapped))
    }

    /** A `file-key` under the Lock key is stored under a key that needs no prompt, as when it is damaged. The other two leave the app lock on. */
    @Test
    fun onlyANewFileKeyTurnsTheAppLockOff() {
        for (name in derived) {
            val fixture = appWithKeys(locked = true)
            val app = fixture.app
            app.breakStorageUnder(name)
            assertEquals(name.text, name != KeysetName.FILE_KEY, app.open().appLock.isStateCertain())

            assertEquals(name.text, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))

            val state = app.open().appLock.read()
            assertEquals(name.text, if (name == KeysetName.FILE_KEY) AppLockState.OFF else AppLockState.ON, state.state)
            assertTrue(name.text, state.isCertain)
            app.open()
            assertEquals("the Lock key goes with its file", name != KeysetName.FILE_KEY, app.hardware.aliases().any { it.startsWith("shk.lock.") })
            assertEverythingWorks(name.text, fixture)
        }
    }

    /** One read that fails for a moment is no broken file: the app lock stays on, and no file is written. */
    @Test
    fun aReadThatFailsOnlyOnceWritesNothing() {
        for (name in derived) for (n in 1..12) {
            val app = appWithKeys(locked = true).app
            val crypto = app.open()
            val before = app.snapshot()
            app.failOnlyRead(name, n)
            resultOf { crypto.setup.storeDerivedKeys(recoveryKey) }
            app.readFails = null
            assertEquals("$name, read $n", before, app.snapshot())
        }
    }

    /**
     * The unreadable file may name a hardware key that is gone. No new key
     * gets its number: if the app stops and the file can be read again, the
     * file must still say that its key is gone, and not look damaged.
     */
    @Test
    fun aNewHardwareKeyNeverGetsANumberThatTheUnreadableFileMayName() {
        for (name in listOf(KeysetName.RECORD, KeysetName.BACKUP)) {
            val app = appWithKeys(locked = true).app
            val named = app.keyOf(name)!!
            app.hardware.lose(named)
            val putBack = app.breakStorageUnder(name)
            val crypto = app.open()
            app.store.stopBeforeChange = 1
            try {
                crypto.setup.storeDerivedKeys(recoveryKey)
                fail("$name: did not stop")
            } catch (_: Stopped) {
                // The new hardware key was made. The file was not written yet.
            }
            assertTrue("$name: a new key was made", app.hardware.aliases().any { it.startsWith("shk.${named.kind.aliasPart}.") })
            putBack()
            app.open()
            assertTrue(name.text, app.vault.look(name) is Stored.KeyGone)
        }
    }

    /** The words mended the file once already. When its new key goes too, nothing lists or names that key's number any more. */
    @Test
    fun norDoesTheNextRepairTakeTheNumberOfTheOneBefore() {
        val app = appWithKeys().app
        app.hardware.lose(app.keyOf(KeysetName.RECORD)!!)
        app.breakStorageUnder(KeysetName.RECORD)
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))

        app.hardware.lose(app.keyOf(KeysetName.RECORD)!!)
        val putBack = app.breakStorageUnder(KeysetName.RECORD)
        val crypto = app.open()
        app.store.stopBeforeChange = 1
        try {
            crypto.setup.storeDerivedKeys(recoveryKey)
            fail("did not stop")
        } catch (_: Stopped) {
            // The new hardware key was made. The file was not written yet.
        }
        putBack()
        app.open()
        assertTrue("the file must not name the new key", app.vault.look(KeysetName.RECORD) is Stored.KeyGone)
    }

    @Test
    fun theOldHardwareKeyGoesAtTheNextStart() {
        val app = appWithKeys().app
        val old = app.keyOf(KeysetName.RECORD)!!
        app.breakStorageUnder(KeysetName.RECORD)
        app.open()
        assertTrue("the unreadable file may name it", old.alias in app.hardware.aliases())
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        app.open()
        val now = app.keyOf(KeysetName.RECORD)!!
        assertEquals(listOf(now.alias), app.hardware.aliases().filter { it.startsWith("shk.background.") })
        assertTrue(now.number > old.number)
    }

    /** All three files are broken. Whatever step the app stops before, the same words finish it. */
    @Test
    fun afterAStopTheSameWordsFinishIt() {
        for (stop in 1..3) {
            val fixture = appWithKeys()
            val app = fixture.app
            derived.forEach { app.breakStorageUnder(it) }
            val crypto = app.open()
            app.store.stopBeforeChange = stop
            try {
                crypto.setup.storeDerivedKeys(recoveryKey)
                fail("did not stop before change $stop")
            } catch (_: Stopped) {
                assertEquals(listOf("file-key", "backup", "record").take(stop - 1), app.store.changes)
            }
            assertTrue("stop $stop", app.open().statusForSetup().let { it.canWriteUnreadableAgain && !it.canStartOver })
            assertEquals("stop $stop", KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(other))
            assertEquals("stop $stop", KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            assertEverythingWorks("stop $stop", fixture)
        }
    }

    /** Starting over copies the old `backup` aside. While that cannot be, it is not offered, and the words still finish the setup. */
    @Test
    fun anUnfinishedSetupWithAnUnreadableBackupIsFinishedByItsWords() {
        val fixture = appWithKeys()
        val app = fixture.app
        assertTrue(File(app.folder, "record").delete())
        app.breakStorageUnder(KeysetName.BACKUP)
        val before = app.snapshot()
        assertTrue(app.open().statusForSetup().let { it.setupIsUnfinished && it.canWriteUnreadableAgain && !it.canStartOver })
        assertEquals("it may pass", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.startOver(other) })
        assertEquals(before, app.snapshot())

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEverythingWorks("unfinished", fixture)
    }

    /**
     * The note of the recovery key can break too. A `backup` that opens
     * then says whose words they are, whatever became of `record`, and the
     * right ones write the note again.
     */
    @Test
    fun aNoteThatCanNeverBeReadDoesNotStopTheWordsThatBackupProves() {
        val losses = mapOf<String, (TestApp) -> Unit>(
            "missing" to { assertTrue(File(it.folder, "record").delete()) },
            "damaged" to { damage(File(it.folder, "record")) },
            "unreadable" to { it.breakStorageUnder(KeysetName.RECORD) },
            "without its hardware key" to { it.hardware.lose(it.keyOf(KeysetName.RECORD)!!) },
        )
        for ((loss, lose) in losses) {
            val fixture = appWithKeys()
            val app = fixture.app
            lose(app)
            app.breakStorageUnderNote()
            val before = app.snapshot()

            val status = app.open().statusForSetup()
            assertTrue("$loss: the screen takes the words", status.needsRepair || status.keysAreMissing || status.canWriteUnreadableAgain)
            assertFalse("$loss: starting over needs the note", status.canStartOver)
            assertNotEquals(loss, StartOverResult.STORED, resultOf { app.open().setup.startOver(other) })
            assertEquals("$loss: other words", KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(other))
            assertEquals("$loss: nothing is written", before, app.snapshot())

            assertEquals(loss, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            assertArrayEquals("$loss: the note can be read again", recoveryKey.keyId.toBytes(), app.note.readBytes())
            assertEverythingWorks(loss, fixture)
        }
    }

    /** Only a file counts that cannot be read. A Keystore that is busy says nothing about the file. */
    @Test
    fun aHardwareKeyThatCannotBeUsedNowStillStopsTheWords() {
        val app = appWithKeys().app
        app.breakStorageUnder(KeysetName.RECORD)
        app.hardware.phoneLocked = true
        val before = app.snapshot()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.storeDerivedKeys(recoveryKey) })
        assertEquals(before, app.snapshot())
    }

    /** Nobody can tell whether the app has a recovery key while Android cannot even say that `record` is there. */
    @Test
    fun aRecordThatMayNotEvenBeThereStillGivesNoStatus() {
        val app = appWithKeys().app
        app.unreadable = setOf(KeysetName.RECORD)
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().status() })
        app.unreadable = emptySet()
        app.breakStorageUnder(KeysetName.RECORD)
        assertNull("its short name cannot be read", app.open().status().keyId)
        assertArrayEquals(arrayOf(true, false), app.open().status().let { arrayOf(it.hasDerivedKeys, it.setupIsUnfinished) })
    }
}
