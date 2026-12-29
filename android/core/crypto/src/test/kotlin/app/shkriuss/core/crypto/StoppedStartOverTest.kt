package app.shkriuss.core.crypto

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * What a start over that stopped leaves behind: the key files of the old
 * words and of the new ones, side by side, with files sealed by both (item
 * 10 of "What the tests must cover" in crypto-design.md).
 */
class StoppedStartOverTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val old = TestKeys.vectorRecoveryKey()
    private val new = RecoveryKey.ofBytes(ByteArray(32) { (it + 1).toByte() })
    private val third = RecoveryKey.ofBytes(ByteArray(32) { (it + 2).toByte() })
    private val derived = listOf(KeysetName.RECORD, KeysetName.BACKUP, KeysetName.FILE_KEY)

    /** An app with file 1 sealed by its random key, file 2 by the key of the old words and file 3 by that of the new ones. */
    private class Phone(val app: TestApp, val wrapped: Map<Int, ByteArray>)

    /**
     * The app lost [lost], and the user started over with the new words, but
     * only until change [stop]. Null if it did not stop there. With [kept]
     * the phone kept the old recovery key: the Keystore refused it twice in
     * the run that started over, and opens it in every later one.
     */
    private fun stoppedStartOver(lost: Set<KeysetName>, stop: Int, kept: Boolean = false): Phone? {
        val app = TestApp(temporary.newFolder())
        val wrapped = mutableMapOf(1 to addFile(app.open(), 1))
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(old))
        wrapped[2] = addFile(app.open(), 2)
        if (kept) app.open().setup.beginKeepRecoveryKey(old)!!.finish()
        lost.forEach { assertTrue(File(app.folder, it.text).delete()) }
        val crypto = app.open()
        if (kept) {
            app.hardware.refusesAtFinish += app.keyOf(KeysetName.RECOVERY)!!.alias
            repeat(2) { assertThrows(BlobException::class.java) { crypto.setup.beginShowRecoveryKey().finish() } }
            app.hardware.refusesAtFinish.clear()
        }
        assertTrue(crypto.status().canStartOver)
        app.store.stopBeforeChange = stop
        try {
            crypto.setup.startOver(new)
            return null
        } catch (_: Stopped) {
            // The app was killed here.
        }
        if (app.vault.isStored(KeysetName.FILE_KEY)) wrapped[3] = addFile(app.open(), 3)
        val opening = app.open()
        return Phone(app, wrapped.filter { (n, bytes) -> opens(opening, n, bytes) })
    }

    /** The start over stopped between the new `file-key` and the new `backup`. */
    private fun stoppedBeforeBackup(lost: Set<KeysetName>, kept: Boolean = false): Phone = (1..9).firstNotNullOf { stop ->
        stoppedStartOver(lost, stop, kept)?.takeIf { phone -> holdsKeyOf(new, phone.app.vault.look(KeysetName.FILE_KEY)) }
    }

    private fun holdsKeyOf(words: RecoveryKey, stored: Stored): Boolean =
        stored is Stored.Open && KeysetCodec.primaryId(stored.keyset) == words.keyId

    private fun opens(crypto: ShkCrypto, n: Int, bytes: ByteArray): Boolean = try {
        crypto.files.unwrap(fileId(n), bytes)
        true
    } catch (_: BlobException) {
        false
    }

    private fun assertEveryFileOpens(case: String, phone: Phone) {
        val crypto = phone.app.open()
        phone.wrapped.forEach { (n, bytes) -> assertTrue("$case: file $n", opens(crypto, n, bytes)) }
    }

    /**
     * Only `file-key` opens what the app sealed since the stop, and no
     * proof of the words counts against it. A single bad read of it, or of
     * `file-key-old`, must not make the app write over the good file.
     */
    @Test
    fun oneBadReadCostsNoFile() {
        val badReads = mapOf<String, (TestApp, KeysetName, Int) -> Unit>(
            "fails" to { app, name, n -> app.failOnlyRead(name, n) },
            "gives zeros" to { app, name, n -> app.misreadOnce(name, n) },
            "changes the tag" to { app, name, n -> app.misreadOnce(name, n) { it.changed(it.size - 1) } },
            "names a hardware key that is not there" to { app, name, n -> app.misreadOnce(name, n, TestApp::namesAnotherHardwareKey) },
        )
        val goesOn = mapOf<String, (ShkCrypto) -> Any>(
            "the old words" to { it.setup.storeDerivedKeys(old) },
            "the new words" to { it.setup.storeDerivedKeys(new) },
            "starting over again" to { it.setup.startOver(third) },
        )
        for (lost in listOf(setOf(KeysetName.BACKUP), setOf(KeysetName.RECORD), setOf(KeysetName.RECORD, KeysetName.BACKUP))) {
            for ((way, goOn) in goesOn) for ((how, hurt) in badReads) for (name in listOf(KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD)) for (n in 1..8) {
                val phone = stoppedBeforeBackup(lost)
                assertEquals("every file opens before", setOf(1, 2, 3), phone.wrapped.keys)
                val crypto = phone.app.open()
                hurt(phone.app, name, n)
                try {
                    goOn(crypto)
                } catch (_: BlobException) {
                    // It stopped before it wrote anything, or the next try finishes it.
                }
                phone.app.readFails = null
                phone.app.readsWrong = null
                assertEveryFileOpens("$lost lost, $way, read $n of ${name.text} $how", phone)
            }
        }
    }

    /**
     * Whatever becomes of `backup` after the stop, the old words or the new
     * ones finish the setup, and every file that opened still opens. No
     * screen has to offer to start over again for that.
     */
    @Test
    fun oneOfTheTwoAlwaysFinishesTheSetup() {
        val fates = mapOf<String, (TestApp) -> Unit>(
            "whole" to { },
            "missing" to { File(it.folder, "backup").delete() },
            "damaged" to { app -> File(app.folder, "backup").takeIf { it.exists() }?.let { it.writeBytes(it.readBytes().changed(it.length().toInt() - 1)) } },
            "unreadable" to { app -> if (app.keyOf(KeysetName.BACKUP) != null) app.breakStorageUnder(KeysetName.BACKUP) },
        )
        val losses = listOf(setOf(KeysetName.RECORD), setOf(KeysetName.BACKUP), setOf(KeysetName.FILE_KEY), setOf(KeysetName.RECORD, KeysetName.FILE_KEY), derived.toSet())
        var newWordsBesideAnOldNote = 0
        for (lost in losses) for (stop in 1..9) for ((fate, meet) in fates) {
            if (stoppedStartOver(lost, stop) == null) continue
            val case = "$lost lost, stopped before change $stop, backup $fate"
            val finished = listOf(old, new).filter { words ->
                val phone = stoppedStartOver(lost, stop)!!.also { meet(it.app) }
                val app = phone.app
                val status = app.open().statusForSetup()
                val note = app.note.readBytes()
                val result = try {
                    app.open().setup.storeDerivedKeys(words)
                } catch (_: BlobException) {
                    null
                }
                assertEveryFileOpens(case, phone)
                if (result == KeySetupResult.STORED) {
                    assertEquals(case, words.keyId, app.open().status().keyId)
                    if (words == new && old.keyId.toBytes().contentEquals(note)) newWordsBesideAnOldNote++
                    if (status.setupIsUnfinished) assertTrue("$case: another app may bring them too", stoppedStartOver(lost, stop)!!.also { meet(it.app) }.app.open().setup.mayTakeKeysOf(words.keyId.toString()))
                }
                result == KeySetupResult.STORED
            }
            assertTrue("$case: one of the two finishes it", finished.isNotEmpty())
        }
        assertTrue("the new words also finished it before the note was theirs", newWordsBesideAnOldNote > 0)
    }

    /**
     * `file-key-old` went missing after the stop. Now only the old words
     * can bring back the key of the files from before. The new words must
     * not close them for good without a warning, while a start over can
     * give one, now or once the user has looked at a key that the phone
     * keeps. If none is offered, they are the only way on for a user who
     * lost the old ones.
     */
    @Test
    fun theNewWordsNeverCostWhatTheOldOnesBringBackWithoutAWarning() {
        val fates = mapOf<String, (File) -> Unit>("missing" to { it.delete() }, "damaged" to { it.writeBytes(ByteArray(80)) })
        val faults = mapOf<String, (TestApp, KeysetName, Int) -> Unit>(
            "read" to { app, name, n -> app.failOnlyRead(name, n) },
            "look" to { app, name, n -> app.store.failOnlyLook(name, n) },
        )
        for (lost in listOf(setOf(KeysetName.BACKUP), setOf(KeysetName.RECORD, KeysetName.BACKUP))) for ((fate, meet) in fates) {
            fun phone() = stoppedBeforeBackup(lost).also { meet(File(it.app.folder, "file-key-old")) }
            val case = "$lost lost before, file-key-old $fate"
            val status = phone().app.open().statusForSetup()
            assertTrue(case, status.canStartOver && status.startingOverLosesFiles)
            assertEquals(case, false, phone().app.open().setup.mayTakeKeysOf(new.keyId.toString()))
            assertEquals(case, KeySetupResult.DIFFERENT_RECOVERY_KEY, phone().app.open().setup.storeDerivedKeys(new))
            if (fate == "missing") {
                val before = phone()
                assertEquals(case, KeySetupResult.STORED, before.app.open().setup.storeDerivedKeys(old))
                listOf(2, 3).forEach { assertTrue("$case: file $it", opens(before.app.open(), it, before.wrapped.getValue(it))) }
            }
            if (KeysetName.RECORD in lost) continue
            for ((what, fault) in faults) for (name in KeysetName.entries) for (n in 1..6) {
                val app = phone().app
                val crypto = app.open()
                fault(app, name, n)
                val result = try {
                    crypto.setup.storeDerivedKeys(new)
                } catch (_: BlobException) {
                    null
                }
                assertTrue("$case, $what $n of ${name.text} fails: $result", result == null || result == KeySetupResult.DIFFERENT_RECOVERY_KEY)
            }
        }

        val keeps = stoppedBeforeBackup(setOf(KeysetName.BACKUP), kept = true)
        assertTrue(File(keeps.app.folder, "file-key-old").delete())
        assertEquals("the phone may still show the old words", false, keeps.app.open().status().canStartOver)
        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, keeps.app.open().setup.storeDerivedKeys(new))
        assertEquals(KeySetupResult.STORED, keeps.app.open().setup.storeDerivedKeys(keeps.app.open().setup.beginShowRecoveryKey().finish()))
        listOf(2, 3).forEach { assertTrue("a kept key: file $it", opens(keeps.app.open(), it, keeps.wrapped.getValue(it))) }

        assertTheNewWordsWaitForAKeptKeyThatCannotBeRead()

        val stuck = stoppedBeforeBackup(setOf(KeysetName.RECORD)).app
        assertTrue(File(stuck.folder, "file-key-old").delete())
        stuck.breakStorageUnder(KeysetName.BACKUP)
        assertEquals("no start over beside an unreadable backup", false, stuck.open().status().canStartOver)
        assertEquals(KeySetupResult.STORED, stuck.open().setup.storeDerivedKeys(new))
    }

    /** The kept key may hold the old words, so nothing is closed while Android cannot read it. New words that the note names need no answer. */
    private fun assertTheNewWordsWaitForAKeptKeyThatCannotBeRead() {
        val app = stoppedBeforeBackup(setOf(KeysetName.BACKUP), kept = true).app
        assertTrue(File(app.folder, "file-key-old").delete())
        val readAgain = app.breakStorageUnder(KeysetName.RECOVERY)
        val before = app.snapshot()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.open().setup.storeDerivedKeys(new) })
        assertEquals(before, app.snapshot())
        assertTrue("a keeper of the new key may still try", app.open().setup.mayTakeKeysOf(new.keyId.toString()))
        readAgain()
        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(new))

        val noted = (1..12).firstNotNullOf { stop ->
            stoppedStartOver(setOf(KeysetName.BACKUP), stop, kept = true)?.app?.takeIf { it.vault.notedKeyId() == new.keyId }
        }
        listOf("file-key-old", "backup").forEach { assertTrue(File(noted.folder, it).delete()) }
        noted.breakStorageUnder(KeysetName.RECOVERY)
        assertEquals(KeySetupResult.STORED, noted.open().setup.storeDerivedKeys(new))
    }

    private fun ByteArray.changed(at: Int): ByteArray = copyOf().also { it[at] = (it[at].toInt() xor 0x40).toByte() }

    private fun fileId(number: Int) = "00000000-0000-4000-8000-%012d".format(number)

    private fun addFile(crypto: ShkCrypto, number: Int): ByteArray = crypto.files.wrap(fileId(number), crypto.files.newFileKey())
}
