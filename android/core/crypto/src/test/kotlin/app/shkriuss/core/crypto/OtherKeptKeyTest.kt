package app.shkriuss.core.crypto

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A kept recovery key that is not the one the app has its keys from (item
 * 16 of "What the tests must cover" in crypto-design.md): the app shows
 * its words, but never uses it for another app or as a proof, and a start
 * over leaves none behind.
 */
class OtherKeptKeyTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val old = TestKeys.vectorRecoveryKey()
    private val own = RecoveryKey.ofBytes(ByteArray(32) { (it + 100).toByte() })
    private val asker = AppName.of("notes")

    /**
     * The app kept the recovery key [old]. Then every key file but the
     * kept one went missing, with the note, so that nothing could check
     * the words [own] that the user entered.
     */
    private fun appThatKeepsAnotherKey(): TestApp {
        val app = TestApp(temporary.newFolder())
        setUp(app, old)
        listOf(KeysetName.RECORD, KeysetName.BACKUP, KeysetName.FILE_KEY).forEach { delete(app, it) }
        assertTrue(app.note.delete())
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(own))
        return app
    }

    private fun setUp(app: TestApp, key: RecoveryKey) {
        val crypto = app.open()
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(key))
        crypto.setup.beginKeepRecoveryKey(key)!!.finish()
    }

    private fun delete(app: TestApp, name: KeysetName) = assertTrue(File(app.folder, name.text).delete())

    private fun joinRequest(): DeviceJoinRequest =
        DeviceJoinRequest.of(ByteArray(16) { 7 }, "https://sync.example.workers.dev", TestKeys.syncApp().sync.makeDeviceKey(1).publicKey)!!

    private fun recoveryFile(app: TestApp) = File(app.folder, "recovery")

    private fun assertIsAnotherKey(what: String, step: PromptStep<*>) {
        try {
            step.finish()
            fail("$what: used another recovery key")
        } catch (refused: BlobException) {
            assertEquals(what, BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY, refused.answer)
            assertEquals(what, old.keyId, refused.keyId)
        }
    }

    @Test
    fun itsWordsShowButItIsNeverUsedAsTheAppsOwn() {
        val app = appThatKeepsAnotherKey()
        val before = app.snapshot()
        val setup = app.open().setup

        val shown = setup.beginShowRecoveryKey().finish()
        assertEquals("the words show: an old backup may need them", old.words(), shown.words())
        assertTrue("and the screen can say whose they are", setup.isOfAnotherKey(shown))

        assertIsAnotherKey("keys for another app", setup.beginHandOver(asker))
        assertIsAnotherKey("a check of the words", setup.beginReadOwnRecoveryKey())
        assertIsAnotherKey("a join", setup.beginSignDevice(joinRequest()))
        assertNull("no proof for the app lock", setup.checkFourWords(shown, (1..4).associateWith { shown.words()[it - 1] }))
        assertEquals("nothing changed", before, app.snapshot())
    }

    /** Other apps then do not take it for a keeper any more. But nobody has seen the words, and they can be the only copy. */
    @Test
    fun aRefusedUseSaysThatTheAppKeepsAnotherKeyAndAllowsNothing() {
        val uses = mapOf<String, (KeySetup) -> PromptStep<*>>(
            "keys for another app" to { it.beginHandOver(asker) },
            "a check of the words" to { it.beginReadOwnRecoveryKey() },
            "a join" to { it.beginSignDevice(joinRequest()) },
        )
        for ((what, use) in uses) {
            val app = appThatKeepsAnotherKey()
            val crypto = app.open()
            assertTrue(what, crypto.status().let { it.keepsRecoveryKey && !it.keepsOtherKey })

            assertIsAnotherKey(what, use(crypto.setup))

            assertTrue(what, crypto.status().let { !it.keepsRecoveryKey && it.keepsOtherKey })
            assertFalse("$what: nothing may take its place", crypto.setup.keepsNoRecoveryKey())
            assertNull(what, crypto.setup.beginKeepRecoveryKey(own))
            delete(app, KeysetName.BACKUP)
            assertFalse(what, crypto.status().canStartOver)
            assertEquals(what, StartOverResult.NOT_OFFERED, crypto.setup.startOver(own))

            crypto.setup.otherKeyWasShown(crypto.setup.beginShowRecoveryKey().finish())
            assertIsAnotherKey("$what, again", use(crypto.setup))

            assertTrue("$what: what was shown stays so", crypto.setup.keepsNoRecoveryKey() && crypto.status().canStartOver)
        }
    }

    /** The user has only the words that the phone itself keeps, enters them and starts over: the phone goes on keeping them. */
    @Test
    fun aStartOverWithTheKeptWordsLeavesThemWhereTheyAre() {
        val app = appThatKeepsAnotherKey()
        delete(app, KeysetName.BACKUP)
        val before = recoveryFile(app).readBytes()
        val crypto = app.open()
        crypto.setup.otherKeyWasShown(crypto.setup.beginShowRecoveryKey().finish())

        assertEquals(StartOverResult.STORED, crypto.setup.startOver(old))

        assertArrayEquals(before, recoveryFile(app).readBytes())
        assertFalse(File(app.setAsideFolder, "recovery-1").exists())
        listOf(crypto, app.open()).forEach {
            assertTrue(it.status().let { status -> status.keepsRecoveryKey && !status.keepsOtherKey && !status.needsRepair })
            assertNull("nothing to do", it.setup.beginKeepRecoveryKey(old))
            assertNotNull(it.setup.beginHandOver(asker).finish())
        }
    }

    /** One look at the kept file fails, or gives wrong bytes, while the user starts over with the very words it holds. */
    @Test
    fun oneBadLookAtTheKeptWordsDuringAStartOverWithThemRemovesNothing() {
        val faults = mapOf<String, (TestApp, Int) -> Unit>(
            "fails" to { app, n -> app.failOnlyRead(KeysetName.RECOVERY, n) },
            "is wrong" to { app, n -> app.misreadOnce(KeysetName.RECOVERY, n) },
        )
        for ((what, fault) in faults) {
            var stored = 0
            for (n in 1..8) {
                val app = appThatKeepsAnotherKey()
                delete(app, KeysetName.BACKUP)
                val before = recoveryFile(app).readBytes()
                val crypto = app.open()
                crypto.setup.otherKeyWasShown(crypto.setup.beginShowRecoveryKey().finish())
                fault(app, n)

                val result = crypto.setup.startOver(old)

                app.readFails = null
                app.readsWrong = null
                if (result == StartOverResult.STORED) stored++
                assertArrayEquals("read $n $what: $result", before, recoveryFile(app).readBytes())
            }
            assertTrue("a read that $what", stored > 0)
        }
    }

    /**
     * The start over with the kept words writes `record`, and storage
     * cannot say that it stays. The kept key is the app's own by then. The
     * app must not go on saying that it keeps another one.
     */
    @Test
    fun theKeptKeyIsTheAppsOwnAgainAlsoWhenTheLastWriteReportedAnError() {
        val proofs = mapOf<String, (ShkCrypto) -> Unit>(
            "the words" to { assertEquals(KeySetupResult.STORED, it.setup.storeDerivedKeys(old)) },
            "a handover" to { assertNotNull(it.setup.beginHandOver(asker).finish()) },
            "its words on the screen" to { assertFalse(it.setup.isOfAnotherKey(it.setup.beginShowRecoveryKey().finish())) },
        )
        fun appWhoseUserSawTheOtherWords() = appThatKeepsAnotherKey().also { app ->
            delete(app, KeysetName.BACKUP)
            app.open().setup.apply { otherKeyWasShown(beginShowRecoveryKey().finish()) }
        }
        val whole = appWhoseUserSawTheOtherWords()
        assertEquals(StartOverResult.STORED, KeySetup(whole.vault).startOver(old))
        assertEquals("record", whole.store.changes.last())
        for ((what, proof) in proofs) {
            val app = appWhoseUserSawTheOtherWords()
            val crypto = ShkCrypto(app.vault)
            // Only `record` is left to write.
            stopping(app, whole.store.changes.size) { crypto.setup.startOver(old) }
            app.store.stopBeforeChange = null
            app.flushFails = true
            assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.startOver(old) })
            app.flushFails = false
            assertTrue("`record` is there all the same", crypto.status().hasDerivedKeys)

            proof(crypto)

            assertTrue(what, crypto.status().let { it.keepsRecoveryKey && !it.keepsOtherKey })
        }
    }

    /** The app's own key took the place of the other one, and storage cannot say that it stays: the other one is gone all the same. */
    @Test
    fun nothingIsLeftOfTheOtherKeyWhenTheWriteOverItReportedAnError() {
        val app = appThatKeepsAnotherKey()
        val crypto = app.open()
        crypto.setup.otherKeyWasShown(crypto.setup.beginShowRecoveryKey().finish())
        val step = crypto.setup.beginKeepRecoveryKey(own)!!
        app.flushFails = true

        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { step.finish() })

        app.flushFails = false
        assertTrue(crypto.status().let { it.keepsRecoveryKey && !it.keepsOtherKey })
        assertEquals(own.words(), crypto.setup.beginShowRecoveryKey().finish().words())
    }

    /** The app has a kept key whose words nobody saw. One look at its file gives wrong bytes just when the user keeps the app's own key. */
    @Test
    fun oneWrongReadDoesNotReplaceAKeyWhoseWordsNobodySaw() {
        for (wrong in listOf<(ByteArray) -> ByteArray>({ ByteArray(it.size) }, TestApp::namesAnotherHardwareKey)) for (n in 1..4) {
            val app = appThatKeepsAnotherKey()
            val before = recoveryFile(app).readBytes()
            val crypto = app.open()
            app.misreadOnce(KeysetName.RECOVERY, n, wrong)

            val step = try {
                crypto.setup.beginKeepRecoveryKey(own)
            } catch (refused: BlobException) {
                assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, refused.answer)
                null
            }

            app.readsWrong = null
            assertNull("read $n", step)
            assertArrayEquals("read $n", before, recoveryFile(app).readBytes())
            assertEquals("read $n", old.words(), crypto.setup.beginShowRecoveryKey().finish().words())
        }
    }

    @Test
    fun onceItsWordsWereShownTheAppsOwnKeyTakesItsPlace() {
        val app = appThatKeepsAnotherKey()
        val before = recoveryFile(app).readBytes()
        val guard = app.keyOf(KeysetName.RECOVERY)!!
        val crypto = app.open()
        assertNull("before that, the kept copy could be the only one", crypto.setup.beginKeepRecoveryKey(own))
        assertTrue(crypto.status().let { it.keepsRecoveryKey && !it.keepsOtherKey })

        crypto.setup.otherKeyWasShown(crypto.setup.beginShowRecoveryKey().finish())

        assertTrue(crypto.setup.keepsNoRecoveryKey())
        assertFalse(crypto.status().let { it.keepsRecoveryKey || it.needsRepair || it.canStartOver })
        assertTrue("a screen can offer to show its words again", crypto.status().keepsOtherKey)
        assertEquals("they can be shown once more", old.words(), crypto.setup.beginShowRecoveryKey().finish().words())
        assertTrue("another run has not shown them", app.open().status().keepsRecoveryKey)

        crypto.setup.beginKeepRecoveryKey(own)!!.finish()

        assertArrayEquals(before, File(app.setAsideFolder, "recovery-1").readBytes())
        assertFalse(guard.alias in app.hardware.existing())
        listOf(crypto, app.open()).forEach {
            assertTrue(it.status().let { status -> status.keepsRecoveryKey && !status.keepsOtherKey })
            assertFalse(it.setup.keepsNoRecoveryKey())
            val shown = it.setup.beginShowRecoveryKey().finish()
            assertEquals(own.words(), shown.words())
            assertFalse(it.setup.isOfAnotherKey(shown))
            assertNotNull(it.setup.beginHandOver(asker).finish())
        }
    }

    @Test
    fun theAppsOwnKeyIsNeverTakenForAnother() {
        val app = TestApp(temporary.newFolder())
        setUp(app, own)
        val crypto = app.open()

        val shown = crypto.setup.beginReadOwnRecoveryKey().finish()
        assertEquals(own.words(), shown.words())
        assertFalse(crypto.setup.isOfAnotherKey(shown))
        crypto.setup.otherKeyWasShown(shown)

        assertTrue(crypto.status().keepsRecoveryKey)
        assertNull("it is kept already", crypto.setup.beginKeepRecoveryKey(own))
    }

    /** `record` decides, then `backup`, then the note. Without all three the kept key can bring everything back. */
    @Test
    fun whateverIsLeftOfTheAppsKeysSaysWhoseTheKeptOneIs() {
        val left = mapOf<String, (TestApp) -> Unit>(
            "all of them" to {},
            "backup, beside a note that names the other key" to { app ->
                delete(app, KeysetName.RECORD)
                app.note.writeBytes(old.keyId.toBytes())
            },
            "the note" to { app -> listOf(KeysetName.RECORD, KeysetName.BACKUP).forEach { delete(app, it) } },
        )
        for ((what, lose) in left) {
            val another = appThatKeepsAnotherKey().also(lose).open().setup
            assertTrue(what, another.isOfAnotherKey(old))
            assertIsAnotherKey(what, another.beginHandOver(asker))

            val ownKept = TestApp(temporary.newFolder()).also { setUp(it, own) }.also(lose).open().setup
            assertFalse(what, ownKept.isOfAnotherKey(own))
            assertNotNull(what, ownKept.beginHandOver(asker).finish())
        }
        val nothingIsLeft = appThatKeepsAnotherKey().also { app ->
            listOf(KeysetName.RECORD, KeysetName.BACKUP).forEach { delete(app, it) }
            assertTrue(app.note.delete())
        }.open().setup
        assertFalse(nothingIsLeft.isOfAnotherKey(old))
        assertNotNull(nothingIsLeft.beginHandOver(asker).finish())
    }

    /** While nobody can tell, the words show without a warning, and nothing is handed over. */
    @Test
    fun aRecordThatCannotBeReadNowDecidesNothing() {
        for (app in listOf(appThatKeepsAnotherKey(), TestApp(temporary.newFolder()).also { setUp(it, own) })) {
            app.unreadable = setOf(KeysetName.RECORD)
            val setup = app.open().setup

            val shown = setup.beginShowRecoveryKey().finish()
            assertFalse(setup.isOfAnotherKey(shown))
            setup.otherKeyWasShown(shown)
            assertFalse(setup.keepsNoRecoveryKey())
            assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { setup.beginHandOver(asker).finish() })
        }
    }

    // A start over leaves no old recovery key behind.

    /** What makes a kept key useless, so that starting over is offered. */
    private val useless = mapOf<String, (TestApp, ShkCrypto) -> Unit>(
        // The Keystore was wrong twice: a later run would show the old words as the new ones.
        "two prompts found it damaged" to { app, crypto ->
            app.hardware.refusesAtFinish += app.keyOf(KeysetName.RECOVERY)!!.alias
            assertEquals(TestKeys.DAMAGED_THE_SECOND_TIME, TestKeys.answersOfTwo { crypto.setup.beginShowRecoveryKey().finish() })
            app.hardware.refusesAtFinish.clear()
        },
        "its first bytes are damaged" to { app, _ -> recoveryFile(app).writeBytes(byteArrayOf(1, 2, 3)) },
        "its Recovery guard is gone" to { app, _ -> app.hardware.lose(app.keyOf(KeysetName.RECOVERY)!!) },
    )

    @Test
    fun aStartOverMovesAKeptKeyThatIsOfNoUseAsideAsItsLastStep() {
        for ((what, hurt) in useless) {
            val app = TestApp(temporary.newFolder())
            setUp(app, old)
            val crypto = app.open()
            hurt(app, crypto)
            val bytes = recoveryFile(app).readBytes()
            delete(app, KeysetName.BACKUP)
            assertTrue(what, crypto.status().canStartOver)

            assertEquals(what, StartOverResult.STORED, crypto.setup.startOver(own))

            assertEquals(what, listOf("record", "~recovery", "-recovery"), app.store.changes.takeLast(3))
            assertArrayEquals(what, bytes, File(app.setAsideFolder, "recovery-1").readBytes())
            val later = app.open()
            assertTrue(what, later.setup.keepsNoRecoveryKey())
            assertFalse(what, later.status().let { it.keepsRecoveryKey || it.needsRepair || it.setupIsUnfinished })
            later.setup.beginKeepRecoveryKey(own)!!.finish()
            assertEquals(what, own.words(), app.open().setup.beginShowRecoveryKey().finish().words())
        }
    }

    @Test
    fun aKeptKeyThatCannotBeMovedAsideNowNeverPassesForTheNewOne() {
        val (_, hurt) = useless.entries.first()
        val app = TestApp(temporary.newFolder())
        setUp(app, old)
        val crypto = app.open()
        hurt(app, crypto)
        delete(app, KeysetName.BACKUP)
        app.cannotDelete = setOf("recovery")

        assertEquals("the app has its new keys all the same", StartOverResult.STORED, crypto.setup.startOver(own))

        app.cannotDelete = emptySet()
        val later = app.open()
        assertTrue(later.status().let { it.hasDerivedKeys && it.keepsRecoveryKey })
        assertTrue(later.setup.isOfAnotherKey(later.setup.beginShowRecoveryKey().finish()))
        assertIsAnotherKey("keys for another app", later.setup.beginHandOver(asker))
    }

    /** A stop at any point, and the same words again: the app has its new keys, and never takes the old kept key for its own. */
    @Test
    fun aStopNeverLeavesTheOldKeyAsTheAppsOwn() {
        val (_, hurt) = useless.entries.first()
        for (stop in 1..10) {
            val app = TestApp(temporary.newFolder())
            setUp(app, old)
            val crypto = app.open()
            hurt(app, crypto)
            delete(app, KeysetName.BACKUP)
            app.store.stopBeforeChange = app.store.changes.size + stop
            try {
                crypto.setup.startOver(own)
            } catch (_: Stopped) {
                // The app stopped here.
            }

            val later = app.open()
            val setup = later.setup
            if (later.status().hasDerivedKeys && later.status().keyId == own.keyId && setup.keepsRecoveryKey()) {
                assertTrue("stop $stop", setup.isOfAnotherKey(setup.beginShowRecoveryKey().finish()))
                assertIsAnotherKey("stop $stop", setup.beginHandOver(asker))
            }
            if (!setup.keepsNoRecoveryKey() && !later.status().hasDerivedKeys) {
                assertTrue("stop $stop: the kept key still counts, and shows its words", later.status().setupIsUnfinished)
                assertEquals("stop $stop", old.words(), setup.beginShowRecoveryKey().finish().words())
            }
        }
    }

    /**
     * One run read the kept key as damaged, the user started over, and the
     * app stopped. The next run reads the kept key well and offers no start
     * over again. So its words, or the new ones, must finish the setup, also
     * after another stop, and every file must still open.
     */
    @Test
    fun afterAStopTheKeptWordsOrTheNewOnesFinishTheSetup() {
        assertTrue("the old words led back", waysBackAfterTheLossOf(KeysetName.RECORD) > 0)
    }

    /** Then `file-key-old` never held the key of the kept words, and only the old `backup` says that they lead back. */
    @Test
    fun soTheyDoAfterTheLossOfTheKeyOfTheFiles() {
        assertTrue("the old words led back", waysBackAfterTheLossOf(KeysetName.FILE_KEY) > 0)
    }

    /** Stops the start over, and the words that finish it, at every change. Counts how often the old words took the place of the new `file-key`. */
    private fun waysBackAfterTheLossOf(lost: KeysetName): Int {
        val (_, hurt) = useless.entries.first()
        var ledBack = 0
        for (stop in 1..10) for (secondStop in 0..6) {
            val app = TestApp(temporary.newFolder())
            val wrapped = mutableMapOf(1 to addFile(app.open(), 1))
            setUp(app, old)
            wrapped[2] = addFile(app.open(), 2)
            delete(app, lost)
            val crypto = app.open()
            hurt(app, crypto)
            assertTrue(crypto.status().canStartOver)
            stopping(app, stop) { crypto.setup.startOver(own) }
            if (app.vault.isStored(KeysetName.FILE_KEY)) wrapped[3] = addFile(app.open(), 3)
            val case = "$lost, stop $stop, then $secondStop"
            if (app.open().status().let { it.hasDerivedKeys || it.canStartOver }) continue

            val right = listOf(old, own).filter { app.open().setup.mayTakeKeysOf(it.keyId.toString()) }
            assertEquals("$case: one of the two finishes it", 1, right.size)
            if (right.single() == old && keysOf(app, KeysetName.FILE_KEY) == listOf(own.keyId)) ledBack++
            val later = app.open()
            if (secondStop > 0) stopping(app, secondStop) { later.setup.storeDerivedKeys(right.single()) }
            assertEquals(case, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(right.single()))

            // Only the old words bring a lost file-key back: the user was warned.
            if (lost == KeysetName.FILE_KEY && right.single() == own) wrapped.remove(2)
            wrapped.forEach { (n, bytes) -> assertNotNull("$case, file $n", app.open().files.unwrap(fileId(n), bytes)) }
            assertEquals(case, right.single().keyId, app.open().status().keyId)
        }
        return ledBack
    }

    private fun keysOf(app: TestApp, name: KeysetName): List<KeyId> {
        app.open()
        return (app.vault.look(name) as? Stored.Open)?.let { KeysetCodec.keyIds(it.keyset) }.orEmpty()
    }

    /** Runs [work] in the last run of [app] and stops it before its change number [stop]. */
    private fun stopping(app: TestApp, stop: Int, work: () -> Unit) {
        app.store.stopBeforeChange = app.store.changes.size + stop
        try {
            work()
        } catch (_: Stopped) {
            // The app stopped here.
        }
    }

    private fun fileId(number: Int) = "00000000-0000-4000-8000-%012d".format(number)

    private fun addFile(crypto: ShkCrypto, number: Int): ByteArray = crypto.files.wrap(fileId(number), crypto.files.newFileKey())
}
