package app.shkriuss.core.crypto

import android.security.keystore.KeyPermanentlyInvalidatedException
import app.shkriuss.core.crypto.fixtures.SoftwareHardwareKeys
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.IllegalBlockSizeException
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
 * The rules for making, replacing and losing a hardware key
 * (crypto-design.md). A keyset file under a hardware key can be the only
 * way to a user's files, so a mistake, a Keystore that fails for a moment
 * or a stop in the middle must never destroy it.
 */
class HardwareKeyRulesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val recoveryKey = TestKeys.vectorRecoveryKey()
    private val recordId = "00112233-4455-4677-8899-aabbccddeeff"

    private fun appWithKeys(hardware: SoftwareHardwareKeys = SoftwareHardwareKeys()): TestApp =
        TestApp(temporary.newFolder(), hardware).also {
            assertEquals(KeySetupResult.STORED, it.open().setup.storeDerivedKeys(recoveryKey))
        }

    /** An app whose only keyset file is that of [name]. So no other file keeps the hardware key it is under. */
    private fun appWithOnly(name: KeysetName): TestApp {
        val app = appWithKeys()
        app.open().setup.beginKeepRecoveryKey(recoveryKey)!!.finish()
        listOf(KeysetName.FILE_KEY_OLD, KeysetName.FILE_KEY_KEPT).forEach { kept ->
            app.vault.locked { app.vault.wrapAndStore(kept, TestKeys.derived(recoveryKey).fileKey, unlocked(1)) }
        }
        KeysetName.entries.filter { it != name }.forEach { assertTrue(File(app.folder, it.text).delete()) }
        app.open()
        assertEquals("$name", setOf(app.keyOf(name)!!.alias), app.hardware.existing())
        return app
    }

    private fun background(number: Int) = HardwareKeyRef(HardwareKeyKind.BACKGROUND, number)

    private fun unlocked(number: Int) = HardwareKeyRef(HardwareKeyKind.UNLOCKED, number)

    @Test
    fun aliasesAndNumbers() {
        assertEquals("shk.background.1", background(1).alias)
        assertEquals("shk.unlocked.7", unlocked(7).alias)
        assertEquals("shk.lock.3", HardwareKeyRef(HardwareKeyKind.LOCK, 3).alias)
        assertEquals("shk.recovery.12", HardwareKeyRef(HardwareKeyKind.RECOVERY_GUARD, 12).alias)
        HardwareKeyKind.entries.forEach { kind ->
            assertEquals(HardwareKeyRef(kind, 41), HardwareKeyRef.ofAlias(HardwareKeyRef(kind, 41).alias))
        }
        listOf("shk.lock.0", "shk.lock.03", "shk.lock.", "shk.other.1", "lock.1", "shk.lock.1.2", "shk.lock.99999999999")
            .forEach { assertEquals(it, null, HardwareKeyRef.ofAlias(it)) }
    }

    /**
     * Android's Keystore answers a wrong tag with an exception of its own.
     * The parent of that exception is also the answer to a call that it
     * took for a wrong one, and then the blob can be as good as ever.
     */
    @Test
    fun onlyAWrongTagMeansThatABlobIsDamaged() {
        assertTrue(HardwareKeyFailure.of(AEADBadTagException()) is HardwareBlobRefused)
        assertTrue(HardwareKeyFailure.of(KeyPermanentlyInvalidatedException()) is HardwareKeyGone)
        listOf(
            BadPaddingException(),
            IllegalBlockSizeException(),
            InvalidKeyException(),
            GeneralSecurityException(),
            ProviderException(),
            IllegalStateException(),
        ).forEach { assertTrue("$it", HardwareKeyFailure.of(it) is HardwareKeyNotUsable) }
    }

    @Test
    fun eachKeysetIsUnderTheKindOfKeyThePageNames() {
        val app = appWithKeys()
        assertEquals(background(1), app.keyOf(KeysetName.RECORD))
        assertEquals(unlocked(1), app.keyOf(KeysetName.BACKUP))
        assertEquals(unlocked(1), app.keyOf(KeysetName.FILE_KEY))
        assertEquals(setOf("shk.background.1", "shk.unlocked.1"), app.hardware.existing())
    }

    @Test
    fun rule1And2AKeystoreThatFailsLosesNothing() {
        val app = appWithKeys()
        val before = app.snapshot()
        val keys = app.hardware.existing()

        app.hardware.keystoreFails = true
        val crypto = app.open()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.records.seal(recordId, ByteArray(1)) })
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.storeDerivedKeys(recoveryKey) })
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.files.wrap(recordId, crypto.files.newFileKey()) })
        assertEquals("no key was made again", emptyList<HardwareKeyRef>(), app.hardware.made.drop(2))
        assertEquals("no key was deleted", emptyList<HardwareKeyRef>(), app.hardware.deleted)
        assertEquals("no file was changed", before, app.snapshot())
        assertEquals(keys, app.hardware.existing())

        app.hardware.keystoreFails = false
        assertNotNull(app.open().records.seal(recordId, ByteArray(1)))
    }

    @Test
    fun rule1ALockedPhoneIsNotALostKey() {
        val app = appWithKeys()
        val before = app.snapshot()
        app.hardware.phoneLocked = true
        val crypto = app.open()

        // The record keyset works while the phone is locked. The others wait.
        assertNotNull(crypto.records.seal(recordId, ByteArray(1)))
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.backups.keyId() })
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.files.unwrap(recordId, ByteArray(60)) })
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.storeDerivedKeys(recoveryKey) })
        assertEquals(before, app.snapshot())
        assertEquals(emptyList<HardwareKeyRef>(), app.hardware.deleted)
    }

    @Test
    fun rule2ADamagedFileUnderALivingKeyIsWrittenOverOnlyWithProvenWordsAndIsKeptAside() {
        val app = appWithKeys()
        val file = File(app.folder, "record")
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        val damaged = file.readBytes()
        val before = app.snapshot()

        // Other words prove nothing: nothing is written.
        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { app.open().records.seal(recordId, ByteArray(1)) })
        assertEquals(KeySetupResult.DIFFERENT_RECOVERY_KEY, app.open().setup.storeDerivedKeys(RecoveryKey.newRandom()))
        assertEquals(before, app.snapshot())

        // The right words, proven by the other keysets: the damaged file is kept aside and the keyset stored again.
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals(listOf("~record", "record"), app.store.changes)
        assertArrayEquals(damaged, File(app.setAsideFolder, "record-1").readBytes())
        assertNotNull(app.open().records.seal(recordId, ByteArray(1)))
    }

    @Test
    fun aLostHardwareKeyIsReplacedByOneWithTheNextNumberAndTheWordsBringItsKeysetsBack() {
        val app = appWithKeys()
        val sealed = app.open().records.seal(recordId, "kept".toByteArray())
        app.hardware.lose(background(1))

        val crypto = app.open()
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.records.open(recordId, sealed) })
        assertTrue("the file says the app had its keys", crypto.status().hasDerivedKeys)

        // The words bring back what the lost key held. The other keysets are left as they are.
        assertEquals(KeySetupResult.STORED, crypto.setup.storeDerivedKeys(recoveryKey))
        assertEquals(listOf("record"), app.store.changes)
        assertEquals(background(2), app.keyOf(KeysetName.RECORD))
        assertEquals("kept", String(app.open().records.open(recordId, sealed)))
    }

    @Test
    fun rule4TheNextNumberCountsAliasesThatExistAndNumbersThatFilesName() {
        val app = appWithKeys()
        app.open()
        // An alias that exists and that no file names.
        app.hardware.put(background(6), ByteArray(32))
        assertEquals(background(7), app.vault.locked { app.vault.newKey(HardwareKeyKind.BACKGROUND) })
        // A number that only a file names: its key is gone.
        app.hardware.lose(unlocked(1))
        assertEquals(unlocked(2), app.vault.locked { app.vault.newKey(HardwareKeyKind.UNLOCKED) })
        // A kind with no key yet starts at 1.
        assertEquals(HardwareKeyRef(HardwareKeyKind.LOCK, 1), app.vault.locked { app.vault.newKey(HardwareKeyKind.LOCK) })
    }

    @Test
    fun rule4AListThatFailsNeverLetsAKeyBeMadeUnderAnAliasThatExists() {
        val app = TestApp(temporary.newFolder())
        app.open()
        // Keys that no file names, and a list that does not show them.
        app.hardware.put(background(1), ByteArray(32))
        app.hardware.put(background(2), ByteArray(32))

        app.hardware.listFails = true
        assertEquals("the exact alias is asked for", background(3), app.vault.locked { app.vault.newKey(HardwareKeyKind.BACKGROUND) })

        app.hardware.listFails = false
        app.hardware.leftOutOfList += listOf("shk.background.3", "shk.background.4")
        app.hardware.put(background(4), ByteArray(32))
        assertEquals("a short list", background(5), app.vault.locked { app.vault.newKey(HardwareKeyKind.BACKGROUND) })
        // The software keys fail the test themselves if a key is made under an alias that exists.
        assertEquals(listOf(background(3), background(5)), app.hardware.made)
    }

    @Test
    fun rule4IfTheKeystoreCannotSayWhetherAnAliasIsFreeNothingIsMade() {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        app.hardware.keystoreFails = true

        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { crypto.setup.storeDerivedKeys(recoveryKey) })
        try {
            app.vault.newKey(HardwareKeyKind.BACKGROUND)
            fail("made a key without knowing that the alias is free")
        } catch (_: HardwareKeyNotUsable) {
            // It stops.
        }
        assertEquals(emptyList<HardwareKeyRef>(), app.hardware.made)
        assertEquals(emptyMap<String, String>(), app.snapshot())
    }

    @Test
    fun rule6ANewBlobUnderAKeyWithoutPromptIsOpenedAgainBeforeItReplacesTheFile() {
        // A hardware key that encrypts something it cannot open again.
        val broken = object : HardwareKeys by SoftwareHardwareKeys() {
            override fun decrypt(key: HardwareKeyRef, ivCiphertextTag: ByteArray, associatedData: ByteArray): ByteArray =
                throw HardwareBlobRefused()
        }
        val folder = temporary.newFolder()
        val vault = KeyVault(TestKeys.water, KeysetFiles(folder), broken)

        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { KeySetup(vault).storeDerivedKeys(recoveryKey) })
        assertEquals("no file was written", emptyList<String>(), folder.list()!!.toList())
    }

    @Test
    fun rule6AFullPhoneStopsAWriteAndTheOldFileStays() {
        val app = appWithKeys()
        val crypto = app.open()
        val sealed = crypto.records.seal(recordId, "kept".toByteArray())
        val before = app.snapshot()

        app.fillPhoneFor(KeysetName.RECORD)
        val answer = TestKeys.answerOf { app.vault.locked { app.vault.wrapAndStore(KeysetName.RECORD, TestKeys.derived(recoveryKey).record, background(1)) } }

        assertEquals("said as every other failure of the keys", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, answer)
        assertEquals("the old file, and nothing beside it", before, app.snapshot())
        assertEquals("kept", String(crypto.records.open(recordId, sealed)))
        assertEquals("kept", String(app.open().records.open(recordId, sealed)))
    }

    @Test
    fun rule7AKeyIsNotDeletedWhileAKeysetFileThatAndroidCannotLookAtMayNameIt() {
        val app = appWithKeys()
        app.hardware.put(background(5), ByteArray(32))

        // The record file is there, but Android cannot read its details now: a read finds nothing.
        app.unreadable = setOf(KeysetName.RECORD)
        app.open(start = false)
        app.vault.deleteIfUnnamed(background(1))
        app.vault.deleteIfUnnamed(background(5))
        assertTrue("the key the record file names", "shk.background.1" in app.hardware.existing())
        assertTrue("any key: the file may name it", "shk.background.5" in app.hardware.existing())

        app.unreadable = emptySet()
        app.open(start = false)
        app.vault.deleteIfUnnamed(background(1))
        app.vault.deleteIfUnnamed(background(5))
        assertTrue("a key that a file names stays", "shk.background.1" in app.hardware.existing())
        assertFalse("with every file read, a key that no file names goes", "shk.background.5" in app.hardware.existing())
        assertNotNull(app.open().records.seal(recordId, ByteArray(1)))
    }

    @Test
    fun rule7AKeyIsNotDeletedWhenOneReadOfAFileThatNamesItFails() {
        val app = appWithKeys()
        app.open(start = false)
        // Each file is judged from one read: a read that failed, and a second one that worked, must not hide a name.
        for (n in 1..3) {
            app.failOnlyRead(KeysetName.RECORD, n)
            app.vault.deleteIfUnnamed(background(1))
            assertTrue("read $n: the key the record file names stays", "shk.background.1" in app.hardware.existing())
        }
        app.readFails = null
        assertNotNull(app.open().records.seal(recordId, ByteArray(1)))
    }

    /** A new key is made beside a file that no key of its kind may wrap. If the try then fails, that file must not keep the key for good. */
    @Test
    fun rule7AnUnreadableFileKeepsOnlyKeysOfTheKindsThatMayWrapIt() {
        val app = appWithKeys()
        for (name in KeysetName.entries) for (kind in HardwareKeyKind.entries) {
            val unused = HardwareKeyRef(kind, 7)
            app.hardware.put(unused, ByteArray(32))
            app.unreadable = setOf(name)
            app.open(start = false)
            app.vault.deleteIfUnnamed(unused)
            assertEquals("$name, $kind", kind.mayWrap(name), unused.alias in app.hardware.existing())
        }
    }

    /** A wrong read gives a file that names another hardware key, or none. The key that the file really names is still in use. */
    @Test
    fun rules7And8OneWrongReadDeletesNoKey() {
        val wrongReads = mapOf<String, (ByteArray) -> ByteArray>(
            "another key" to TestApp::namesAnotherHardwareKey,
            "only zeros" to { ByteArray(it.size) },
        )
        for ((what, wrong) in wrongReads) for (name in KeysetName.entries) for (n in 1..4) {
            val app = appWithOnly(name)
            val keys = app.hardware.existing()
            val named = app.keyOf(name)!!

            app.misreadOnce(name, n, wrong)
            app.open()
            assertEquals("$name, read $n gives $what, at start", keys, app.hardware.existing())

            app.misreadOnce(name, n, wrong)
            app.vault.deleteIfUnnamed(named)
            assertEquals("$name, read $n gives $what", keys, app.hardware.existing())
        }
    }

    /** A wrong copy of a file in the phone's memory: every read gives it, until the file is read from storage again. */
    @Test
    fun rule8AStartDeletesNoKeyForANameThatStaysWrong() {
        for (name in KeysetName.entries) {
            val app = appWithOnly(name)
            val keys = app.hardware.existing()
            app.hardware.put(app.keyOf(name)!!.copy(number = 9), ByteArray(32))

            app.readsWrong = { read, bytes -> if (read == name) TestApp.namesAnotherHardwareKey(bytes) else bytes }
            repeat(3) { app.open() }
            assertTrue("$name: ${app.hardware.existing()}", app.hardware.existing().containsAll(keys))

            app.readsWrong = null
            app.open()
            assertEquals("$name: with the file read well, only the key that nothing needs goes", keys, app.hardware.existing())
        }
    }

    @Test
    fun rule8AKeyStaysWhileAFileThatMayNeedItDoesNotOpen() {
        val hurts = mapOf<String, (TestApp) -> Unit>(
            "damaged" to { File(it.folder, "backup").run { writeBytes(readBytes().also { bytes -> bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte() }) } },
            "without its key" to { it.hardware.lose(unlocked(1)) },
            "under a key that Android refuses now" to { it.hardware.phoneLocked = true },
        )
        for ((what, hurt) in hurts) {
            val app = appWithKeys()
            app.hardware.put(unlocked(5), ByteArray(32))
            app.hardware.put(background(5), ByteArray(32))
            hurt(app)
            app.open()
            assertTrue("backup $what: it may need this key", "shk.unlocked.5" in app.hardware.existing())
            assertFalse("backup $what: it never needs this one", "shk.background.5" in app.hardware.existing())

            app.hardware.phoneLocked = false
            assertEquals(what, KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
            app.open()
            assertFalse("backup $what, then whole again", "shk.unlocked.5" in app.hardware.existing())
        }
    }

    @Test
    fun rule4NoKeyIsMadeWhileAFileThatMayNameItsNumberCannotBeRead() {
        val app = appWithKeys()
        // The record file names Background key 1. The key is gone, so only the file holds its number.
        app.hardware.lose(background(1))
        app.open(start = false)

        app.readFails = { it == KeysetName.RECORD }
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { app.vault.newKey(HardwareKeyKind.BACKGROUND) })
        assertFalse("number 1 does not come back while a file may name it", "shk.background.1" in app.hardware.existing())

        // Proven words are about to write over the file. The new key gets a number that the file surely does not name.
        val made = app.vault.newKey(HardwareKeyKind.BACKGROUND, toReplace = setOf(KeysetName.RECORD))
        assertTrue("$made", made.number > 1000)
        assertFalse("shk.background.1" in app.hardware.existing())
        app.hardware.lose(made)

        app.readFails = null
        assertEquals(background(2), app.vault.newKey(HardwareKeyKind.BACKGROUND))
    }

    @Test
    fun rule4AFileThatCannotBeReadStopsOnlyTheKindsThatItCouldName() {
        val app = appWithKeys()
        for (name in KeysetName.entries) for (kind in HardwareKeyKind.entries) {
            app.unreadable = setOf(name)
            app.open(start = false)
            val answer = try {
                app.hardware.lose(app.vault.newKey(kind))
                null
            } catch (refused: BlobException) {
                refused.answer
            }
            assertEquals("$name, $kind", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW.takeIf { kind.mayWrap(name) }, answer)
        }
    }

    @Test
    fun aKeysetFileWhoseReadFailsIsNotMissingAndNotDamaged() {
        val app = appWithKeys()
        val failing = KeysetFiles(app.folder, readFile = { throw IOException("The read stopped part way") })
        assertNull(failing.read(KeysetName.RECORD))
        assertFalse("it may be there", failing.isMissing(KeysetName.RECORD))

        val vault = KeyVault(TestKeys.water, failing, app.hardware)
        assertEquals(Stored.Unreadable, vault.look(KeysetName.RECORD))
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { ShkCrypto(vault).records.seal(recordId, ByteArray(1)) })
        val status = ShkCrypto(vault).status()
        assertTrue("the file is there, so the app has its keys", status.hasDerivedKeys)
        assertNull("but it cannot say which", status.keyId)
        assertNotNull("and the files are as they were", app.open().records.seal(recordId, ByteArray(1)))
    }

    @Test
    fun rule8AtStartKeysThatNoFileNamesAreDeleted() {
        val app = appWithKeys()
        app.hardware.put(background(5), ByteArray(32))
        app.hardware.put(HardwareKeyRef(HardwareKeyKind.LOCK, 2), ByteArray(32))
        app.hardware.put(HardwareKeyRef(HardwareKeyKind.RECOVERY_GUARD, 1), ByteArray(32))

        app.open()

        assertEquals(setOf("shk.background.1", "shk.unlocked.1"), app.hardware.existing())
        assertNotNull(app.open().records.seal(recordId, ByteArray(1)))
    }

    @Test
    fun rule8AStartGoesOnWhenALeftOverFileCannotBeDeletedAndTheNextOneTriesAgain() {
        val app = appWithKeys()
        val sealed = app.open().records.seal(recordId, "kept".toByteArray())
        val before = app.snapshot()
        // A turn-on of the app lock that stopped before its rename: only the left-over file names the new Lock key.
        val lockKey = HardwareKeyRef(HardwareKeyKind.LOCK, 1)
        app.hardware.put(lockKey, ByteArray(32))
        val leftOver = File(app.folder, "file-key.tmp").apply { writeBytes(WrappedKeyset.prefix(lockKey) + ByteArray(60)) }

        app.cannotDelete = setOf(leftOver.name)
        val crypto = app.open()

        assertTrue(leftOver.exists())
        assertEquals("kept", String(crypto.records.open(recordId, sealed)))
        assertEquals("a left-over file keeps no key, and hides none", setOf("shk.background.1", "shk.unlocked.1"), app.hardware.existing())
        assertEquals(AppLockState.OFF, crypto.appLock.state())

        app.cannotDelete = emptySet()
        app.open()
        assertEquals("the left-over file is gone, and no key file changed", before, app.snapshot())
    }

    @Test
    fun rule8NothingIsDeletedIfOneKeysetFileCannotBeRead() {
        val app = appWithKeys()
        app.hardware.put(background(5), ByteArray(32))
        val file = File(app.folder, "backup")
        val whole = file.readBytes()

        file.writeBytes(whole.copyOf(4))
        app.open()
        assertTrue("a file whose first bytes are cut", "shk.background.5" in app.hardware.existing())

        file.writeBytes(whole)
        File(app.folder, "unknown").writeBytes(ByteArray(1))
        app.open()
        assertTrue("a file this code does not know", "shk.background.5" in app.hardware.existing())

        File(app.folder, "unknown").delete()
        app.open()
        assertFalse("shk.background.5" in app.hardware.existing())
    }

    @Test
    fun rule8NothingIsDeletedIfTheFilesCannotBeListedOrAListedOneCannotBeRead() {
        val app = appWithKeys()
        app.hardware.put(background(5), ByteArray(32))

        app.listFails = true
        app.open()
        assertTrue("a list of the keyset files that failed", "shk.background.5" in app.hardware.existing())
        assertTrue("so the keys the files name stay too", "shk.background.1" in app.hardware.existing())

        app.listFails = false
        app.unreadable = KeysetName.entries.toSet()
        app.open()
        assertTrue("files the list shows and a read cannot find", "shk.background.5" in app.hardware.existing())
        assertTrue("shk.background.1" in app.hardware.existing())
        assertTrue("shk.unlocked.1" in app.hardware.existing())

        app.unreadable = emptySet()
        app.open()
        assertFalse("with every file read, the key that no file names goes", "shk.background.5" in app.hardware.existing())
        assertNotNull(app.open().records.seal(recordId, ByteArray(1)))
    }

    @Test
    fun rule8NothingIsDeletedIfTheListOfTheFilesStopsHalfWayAndTheOthersCannotBeRead() {
        val app = appWithKeys()
        app.hardware.put(background(5), ByteArray(32))
        val before = app.hardware.existing()
        val names = app.folder.list()!!.toList()
        assertEquals(setOf("file-key", "backup", "record"), names.toSet())

        // One start that finds only [shown] in the folder, and can read only [readable].
        fun start(shown: List<String>, readable: List<String>) {
            // java.io.File gives the names it got before the reading of the folder stopped, and no error.
            val folder = object : File(app.folder.path) {
                override fun listFiles(): Array<File> = super.listFiles()!!.filter { it.name in shown }.toTypedArray()
            }
            val files = KeysetFiles(folder, readFile = { if (it.name in readable) it.readBytes() else throw IOException("The read failed") })
            KeyVault(app.appName, files, app.hardware).start()
        }
        (0..names.size).map(names::take).forEach { shown ->
            (0 until names.size).map(names::take).forEach { readable ->
                start(shown, readable)
                assertEquals("shown: $shown, readable: $readable", before, app.hardware.existing())
            }
        }

        start(shown = emptyList(), readable = names)
        assertEquals("every file was read, so only the key that none names goes", before - "shk.background.5", app.hardware.existing())
    }

    @Test
    fun rule8AFailedOrShortListDeletesNothingItDoesNotShow() {
        val app = appWithKeys()
        app.hardware.put(background(5), ByteArray(32))
        app.hardware.put(background(6), ByteArray(32))

        app.hardware.listFails = true
        app.open()
        assertEquals("a failed list deletes nothing", emptyList<HardwareKeyRef>(), app.hardware.deleted)

        app.hardware.listFails = false
        app.hardware.leftOutOfList += "shk.background.6"
        app.open()
        assertEquals("only what the list shows", listOf(background(5)), app.hardware.deleted)

        app.hardware.keystoreFails = true
        app.open()
        assertEquals(listOf(background(5)), app.hardware.deleted)
        // And a list that fails is never proof that a key is gone: everything still opens.
        app.hardware.keystoreFails = false
        app.hardware.listFails = true
        assertNotNull(app.open().records.seal(recordId, ByteArray(1)))
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))
        assertEquals(emptyList<String>(), app.store.changes)
    }

    @Test
    fun rule8LeavesKeysOfOtherCodeAlone() {
        val app = appWithKeys()
        // An alias that is not one of this module's cannot even be named by a HardwareKeyRef.
        assertEquals(null, HardwareKeyRef.ofAlias("shk-sync-signing"))
        assertEquals(null, HardwareKeyRef.ofAlias("androidx.something"))
        app.open()
        assertEquals(emptyList<HardwareKeyRef>(), app.hardware.deleted)
    }

    @Test
    fun ifAndroidCannotMakeAKeyNothingIsStored() {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        app.hardware.cannotMake = true
        try {
            crypto.setup.storeDerivedKeys(recoveryKey)
            fail("stored keysets without a hardware key")
        } catch (_: CannotMakeHardwareKeyException) {
            // The app shows the error and makes nothing.
        }
        assertEquals(emptyMap<String, String>(), app.snapshot())
        assertFalse(app.open().status().hasDerivedKeys)
    }

    @Test
    fun theSecurityScreenSeesEveryKeyAndItsLevel() {
        val status = appWithKeys().open().status()
        assertTrue(status.hasDerivedKeys)
        assertEquals(recoveryKey.keyId, status.keyId)
        assertEquals(
            listOf(HardwareKeyKind.BACKGROUND to SecurityLevel.SOFTWARE, HardwareKeyKind.UNLOCKED to SecurityLevel.SOFTWARE),
            status.hardwareKeys.map { it.kind to it.level },
        )
        assertFalse(status.keepsRecoveryKey)
        assertEquals(AppLockState.OFF, status.appLock)
        assertFalse(status.fileKeyMoveIsPending)
        assertTrue(status.hardwareKeysAreCertain)
    }

    @Test
    fun theListOfHardwareKeysSaysWhenItMayLackOne() {
        val app = appWithKeys()
        val crypto = app.open()

        app.hardware.keystoreFails = true
        assertEquals(emptyList<HardwareKeyStatus>(), crypto.status().hardwareKeys)
        assertFalse("the Keystore cannot say now", crypto.status().hardwareKeysAreCertain)
        app.hardware.keystoreFails = false

        app.readFails = { it == KeysetName.BACKUP }
        assertFalse("a file that cannot be read now may name any key", crypto.status().hardwareKeysAreCertain)
        app.readFails = null
        assertTrue(crypto.status().hardwareKeysAreCertain)

        File(app.folder, KeysetName.BACKUP.text).writeBytes(ByteArray(3))
        assertFalse("a file too damaged to name its key", app.open().status().hardwareKeysAreCertain)
    }

    @Test
    fun aHardwareKeyThatIsGoneForGoodIsLeftOutOfTheListForCertain() {
        val app = appWithKeys()
        app.hardware.lose(unlocked(1))

        val status = app.open().status()

        assertEquals(listOf(HardwareKeyKind.BACKGROUND), status.hardwareKeys.map { it.kind })
        assertTrue("another look would say the same", status.hardwareKeysAreCertain)
    }
}
