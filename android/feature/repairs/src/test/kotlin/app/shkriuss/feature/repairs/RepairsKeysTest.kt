package app.shkriuss.feature.repairs

import app.shkriuss.core.security.AppLockLine
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.RecoveryKeyLine
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What Repairs itself gives `SettingsKeys` of `core/security`: how a pending
 * move of the file keys ends, with a real photo, and that Settings says so
 * while the recovery key cannot be read (docs/apps/repairs/spec.md,
 * "Settings"). How the rows read the keys is tested there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = PhoneTestApp::class)
class RepairsKeysTest {
    private val phone = RepairsPhone(context.cacheDir.resolve("phone"))
    private val crypto get() = phone.crypto

    /** An entry with a photo that was made before the recovery key: its key waits to be sealed again. */
    private lateinit var entry: String

    @Before
    fun aPhotoFromBeforeTheRecoveryKey() {
        entry = phone.add(content(), picture(1))
        phone.giveKeys()
        assertTrue("The move is pending", crypto.setup.fileKeyMoveIsPending())
        assertFalse("It blocks a backup", crypto.backups.mayMakeBackup())
        assertFalse("It blocks the app lock", crypto.appLock.canTurnOn())
    }

    @After
    fun close() = phone.close()

    private fun keysNow(): KeysNow? = runBlocking { phone.services.keys.now() }

    private fun keyFile(name: String) = File(phone.keysFolder, name)

    @Test
    fun aPendingMoveOfTheFileKeysEndsWhenTheKeysAreReadAndNoPhotoIsLost() {
        val before = phone.records.photoRow(phone.photosOf(entry).single().id)

        assertEquals(KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), keysNow())

        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertTrue("A backup can be made", crypto.backups.mayMakeBackup())
        assertTrue("The app lock can be turned on", crypto.appLock.canTurnOn())
        val after = phone.records.photoRow(before.record.id)
        assertFalse("The key is sealed again", before.wrappedKey.contentEquals(after.wrappedKey))
        assertArrayEquals(picture(1), phone.read(phone.photosOf(entry).single()))
    }

    @Test
    fun aPendingMoveOfTheFileKeysEndsAtAStart() {
        phone.services.start()

        waitUntil { !crypto.setup.fileKeyMoveIsPending() }
    }

    /** The photo of the form has no record yet, so nobody could seal its key again. */
    @Test
    fun theAppLockWaitsWhileTheMoveCannotEnd() {
        val new = phone.newPhoto(picture(2))

        assertEquals(KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), keysNow())
        assertFalse(crypto.appLock.canTurnOn())

        runBlocking { phone.repository.files.drop(listOf(new)) }
        keysNow()
        assertTrue(crypto.appLock.canTurnOn())
    }

    @Test
    fun withoutTheKeysOfTheRecoveryKeyThePendingMoveIsLeftAlone() {
        // The setup stopped: the old keyset is there, the keys of the recovery key are not.
        assertTrue(keyFile("record").delete())

        assertEquals(KeysNow(RecoveryKeyLine.UNFINISHED, AppLockLine.OFF), keysNow())

        assertTrue("The old keyset stays", crypto.setup.fileKeyMoveIsPending())
        assertArrayEquals(picture(1), phone.read(phone.photosOf(entry).single()))
    }

    @Test
    fun aMoveThatCannotGoOnNowHidesNothingAndWaits() {
        phone.keys.keysetReadFails = { name -> name == "file-key-old" }

        assertEquals(KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), keysNow())
        assertTrue("The move waits", crypto.setup.fileKeyMoveIsPending())

        phone.keys.keysetReadFails = null
        keysNow()
        assertFalse("The next read ends it", crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aRecoveryKeyThatCannotBeReadSaysSo() {
        // Android cannot say whether the file is there: it leads to itself.
        val record = keyFile("record")
        assertTrue(record.delete())
        Files.createSymbolicLink(record.toPath(), record.toPath())

        assertEquals(RecoveryKeyLine.NOT_READ, keysNow()?.recoveryKey)
    }
}
