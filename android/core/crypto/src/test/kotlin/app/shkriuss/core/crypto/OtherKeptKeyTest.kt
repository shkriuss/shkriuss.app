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
}
