package app.shkriuss.feature.calendar

import android.content.Intent
import androidx.activity.ComponentActivity
import app.shkriuss.core.backup.BackupOpen
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.security.AppLockLine
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarDatabase
import app.shkriuss.feature.calendar.ui.CalendarModels
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * What Calendar itself gives `SettingsKeys` of `core/security`: how a
 * pending move of the file keys ends, and that Settings says so while the
 * recovery key cannot be read (docs/apps/water/spec.md, "Files", point 4,
 * and "Settings screen"). How the rows read the keys is tested there.
 */
@RunWith(RobolectricTestRunner::class)
class CalendarKeysTest {
    private val database = memoryDatabase()
    private val keystore = SoftwareKeysApp(File(context.filesDir, "shk-keys"), CalendarServices.APP_NAME)
    private val crypto get() = keystore.crypto
    private val services = CalendarServices(
        context,
        CalendarDatabase.file(context),
        database,
        clockAt(),
        TestIdSource(),
        Intent(),
        notify = { notify },
        crypto,
        Dispatchers.Unconfined,
        zone = { TBILISI },
        syncApp = FakeSyncApp(),
    )

    private val notify: Notify by lazy {
        Notify(context, listOf(EventReminders.CHANNEL), services.reminders, services.reminders, clockAt(), hidesText = { false }, worker = { it.run() })
    }

    @After
    fun close() {
        val running = services.scope.coroutineContext.job
        runBlocking { withTimeout(LONGEST_MILLIS) { running.cancelAndJoin() } }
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

    /** On the way on after the recovery key was first needed, through the ViewModels of the screens. */
    @Test
    fun theFilePickerOpensOnceAPendingMoveOfTheFileKeysHasEnded() {
        aFileKeyFromBeforeTheRecoveryKey()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val models = CalendarModels(activity.get(), services)

        models.backup.goOn(RecoveryKeyNeed.BACKUP)

        assertEquals(BackupOpen.NewDocument("calendar-2026-11-16.shkbackup"), models.backup.state.await { it.open != null }.open)
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals("the rows follow", RecoveryKeyLine.SET_UP, models.keys.state.value?.recoveryKey)
        activity.destroy()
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
