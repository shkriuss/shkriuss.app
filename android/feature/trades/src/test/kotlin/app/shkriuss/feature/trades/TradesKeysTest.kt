package app.shkriuss.feature.trades

import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.security.AppLockLine
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.trades.data.TradesDatabase
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What Trades itself gives `SettingsKeys` of `core/security`: how a pending
 * move of the file keys ends, and that Settings says so while the recovery
 * key cannot be read (docs/apps/water/spec.md, "Files", point 4, and
 * "Settings screen"). How the rows read the keys is tested there.
 */
@RunWith(RobolectricTestRunner::class)
class TradesKeysTest {
    private val database = memoryDatabase()
    private val keystore = SoftwareKeysApp(File(context.filesDir, "shk-keys"), TradesServices.APP_NAME)
    private val crypto get() = keystore.crypto
    private val services = TradesServices(
        context,
        TradesDatabase.file(context),
        database,
        TestClock(millis(NOW)),
        TestIdSource(),
        crypto,
        Dispatchers.Unconfined,
        zone = { TBILISI },
    )

    @After
    fun close() {
        services.scope.end()
        database.close()
    }

    private fun keysNow(): KeysNow? = runBlocking { services.keys.now() }

    private fun keyFile(name: String) = File(context.filesDir, "shk-keys/$name")

    private fun giveKeys() = crypto.setup.storeDerivedKeys(crypto.setup.createRecoveryKey())

    /** An app that made a file key before it had a recovery key: the old keyset waits to be moved. */
    private fun aFileKeyFromBeforeTheRecoveryKey() {
        crypto.files.wrap(TestIdSource.idNumber(1), crypto.files.newFileKey())
        giveKeys()
        assertTrue("The move is pending", crypto.setup.fileKeyMoveIsPending())
        assertFalse("It blocks a backup", crypto.backups.mayMakeBackup())
    }

    @Test
    fun aPendingMoveOfTheFileKeysEndsWhenTheKeysAreRead() {
        aFileKeyFromBeforeTheRecoveryKey()

        assertEquals(KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), keysNow())

        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertTrue("A backup can be made", crypto.backups.mayMakeBackup())
    }

    @Test
    fun aPendingMoveOfTheFileKeysEndsAtAStart() {
        aFileKeyFromBeforeTheRecoveryKey()

        services.start()

        eventually { !crypto.setup.fileKeyMoveIsPending() }
    }

    @Test
    fun withoutTheKeysOfTheRecoveryKeyThePendingMoveIsLeftAlone() {
        aFileKeyFromBeforeTheRecoveryKey()
        // The setup stopped: the old keyset is there, the keys of the recovery key are not.
        assertTrue(keyFile("record").delete())

        assertEquals(KeysNow(RecoveryKeyLine.UNFINISHED, AppLockLine.OFF), keysNow())

        assertTrue("The old keyset stays", crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aMoveThatCannotGoOnNowHidesNothingAndWaits() {
        aFileKeyFromBeforeTheRecoveryKey()
        keystore.keysetReadFails = { name -> name == "file-key-old" }

        assertEquals(KeysNow(RecoveryKeyLine.SET_UP, AppLockLine.OFF), keysNow())
        assertTrue("The move waits", crypto.setup.fileKeyMoveIsPending())

        keystore.keysetReadFails = null
        keysNow()
        assertFalse("The next read ends it", crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aRecoveryKeyThatCannotBeReadSaysSo() {
        giveKeys()
        // Android cannot say whether the file is there: it leads to itself.
        val record = keyFile("record")
        assertTrue(record.delete())
        Files.createSymbolicLink(record.toPath(), record.toPath())

        assertEquals(KeysNow(RecoveryKeyLine.NOT_READ, AppLockLine.OFF), keysNow())
    }
}
