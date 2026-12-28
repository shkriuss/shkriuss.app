package app.shkriuss.core.crypto

import java.io.File
import org.junit.Assert.assertEquals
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

    /** The app lost [lost], and the user started over with the new words, but only until change [stop]. Null if it did not stop there. */
    private fun stoppedStartOver(lost: Set<KeysetName>, stop: Int): Phone? {
        val app = TestApp(temporary.newFolder())
        val wrapped = mutableMapOf(1 to addFile(app.open(), 1))
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(old))
        wrapped[2] = addFile(app.open(), 2)
        lost.forEach { assertTrue(File(app.folder, it.text).delete()) }
        val crypto = app.open()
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
    private fun stoppedBeforeBackup(lost: Set<KeysetName>): Phone = (1..9).firstNotNullOf { stop ->
        stoppedStartOver(lost, stop)?.takeIf { phone -> 3 in phone.wrapped && phone.app.keyOf(KeysetName.RECORD) == null }
    }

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

    private fun ByteArray.changed(at: Int): ByteArray = copyOf().also { it[at] = (it[at].toInt() xor 0x40).toByte() }

    private fun fileId(number: Int) = "00000000-0000-4000-8000-%012d".format(number)

    private fun addFile(crypto: ShkCrypto, number: Int): ByteArray = crypto.files.wrap(fileId(number), crypto.files.newFileKey())
}
