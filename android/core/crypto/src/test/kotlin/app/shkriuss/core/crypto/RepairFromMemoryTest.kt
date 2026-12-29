package app.shkriuss.core.crypto

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A `file-key` or `file-key-old` whose file goes bad while the app still
 * holds the keyset in memory (item 18 of "What the tests must cover" in
 * crypto-design.md): it is stored again, never given up.
 */
class RepairFromMemoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val recoveryKey = TestKeys.vectorRecoveryKey()
    private val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"

    /** A run of an app that has a file and holds its key in memory. */
    private class Run(val app: TestApp, val crypto: ShkCrypto, val wrapped: ByteArray)

    /** The file is sealed by the random `file-key`, which no words bring back. With [moving], that is `file-key-old` by now. */
    private fun running(moving: Boolean = false): Run {
        val app = TestApp(temporary.newFolder())
        val first = app.open()
        val wrapped = first.files.wrap(fileId, first.files.newFileKey())
        if (moving) assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        val crypto = app.open()
        assertNotNull(crypto.files.unwrap(fileId, wrapped))
        return Run(app, crypto, wrapped)
    }

    /** The ways a file goes bad: a wrong tag, a block of zeros, and nothing left in it. */
    private val hurts = mapOf<String, (File) -> Unit>(
        "a changed byte" to { it.writeBytes(it.readBytes().also { bytes -> bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte() }) },
        "only zeros" to { it.writeBytes(ByteArray(it.length().toInt())) },
        "empty" to { it.writeBytes(ByteArray(0)) },
    )

    @Test
    fun theSecurityScreenStoresAKeyInMemoryAgain() {
        for ((how, hurt) in hurts) for (moving in listOf(false, true)) {
            val run = running(moving)
            val name = if (moving) "file-key-old" else "file-key"
            val file = File(run.app.folder, name)
            hurt(file)
            val damaged = file.readBytes()

            val status = run.crypto.status()

            assertFalse("$name, $how", status.filesCanBeGivenUp || status.filesStopEveryKey || status.needsRepair)
            assertEquals("$name, $how", listOf("~$name", name), run.app.store.changes)
            assertArrayEquals("$name, $how: the damaged file is kept", damaged, File(run.app.setAsideFolder, "$name-1").readBytes())
            assertNotNull("$name, $how: the file still opens", run.crypto.files.unwrap(fileId, run.wrapped))
            assertNotNull("$name, $how: and in the next run", run.app.open().files.unwrap(fileId, run.wrapped))
        }
    }

    /** The screen can show an offer that is out of date: the app may hold the key by now. */
    @Test
    fun givingUpStoresItAgainInstead() {
        for (moving in listOf(false, true)) {
            val run = running(moving)
            hurts.getValue("only zeros")(File(run.app.folder, if (moving) "file-key-old" else "file-key"))
            assertThrows(IllegalStateException::class.java) { run.crypto.setup.giveUpDamagedFileKeys() }
            assertNotNull(run.app.open().files.unwrap(fileId, run.wrapped))
        }
    }

    /** The key stays in memory, its files are not offered to be given up, and the next look tries again. */
    @Test
    fun aKeyThatCannotBeStoredNowIsNotGivenUp() {
        for (name in listOf(KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD)) aKeyThatCannotBeStoredNowIsNotGivenUp(name)
    }

    private fun aKeyThatCannotBeStoredNowIsNotGivenUp(name: KeysetName) {
        val stops = mapOf<String, Pair<(TestApp) -> Unit, (TestApp) -> Unit>>(
            "$name, the phone is full" to Pair({ it.fillPhoneFor(name) }, { }),
            "$name, no copy can be made" to Pair({ it.setAsideFolder.writeText("no folder") }, { assertTrue(it.setAsideFolder.delete()) }),
        )
        for ((why, stop) in stops) {
            val run = running(moving = name == KeysetName.FILE_KEY_OLD)
            val file = File(run.app.folder, name.text)
            hurts.getValue("a changed byte")(file)
            val damaged = file.readBytes()
            val isFull = "full" in why
            stop.first(run.app)

            assertFalse(why, run.crypto.status().let { it.filesCanBeGivenUp || it.filesStopEveryKey })
            assertArrayEquals("$why: nothing is written over", damaged, file.readBytes())
            if (isFull) stop.first(run.app)
            assertThrows(why, IllegalStateException::class.java) { run.crypto.setup.giveUpDamagedFileKeys() }
            if (isFull) stop.first(run.app)
            assertEquals(why, BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { run.crypto.setup.storeDerivedKeys(recoveryKey) })
            assertNotNull("$why: the file still opens", run.crypto.files.unwrap(fileId, run.wrapped))

            stop.second(run.app)
            run.crypto.status()
            assertNotNull("$why, and then not any more", run.app.open().files.unwrap(fileId, run.wrapped))
        }
    }

    /** A first recovery key keeps the random key that only memory still holds, as `file-key-old`. */
    @Test
    fun theWordsKeepAKeyInMemoryWhoseFileIsDamaged() {
        val run = running()
        hurts.getValue("only zeros")(File(run.app.folder, "file-key"))

        assertEquals(KeySetupResult.STORED, run.crypto.setup.storeDerivedKeys(recoveryKey))

        assertEquals(listOf("~file-key", "file-key", "file-key-old", "file-key", "backup", "note", "record"), run.app.store.changes)
        val after = run.app.open()
        assertTrue(after.setup.fileKeyMoveIsPending())
        assertNotNull(after.files.unwrap(fileId, run.wrapped))
    }

    /** One read that fails hides the damage. The words then store nothing, or lose nothing, and the next try works. */
    @Test
    fun aReadThatFailsBesideTheDamageCostsNoKeyInMemory() {
        for (n in 1..12) {
            val run = running(moving = true)
            hurts.getValue("a changed byte")(File(run.app.folder, "file-key-old"))
            run.app.failOnlyRead(KeysetName.FILE_KEY_OLD, n)
            try {
                run.crypto.setup.storeDerivedKeys(recoveryKey)
            } catch (failed: BlobException) {
                assertEquals("read $n", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, failed.answer)
            }
            run.app.readFails = null
            assertNotNull("read $n: the file still opens", run.crypto.files.unwrap(fileId, run.wrapped))
            run.crypto.status()
            assertNotNull("read $n: and in the next run", run.app.open().files.unwrap(fileId, run.wrapped))
        }
    }

    /**
     * The file or its hardware key is gone, and two looks in a row cannot
     * say so: then nobody saw that the keyset is only in memory. The words
     * must not write over its file. The next try stores it again first.
     */
    @Test
    fun aKeyThatIsOnlyInMemoryStaysAlsoWhenTwoLooksInARowFail() {
        for (n in 1..12) {
            val run = running()
            assertTrue(File(run.app.folder, "file-key").delete())
            var looks = 0
            run.app.store.lookFails = { it == KeysetName.FILE_KEY && ++looks in n..n + 1 }
            try {
                run.crypto.setup.storeDerivedKeys(recoveryKey)
            } catch (failed: BlobException) {
                assertEquals("look $n", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, failed.answer)
            }
            run.app.store.lookFails = null
            assertNotNull("look $n: the file still opens", run.crypto.files.unwrap(fileId, run.wrapped))
            assertEquals("look $n", KeySetupResult.STORED, run.crypto.setup.storeDerivedKeys(recoveryKey))
            assertNotNull("look $n: and in the next run", run.app.open().files.unwrap(fileId, run.wrapped))
        }
    }

    /** So does the end of the move of the file keys, for a damaged database that is put aside. */
    @Test
    fun theEndOfTheMoveKeepsAKeyInMemoryWhoseFileIsDamaged() {
        val run = running(moving = true)
        hurts.getValue("only zeros")(File(run.app.folder, "file-key-old"))

        run.crypto.setup.finishFileKeyMove(keepOld = true)

        run.app.open()
        val kept = run.app.vault.look(KeysetName.FILE_KEY_KEPT)
        assertTrue("$kept", kept is Stored.Open)
        assertTrue(run.app.vault.isMissing(KeysetName.FILE_KEY_OLD))
    }

    /** Keeping the recovery key writes another key file. That must not drop the keyset whose own file is damaged. */
    @Test
    fun aChangeOfAnotherKeyFileCostsNoKeyInMemory() {
        for ((how, hurt) in hurts) {
            val run = running(moving = true)
            hurt(File(run.app.folder, "file-key-old"))

            run.crypto.setup.beginKeepRecoveryKey(recoveryKey)!!.finish()

            assertNotNull("$how: the file still opens", run.crypto.files.unwrap(fileId, run.wrapped))
            run.crypto.status()
            assertNotNull("$how: and in the next run", run.app.open().files.unwrap(fileId, run.wrapped))
        }
    }

    /** The screen turns off: the keys leave memory. One that no words bring back is stored again before, if the phone still allows it. */
    @Test
    fun aScreenThatTurnsOffCostsNoKeyWhoseFileIsDamaged() {
        for ((how, hurt) in hurts) for (locked in listOf(false, true)) for (moving in listOf(false, true)) {
            val run = running(moving)
            hurt(File(run.app.folder, if (moving) "file-key-old" else "file-key"))

            run.app.hardware.phoneLocked = locked
            run.crypto.onScreenOff()
            run.app.hardware.phoneLocked = false

            val opens = TestKeys.answerOf { run.crypto.files.unwrap(fileId, run.wrapped) } == null
            assertEquals("$how, the phone is locked: $locked, moving: $moving. No key stays in memory", !locked, opens)
        }
    }

    /** No later use tries again then. So one read, look or write that fails only for a moment must not cost the key. */
    @Test
    fun oneFaultWhileTheScreenTurnsOffCostsNoKey() {
        val losses = mapOf<String, (TestApp, String) -> Unit>(
            "damaged" to { app, name -> hurts.getValue("only zeros")(File(app.folder, name)) },
            "gone" to { app, name -> assertTrue(File(app.folder, name).delete()) },
            "without its hardware key" to { app, _ -> app.hardware.lose(app.keyOf(KeysetName.FILE_KEY)!!) },
        )
        val faults = buildMap<String, (TestApp) -> Unit> {
            for (name in KeysetName.entries) for (n in 1..6) {
                put("read $n of ${name.text} fails") { it.failOnlyRead(name, n) }
                put("look $n at ${name.text} fails") { it.store.failOnlyLook(name, n) }
            }
            put("the phone is full for one write of file-key") { it.fillPhoneFor(KeysetName.FILE_KEY) }
            put("the phone is full for one write of file-key-old") { it.fillPhoneFor(KeysetName.FILE_KEY_OLD) }
            put("one flush fails") { it.nextFlushFails = true }
        }
        val lost = mutableListOf<String>()
        for (moving in listOf(false, true)) for ((loss, lose) in losses) for ((fault, cause) in faults) {
            val run = running(moving)
            lose(run.app, if (moving) "file-key-old" else "file-key")
            cause(run.app)

            run.crypto.onScreenOff()

            run.app.readFails = null
            run.app.nextFlushFails = false
            if (runCatching { run.app.open().files.unwrap(fileId, run.wrapped) }.isFailure) lost += "moving: $moving, $loss, $fault"
        }
        assertEquals(emptyList<String>(), lost)
    }

    /**
     * Behind the app lock, a damaged file may not say any more which key it
     * needs. The app must not turn its lock off by itself: the words do it.
     */
    @Test
    fun aKeyThatCameThroughThePromptIsNotStoredWithoutOne() {
        val app = TestApp(temporary.newFolder())
        app.open().setup.storeDerivedKeys(recoveryKey)
        val crypto = app.open()
        val wrapped = crypto.files.wrap(fileId, crypto.files.newFileKey())
        crypto.appLock.beginTurnOn(crypto.setup.checkAllWords(recoveryKey)!!).finish()
        val locked = app.open()
        locked.appLock.beginUnlock().finish()
        hurts.getValue("only zeros")(File(app.folder, "file-key"))
        val before = app.snapshot()

        assertTrue(locked.status().let { !it.appLockIsCertain && it.needsRepair && !it.filesCanBeGivenUp })
        assertEquals(before, app.snapshot())
        assertNotNull("the unlocked app goes on", locked.files.unwrap(fileId, wrapped))

        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertNotNull(app.open().files.unwrap(fileId, wrapped))
        assertEquals(AppLockState.OFF, app.open().appLock.state())
    }

    /** Once the Lock key is gone and the key is stored without a prompt, a damage after that is repaired from memory too. */
    /** One wrong read can name a Lock key that was never made. That is no reset of the app lock, so it stays on. */
    @Test
    fun oneWrongReadNeverTurnsTheAppLockOff() {
        val uses = mapOf<String, (ShkCrypto, ByteArray) -> Any?>(
            "a file opens" to { crypto, wrapped -> crypto.files.unwrap(fileId, wrapped) },
            "a new file" to { crypto, _ -> crypto.files.newFileKey() },
            "the state of the app lock" to { crypto, _ -> crypto.appLock.state() },
            "the security screen" to { crypto, _ -> crypto.status() },
            "the screen turns off" to { crypto, _ -> crypto.onScreenOff() },
        )
        for ((use, run) in uses) for (n in 1..8) {
            val app = TestApp(temporary.newFolder())
            app.open().setup.storeDerivedKeys(recoveryKey)
            val wrapped = app.open().files.wrap(fileId, app.open().files.newFileKey())
            val crypto = app.open()
            crypto.appLock.beginTurnOn(crypto.setup.checkAllWords(recoveryKey)!!).finish()
            crypto.appLock.beginUnlock().finish()
            val lockKey = app.keyOf(KeysetName.FILE_KEY)
            assertEquals(HardwareKeyKind.LOCK, lockKey?.kind)

            app.misreadOnce(KeysetName.FILE_KEY, n, TestApp::namesAnotherHardwareKey)
            try {
                run(crypto, wrapped)
            } catch (failed: BlobException) {
                assertEquals("$use, read $n", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, failed.answer)
            }
            app.readsWrong = null

            assertEquals("$use, read $n: the same Lock key", lockKey, app.keyOf(KeysetName.FILE_KEY))
            assertEquals("$use, read $n", AppLockState.ON, app.open().appLock.state())
        }
    }

    @Test
    fun afterAResetOfTheAppLockTheKeyNeedsNoPromptAnyMore() {
        val app = TestApp(temporary.newFolder())
        app.open().setup.storeDerivedKeys(recoveryKey)
        val crypto = app.open()
        val wrapped = crypto.files.wrap(fileId, crypto.files.newFileKey())
        crypto.appLock.beginTurnOn(crypto.setup.checkAllWords(recoveryKey)!!).finish()
        app.hardware.removeScreenLock()
        assertNotNull(crypto.files.unwrap(fileId, wrapped))
        assertEquals(HardwareKeyKind.UNLOCKED, app.keyOf(KeysetName.FILE_KEY)!!.kind)
        hurts.getValue("only zeros")(File(app.folder, "file-key"))

        assertFalse(crypto.status().needsRepair)

        assertNotNull(app.open().files.unwrap(fileId, wrapped))
    }

    /** The app lock is off again, so nothing keeps the app from storing the key by itself. */
    @Test
    fun afterTheAppLockIsOffTheKeyNeedsNoPromptAnyMore() {
        val app = TestApp(temporary.newFolder())
        app.open().setup.storeDerivedKeys(recoveryKey)
        val crypto = app.open()
        val wrapped = crypto.files.wrap(fileId, crypto.files.newFileKey())
        crypto.appLock.beginTurnOn(crypto.setup.checkAllWords(recoveryKey)!!).finish()
        crypto.appLock.turnOff()
        crypto.onScreenOff()
        assertNotNull(crypto.files.unwrap(fileId, wrapped))
        hurts.getValue("only zeros")(File(app.folder, "file-key"))

        assertFalse(crypto.status().needsRepair)

        assertNotNull(app.open().files.unwrap(fileId, wrapped))
    }

    /** Starting over keeps the old keys, so it needs their files whole. No file has to be given up first. */
    @Test
    fun aStartOverKeepsAKeyInMemoryWhoseFileIsDamaged() {
        for (name in listOf("file-key", "file-key-old")) {
            val run = running(moving = true)
            assertTrue(File(run.app.folder, "record").delete())
            hurts.getValue("a changed byte")(File(run.app.folder, name))

            assertEquals(name, StartOverResult.STORED, run.crypto.setup.startOver(RecoveryKey.ofBytes(ByteArray(32) { 9 })))

            assertNotNull("$name: the file still opens", run.app.open().files.unwrap(fileId, run.wrapped))
        }
    }

    /** What the app does not hold any more, it cannot store again. */
    @Test
    fun aKeyThatLeftMemoryIsGivenUpAsBefore() {
        val run = running()
        run.crypto.onScreenOff()
        hurts.getValue("a changed byte")(File(run.app.folder, "file-key"))
        assertTrue(run.crypto.status().filesCanBeGivenUp)
        run.crypto.setup.giveUpDamagedFileKeys()
        assertNull(run.app.keyOf(KeysetName.FILE_KEY))
    }
}
