package app.shkriuss.feature.reminders

import android.net.Uri
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupOpen
import app.shkriuss.core.backup.BackupScreen
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.security.AppLockLine
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.ui.RemindersModels
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Backup and restore as Settings drives them (docs/apps/reminders/spec.md,
 * "As in Water" and "Backup contents"), with real keys on the stand-in for
 * the Keystore and the documents of a test file picker: what the rows show
 * about the keys, a backup that is written and then checked, each answer
 * for a file Reminders does not take, each failure, the question before a
 * restore, what follows a restore, and the file key move.
 *
 * The keys are read at once on the test's thread. The database answers on
 * a thread of its own, so [write], [look] and [restore] wait until the
 * dialog that ends the step shows. The phone is in Tbilisi, on Monday 16
 * November 2026, as in the spec's examples.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = NotifyTestApp::class, qualifiers = "en-rGB")
class BackupViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    /** Where the app does its work. A test can hold it. */
    private val work = HeldWork()
    private val setup = AlarmsSetup(work = work).also { it.setClock(monday(14, 5)) }
    private val crypto get() = setup.keys.crypto
    private val repository get() = setup.repository
    private val keys = KeysViewModel(setup.services.keys, Dispatchers.Unconfined)
    private val model = BackupViewModel(setup.services.backups, keys::read, Dispatchers.Unconfined)
    private val state get() = model.state.value
    private val rows get() = keys.state.value
    private val document = TestDocuments.uri("reminders-2026-11-16.shkbackup")
    private val phones = mutableListOf<AnotherPhone>()

    @Before
    fun aFilePickerWithAFolder() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun closeTheDatabases() {
        TestDocuments.onOpen = {}
        phones.forEach { it.close() }
        setup.database.close()
    }

    /** Another phone with the same recovery key as this one, unless [keys] are others. */
    private fun anotherPhone(keys: SoftwareKeysApp? = null): AnotherPhone =
        AnotherPhone(keys?.crypto ?: crypto, setup.clock, setup.zone).also { phones += it }

    /** Waits until no progress dialog shows any more: the work, also that on the database's thread, has ended. */
    private fun waitForTheEnd() {
        model.state.await { it.step !is BackupStep.Working }
    }

    /** The user picked [to] for a new backup. Returns when the backup is written and checked, or has failed. */
    private fun write(to: Uri?) {
        model.write(to)
        waitForTheEnd()
    }

    /** The user picked [from] to restore. Returns when the file is checked. */
    private fun look(from: Uri?) {
        model.look(from)
        waitForTheEnd()
    }

    /** **Restore** at the question. Returns when the restore has ended. */
    private fun restore() {
        model.restore()
        waitForTheEnd()
    }

    /** The app gets its keys from a new recovery key, as the create flow stores them. */
    private fun giveKeys(): RecoveryKey = crypto.setup.createRecoveryKey().also { crypto.setup.storeDerivedKeys(it) }

    private fun keyFile(name: String) = File(setup.app.filesDir, "shk-keys/$name")

    /** Keeps only the first four bytes of [file], as a write that was cut short would. */
    private fun cutShort(file: File) = file.writeBytes(file.readBytes().copyOf(4))

    /** Every reminder stored, deleted ones too, as text, without the change numbers. */
    private fun everything(): List<String> = runBlocking {
        setup.database.reminders().all().map { it.copy(changeNumber = 0).toString() }.sorted()
    }

    /** When the backup of the question was made, and how many reminders it holds, or null while no question shows. */
    private fun asked(): Pair<LocalDateTime, Long>? = (state.step as? BackupStep.Question)?.let { it.madeAt to it.count }

    /** The titles of the reminders that are not deleted. */
    private fun titles(): List<String> = runBlocking { repository.reminders().first().getOrThrow() }.map { it.title }.sorted()

    /** Three reminders, one of them deleted: two count. */
    private fun twoRemindersAndADeletedOne() {
        setup.add("Pills", pills(), savedAt = monday(14, 5))
        setup.add("Gym", gym(), savedAt = monday(14, 5))
        val gone = setup.add("Old", CALL_THE_BANK, savedAt = monday(8))
        runBlocking { repository.delete(listOf(gone.id)) }
        setup.setClock(monday(14, 5))
    }

    // The rows of Settings.

    @Test
    fun beforeTheFirstReadNothingIsShown() {
        assertEquals(BackupScreen(), state)
        assertNull(rows)
    }

    @Test
    fun anAppWithNoRecoveryKeySaysNotSetUpAndTheAppLockIsOff() {
        keys.refresh()

        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.NOT_SET_UP, appLock = AppLockLine.OFF), rows)
    }

    @Test
    fun aSetupThatStoppedSaysSetupNotFinished() {
        giveKeys()
        assertTrue(keyFile("record").delete())

        keys.refresh()

        assertEquals(RecoveryKeyLine.UNFINISHED, rows?.recoveryKey)
        assertEquals(AppLockLine.OFF, rows?.appLock)
    }

    @Test
    fun withARecoveryKeyItSaysSetUpAndTheAppLockFollowsTheKeys() {
        val key = giveKeys()
        keys.refresh()
        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.SET_UP, appLock = AppLockLine.OFF), rows)

        // As on the way back from the app lock screen, where the user turned it on.
        crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()
        keys.refresh()

        assertEquals(AppLockLine.ON, rows?.appLock)
        assertFalse("reading the keys never locks the app", crypto.appLock.isLocked())
    }

    @Test
    fun whileNobodyCanTellWhetherTheAppLockIsOnItSaysNeedsRepair() {
        val key = giveKeys()
        crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()
        keys.refresh()
        assertEquals(AppLockLine.ON, rows?.appLock)

        // Android can no longer read the first bytes of the file that says whether the app lock is on.
        cutShort(keyFile("file-key"))
        keys.refresh()

        assertEquals(AppLockLine.NEEDS_REPAIR, rows?.appLock)
        assertEquals("the recovery key stands", RecoveryKeyLine.SET_UP, rows?.recoveryKey)
    }

    @Test
    fun aSetupThatStoppedAlsoSaysNeedsRepairWhileNobodyCanTellWhetherTheAppLockIsOn() {
        giveKeys()
        assertTrue(keyFile("record").delete())
        // Storage fails each read of the file that says whether the app lock is on.
        setup.keys.keysetReadFails = { name -> name == "file-key" }

        keys.refresh()

        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.UNFINISHED, appLock = AppLockLine.NEEDS_REPAIR), rows)
    }

    @Test
    fun onAPhoneWithoutAScreenLockAnAppLockThatCannotBeReadSaysOff() {
        giveKeys()
        cutShort(keyFile("file-key"))
        setup.keys.screenLock = false
        keys.refresh()

        // Without a screen lock the app lock cannot be on, and the gate does not count it as on either.
        assertEquals(AppLockLine.OFF, rows?.appLock)
        assertNotNull(rows)
    }

    @Test
    fun afterAResetTheAppLockSaysOff() {
        val key = giveKeys()
        crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()
        keys.refresh()
        assertEquals(AppLockLine.ON, rows?.appLock)

        // The app is locked, and the user removes the phone's screen lock: Android deletes the key of the app lock.
        crypto.appLock.lock()
        setup.keys.screenLock = false
        keys.refresh()

        assertEquals(AppLockState.RESET, crypto.appLock.state())
        assertEquals("as the notice of core/security says: the app lock is off", AppLockLine.OFF, rows?.appLock)
    }

    // Going on, once the recovery key is there.

    @Test
    fun aBackupGoesOnToTheCreateDocumentScreenWithTheSuggestedName() {
        giveKeys()

        model.goOn(RecoveryKeyNeed.BACKUP)

        assertEquals(BackupOpen.NewDocument("reminders-2026-11-16.shkbackup"), state.open)
        assertEquals("the rows are read on the way", RecoveryKeyLine.SET_UP, rows?.recoveryKey)
        model.opened()
        assertNull(state.open)
    }

    @Test
    fun aRestoreGoesOnToTheOpenDocumentScreenAndTheAppLockToItsScreen() {
        giveKeys()

        model.goOn(RecoveryKeyNeed.RESTORE)
        assertEquals(BackupOpen.Document, state.open)
        model.opened()

        model.goOn(RecoveryKeyNeed.APP_LOCK)
        assertEquals(BackupOpen.AppLock, state.open)
    }

    @Test
    fun aSecondRequestBeforeTheFirstScreenOpenedIsIgnored() {
        giveKeys()

        model.goOn(RecoveryKeyNeed.BACKUP)
        // A tap on App lock while Settings waits for the file picker.
        model.goOn(RecoveryKeyNeed.APP_LOCK)

        assertEquals("only the first screen opens", BackupOpen.NewDocument("reminders-2026-11-16.shkbackup"), state.open)
        model.opened()
        model.goOn(RecoveryKeyNeed.APP_LOCK)
        assertEquals("once it opened, the next request goes on", BackupOpen.AppLock, state.open)
    }

    // Making a backup.

    @Test
    fun aBackupIsWrittenThenReadAgainAndCheckedAndSaysHowManyRemindersItHolds() {
        giveKeys()
        twoRemindersAndADeletedOne()
        val steps = CopyOnWriteArrayList<Pair<String, BackupStep?>>()
        TestDocuments.onOpen = { mode -> steps += mode to state.step }

        write(document)

        assertEquals(
            "written while \"Writing the backup\" shows, then read while \"Checking the backup\" shows",
            listOf("wt" to BackupStep.Writing(), "r" to BackupStep.Checking()),
            steps.toList(),
        )
        // Three reminders are in the file. The deleted one does not count.
        assertEquals(BackupStep.Written(count = 2), state.step)
        assertTrue(TestDocuments.file("reminders-2026-11-16.shkbackup").length() > 0)

        model.close()
        assertNull(state.step)
    }

    @Test
    fun leavingThePickerWithoutAPlaceDoesNothing() {
        giveKeys()

        write(null)
        look(null)

        assertNull(state.step)
    }

    @Test
    fun withoutKeysNoBackupIsMadeAndNoFileIsLeft() {
        write(document)

        assertEquals(BackupStep.NoKeys, state.step)
        assertFalse(TestDocuments.file("reminders-2026-11-16.shkbackup").exists())
    }

    @Test
    fun aPlaceThatCannotBeWrittenSaysTheBackupCouldNotBeWritten() {
        giveKeys()
        TestDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }

        write(document)

        assertEquals(BackupStep.NotWritten, state.step)
    }

    @Test
    fun anOlderCopyThatTheStorageAppHandsBackIsNotTakenForTheNewBackup() {
        giveKeys()
        twoRemindersAndADeletedOne()
        write(document)
        assertEquals(BackupStep.Written(count = 2), state.step)
        model.close()
        val older = TestDocuments.file("reminders-2026-11-16.shkbackup").readBytes()
        setup.add("Dentist", CALL_THE_BANK, savedAt = monday(14, 6))
        // Right after the new backup is written, the storage app hands back the older copy, which also passes its check.
        TestDocuments.onOpen = { mode -> if (mode == "r") TestDocuments.file("reminders-2026-11-16.shkbackup").writeBytes(older) }

        write(document)

        assertEquals("not \"Backup written\" with the older copy's reminders", BackupStep.WrittenNotChecked(), state.step)
    }

    @Test
    fun aFileThatCannotBeReadBackIsWrittenButNotChecked() {
        giveKeys()
        twoRemindersAndADeletedOne()
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }

        write(document)

        assertEquals(BackupStep.WrittenNotChecked(), state.step)
    }

    @Test
    fun aBackupWhosePhoneLocksBeforeTheCheckIsWrittenButNotChecked() {
        giveKeys()
        twoRemindersAndADeletedOne()
        TestDocuments.onOpen = { mode -> if (mode == "r") setup.keys.phoneLocked = true }

        write(document)

        assertEquals("nothing is known against the file", BackupStep.WrittenNotChecked(), state.step)
        model.close()
        TestDocuments.onOpen = {}
        setup.keys.phoneLocked = false
        look(document)
        assertTrue("it is a whole backup", state.step is BackupStep.Question)
    }

    @Test
    fun aFileThatDoesNotPassItsCheckIsNamedAtOnce() {
        giveKeys()
        twoRemindersAndADeletedOne()
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                val file = TestDocuments.file("reminders-2026-11-16.shkbackup")
                file.writeBytes(file.readBytes().dropLast(10).toByteArray())
            }
        }

        write(document)

        assertEquals(BackupStep.WrittenNotUsable, state.step)
    }

    @Test
    fun aBackupOfARecordRemindersCannotRestoreIsNamedAtOnce() {
        giveKeys()
        twoRemindersAndADeletedOne()
        // A stored reminder whose creation time is outside what a record can hold. The backup takes it as it is.
        runBlocking { setup.database.useWriterConnection { it.executeSQL("UPDATE ${ReminderEntity.TABLE} SET createdAt = -1") } }

        write(document)

        assertEquals("Reminders' own checks refuse the backup it just wrote", BackupStep.WrittenNotUsable, state.step)
    }

    /** What Reminders 1.0.0 could store while the phone's clock was before 1970: reminders created before it. */
    private fun remindersThatAnOlderVersionStampedBefore1970() = runBlocking {
        setup.database.useWriterConnection { it.executeSQL("UPDATE ${ReminderEntity.TABLE} SET createdAt = -1") }
    }

    /** Waits up to five seconds until the Sync app got [count] pokes: a poke runs off the thread of the repair. */
    private fun awaitPokes(count: Int) {
        val until = System.nanoTime() + 5_000_000_000L
        while (setup.syncApp.pokes.get() < count && System.nanoTime() < until) Thread.sleep(10)
        assertEquals(count, setup.syncApp.pokes.get())
    }

    @Test
    fun theStartOfTheAppRepairsRemindersThatAnOlderVersionStampedBefore1970SoABackupPassesItsCheckAndSyncSendsThem() {
        giveKeys()
        runBlocking { setup.services.sync.setOn(true) }
        twoRemindersAndADeletedOne()
        // Turning sync on, three saves and a delete.
        awaitPokes(5)
        remindersThatAnOlderVersionStampedBefore1970()
        write(document)
        assertEquals("no phone could restore it", BackupStep.WrittenNotUsable, state.step)
        model.close()

        runBlocking { setup.services.start().join() }
        write(document)

        assertEquals(BackupStep.Written(count = 2), state.step)
        awaitPokes(6)
    }

    @Test
    fun aStartWhoseRepairTheDatabaseRefusesFailsNothingAndTheNextStartRepairs() {
        giveKeys()
        twoRemindersAndADeletedOne()
        remindersThatAnOlderVersionStampedBefore1970()
        // An error that reaches no handler would stop the app.
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught += error }
        try {
            setup.database.refuseWritesTo(ReminderEntity.TABLE)

            runBlocking { setup.services.start().join() }

            assertEquals("the start failed nothing", emptyList<Throwable>(), uncaught.toList())
            write(document)
            assertEquals("nothing was repaired", BackupStep.WrittenNotUsable, state.step)
            model.close()
            setup.database.acceptWritesTo(ReminderEntity.TABLE)

            setup.startTheApp()
            runBlocking { setup.services.start().join() }
            write(document)

            assertEquals("the next start repairs them", BackupStep.Written(count = 2), state.step)
            assertEquals("no start failed", emptyList<Throwable>(), uncaught.toList())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    // Restoring a backup.

    @Test
    fun aGoodFileGivesTheQuestionAndRestoreTakesItsRecords() {
        giveKeys()
        setup.setClock(monday(9, 30))
        anotherPhone().apply {
            add("Pills", pills())
            add("Gym", gym())
            add("Call the bank", CALL_THE_BANK)
            writeBackup(document)
        }
        setup.setClock(monday(14, 5))
        val steps = CopyOnWriteArrayList<BackupStep?>()
        TestDocuments.onOpen = { steps += state.step }

        look(document)

        assertEquals("the whole file is checked first, while \"Checking the backup\" shows", listOf<BackupStep?>(BackupStep.Checking()), steps.toList())
        assertEquals("made at 09:30 in Tbilisi, with 3 reminders", monday(9, 30) to 3L, asked())
        assertEquals("nothing is taken before the answer", emptyList<String>(), everything())

        restore()

        assertEquals("read again while \"Restoring the backup\" shows", listOf<BackupStep?>(BackupStep.Checking(), BackupStep.Restoring()), steps.toList())
        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf("Call the bank", "Gym", "Pills"), titles())
    }

    @Test
    fun aFileThatChangedAfterTheQuestionIsAskedAboutAgainAndNothingIsTakenFirst() {
        giveKeys()
        setup.setClock(monday(9, 30))
        val phone = anotherPhone().apply {
            add("Pills", pills())
            writeBackup(document)
        }
        setup.setClock(monday(14, 5))
        look(document)
        assertEquals(monday(9, 30) to 1L, asked())

        // A storage app syncs a newer backup into the same file before Restore is tapped.
        setup.setClock(monday(14, 10))
        phone.add("Gym", gym())
        phone.writeBackup(document)
        restore()

        assertEquals("asked again, with what the file holds now", monday(14, 10) to 2L, asked())
        assertEquals("nothing is taken before the new answer", emptyList<String>(), everything())

        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf("Gym", "Pills"), titles())
    }

    @Test
    fun cancelAtTheQuestionChangesNothing() {
        giveKeys()
        twoRemindersAndADeletedOne()
        val before = everything()
        anotherPhone().apply {
            add("Pills", pills())
            writeBackup(document)
        }

        look(document)
        assertTrue(state.step is BackupStep.Question)
        model.close()

        assertNull(state.step)
        assertEquals(before, everything())
        // The file is no longer picked: Restore now does nothing.
        restore()
        assertNull(state.step)
        assertEquals(before, everything())
    }

    @Test
    fun aRestoreOnTheSamePhoneCannotUndoADeletionMadeAfterTheBackup() {
        giveKeys()
        val pills = setup.add("Pills", pills(), savedAt = monday(14, 5))
        write(document)
        model.close()
        setup.setClock(monday(15))
        runBlocking { repository.delete(listOf(pills.id)) }

        look(document)
        assertEquals(monday(14, 5) to 1L, asked())
        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals("the deletion is the newer edit, so it stays", emptyList<String>(), titles())
    }

    // After a restore (spec, "Backup contents", point 3, and the example "A restore on Mon at 12:00").

    @Test
    fun aRestoreOnMondayAtNoonCountsEachReminderFromThenAndAOneTimeReminderWhoseTimePassedIsPast() {
        giveKeys()
        setup.setClock(day(-1, 20))
        anotherPhone().apply {
            add("Pills", pills())
            add("Call the bank", schedule(Repeat.ONCE, MONDAY, 10))
            writeBackup(document)
        }
        assertEquals("no alarm yet on this phone", emptyList<Long>(), setup.waiting())

        setup.setClock(monday(12))
        look(document)
        restore()

        assertEquals("\"Pills\" next on Tuesday at 09:00, and no missed 09:00 today", listOf(setup.millisOf(day(1, 9))), setup.waiting())
        val ids = runBlocking { repository.reminders().first().getOrThrow() }.associate { it.title to it.id }
        assertEquals(ReminderEntry(mark = monday(12)), setup.repository.entries.value[ids.getValue("Pills")])
        assertEquals(ReminderEntry(mark = monday(12)), setup.repository.entries.value[ids.getValue("Call the bank")])
    }

    @Test
    fun aReminderTheRestoreTookLosesItsNotificationAndItsSnooze() {
        giveKeys()
        // The other phone made "Pills" and a first backup, which this phone restored.
        setup.setClock(day(-1, 20))
        val other = anotherPhone()
        val pills = other.add("Pills", pills())
        other.writeBackup(document)
        look(document)
        restore()
        model.close()
        // On Monday it shows here at 09:00 and is snoozed until 09:12.
        setup.fireAt(monday(9))
        assertNotNull(setup.shown(pills))
        setup.press(pills, SNOOZE, monday(9, 2))
        assertEquals(setup.millisOf(monday(9, 12)), setup.entryOf(pills).snoozeMillis)
        setup.fireAt(monday(9, 12))
        assertNotNull("the snooze ended, so it shows again", setup.shown(pills))
        setup.press(pills, SNOOZE, monday(9, 13))
        // The other phone gave it a new title, and made a second backup.
        setup.setClock(monday(9, 14))
        runBlocking { other.repository.change(pills.id, "Vitamins", pills()) }
        other.writeBackup(document)

        setup.setClock(monday(9, 15))
        look(document)
        restore()

        assertEquals(listOf("Vitamins"), titles())
        assertNull("its notification goes", setup.shown(pills))
        assertEquals("the snooze ends, and it counts from 09:15", ReminderEntry(mark = monday(9, 15)), setup.entryOf(pills))
        assertEquals("next on Tuesday at 09:00", listOf(setup.millisOf(day(1, 9))), setup.waiting())
    }

    @Test
    fun aReminderTheRestoreDidNotTakeKeepsItsSnooze() {
        giveKeys()
        val pills = setup.add("Pills", pills(), savedAt = day(-1, 20))
        write(document)
        model.close()
        setup.fireAt(monday(9))
        setup.press(pills, SNOOZE, monday(9, 2))
        val before = setup.entryOf(pills)

        setup.setClock(monday(9, 5))
        look(document)
        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals("the same edit, so it is not taken", before, setup.entryOf(pills))
        assertEquals("the snooze still ends at 09:12", listOf(setup.millisOf(monday(9, 12))), setup.waiting())
    }

    // A file Reminders does not take: each answer of docs/user/backup.md.

    @Test
    fun aFileThatIsNoBackupIsNamed() {
        giveKeys()
        TestDocuments.file("photo.jpg").writeText("not a backup at all")

        look(TestDocuments.uri("photo.jpg"))

        assertEquals(BackupStep.Refused(BackupAnswer.NotABackup), state.step)
    }

    @Test
    fun aBackupOfANewerVersionIsNamed() {
        giveKeys()
        writeBackup(crypto, RemindersServices.APP_NAME, OtherContent(dataVersion = 2, emptyList()), setup.clock, document)

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.NewerVersion), state.step)
    }

    @Test
    fun aBackupOfAnotherAppIsNamedWithThatApp() {
        giveKeys()
        val water = SoftwareKeysApp(temporary.newFolder(), AppName.of("water"))
        water.crypto.setup.storeDerivedKeys(water.crypto.setup.createRecoveryKey())
        writeBackup(water.crypto, AppName.of("water"), OtherContent(dataVersion = 1, emptyList()), setup.clock, document)

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.OtherApp("water")), state.step)
    }

    @Test
    fun aBackupMadeWithOtherWordsIsNamedWithTheShortNameOfItsKey() {
        giveKeys()
        val otherKeys = SoftwareKeysApp(temporary.newFolder(), RemindersServices.APP_NAME)
        otherKeys.crypto.setup.storeDerivedKeys(otherKeys.crypto.setup.createRecoveryKey())
        anotherPhone(otherKeys).apply {
            add("Pills", pills())
            writeBackup(document)
        }

        look(document)

        val keyId = otherKeys.crypto.backups.keyId()
        assertEquals(BackupStep.Refused(BackupAnswer.OtherRecoveryKey(keyId)), state.step)
        assertTrue("eight hex digits: $keyId", Regex("[0-9a-f]{8}").matches(keyId.toString()))
    }

    @Test
    fun withoutKeysARestoreSaysSo() {
        val otherKeys = SoftwareKeysApp(temporary.newFolder(), RemindersServices.APP_NAME)
        otherKeys.crypto.setup.storeDerivedKeys(otherKeys.crypto.setup.createRecoveryKey())
        anotherPhone(otherKeys).apply {
            add("Pills", pills())
            writeBackup(document)
        }

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.NoKeysNow), state.step)
    }

    @Test
    fun aFileThatIsCutShortIsNamedAsDamaged() {
        giveKeys()
        anotherPhone().apply {
            add("Pills", pills())
            writeBackup(document)
        }
        val file = TestDocuments.file("reminders-2026-11-16.shkbackup")
        file.writeBytes(file.readBytes().dropLast(1).toByteArray())

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.Damaged), state.step)
    }

    // The three failures. In each, nothing in Reminders changes.

    @Test
    fun aFileThatCannotBeReadSaysSo() {
        giveKeys()
        TestDocuments.onOpen = { throw FileNotFoundException("the storage app refuses") }

        look(document)

        assertEquals(BackupStep.NotRead, state.step)
    }

    @Test
    fun aBackupWithSomethingRemindersCannotReadIsRefusedAndNothingChanges() {
        giveKeys()
        twoRemindersAndADeletedOne()
        val before = everything()
        val alarms = setup.waiting()
        val records = listOf(otherRecord("task", 1), otherRecord("task", 2))
        writeBackup(crypto, RemindersServices.APP_NAME, OtherContent(dataVersion = 1, records), setup.clock, document)

        look(document)

        assertEquals("the check finds it, before the question", BackupStep.Unreadable, state.step)
        assertEquals(before, everything())
        assertEquals(alarms, setup.waiting())
    }

    @Test
    fun whenTheBackupCannotBePutAsideThereIsNoRoomAndNothingChanges() {
        giveKeys()
        anotherPhone().apply {
            add("Pills", pills())
            writeBackup(document)
        }
        look(document)
        // The staging folder cannot be made: a file stands in its place.
        val staging = File(setup.app.noBackupFilesDir, "shk-restore")
        staging.deleteRecursively()
        staging.writeText("in the way")

        restore()

        assertEquals(BackupStep.NoRoom, state.step)
        assertEquals(emptyList<String>(), everything())
    }

    @Test
    fun aRestoreThatTheDatabaseRefusesChangesNothingAndSaysThereIsNoRoom() {
        giveKeys()
        anotherPhone().apply {
            add("Pills", pills())
            writeBackup(document)
        }
        look(document)
        // As on a full disk: every insert into the table of reminders fails.
        setup.database.refuseWritesTo(ReminderEntity.TABLE)

        restore()

        assertEquals(BackupStep.NoRoom, state.step)
        assertEquals(emptyList<String>(), everything())
    }

    // The file key move (Water's spec, "Files", which Reminders follows).

    /** An app that made a file key before it had a recovery key: the old keyset waits to be moved. */
    private fun aFileKeyFromBeforeTheRecoveryKey() {
        crypto.files.wrap(TestIdSource.idNumber(1), crypto.files.newFileKey())
        giveKeys()
        assertTrue("the move is pending", crypto.setup.fileKeyMoveIsPending())
        assertFalse("and blocks a backup", crypto.backups.mayMakeBackup())
    }

    @Test
    fun aPendingFileKeyMoveIsFinishedWhenTheKeysAreRead() {
        aFileKeyFromBeforeTheRecoveryKey()

        keys.refresh()

        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertTrue("a backup can be made", crypto.backups.mayMakeBackup())
        assertEquals(RecoveryKeyLine.SET_UP, rows?.recoveryKey)
    }

    @Test
    fun aPendingFileKeyMoveIsFinishedBeforeRemindersGoesOn() {
        aFileKeyFromBeforeTheRecoveryKey()

        model.goOn(RecoveryKeyNeed.BACKUP)
        model.opened()
        write(document)

        assertEquals("the backup is not refused as \"not ready\"", BackupStep.Written(count = 0), state.step)
    }

    @Test
    fun theScreensOfRemindersOpenTheFilePickerOnlyOnceTheKeysWereReadAgain() {
        val screens = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val models = RemindersModels(screens, setup.services)
        aFileKeyFromBeforeTheRecoveryKey()

        try {
            work.hold()
            models.backup.goOn(RecoveryKeyNeed.BACKUP)
            assertNull("the file picker waits for the keys", models.backup.state.value.open)

            work.goOn()

            assertFalse("the pending move is finished", crypto.setup.fileKeyMoveIsPending())
            assertEquals("the rows follow", RecoveryKeyLine.SET_UP, models.keys.state.value?.recoveryKey)
            assertEquals(BackupOpen.NewDocument("reminders-2026-11-16.shkbackup"), models.backup.state.value.open)
        } finally {
            // The reads of all screens end before the database closes.
            screens.viewModelStore.clear()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun aMoveOfTheFileKeysThatCannotGoOnNowHidesNothingAndDoesNotStopTheWayOn() {
        keys.refresh()
        assertEquals(RecoveryKeyLine.NOT_SET_UP, rows?.recoveryKey)
        aFileKeyFromBeforeTheRecoveryKey()
        setup.keys.keysetReadFails = { name -> name == "file-key-old" }

        keys.refresh()
        assertEquals("the recovery key is read all the same", KeysNow(recoveryKey = RecoveryKeyLine.SET_UP, appLock = AppLockLine.OFF), rows)
        assertTrue("the move waits", crypto.setup.fileKeyMoveIsPending())
        model.goOn(RecoveryKeyNeed.RESTORE)
        assertEquals("the open document screen opens all the same", BackupOpen.Document, state.open)

        setup.keys.keysetReadFails = null
        keys.refresh()
        assertFalse("the next read ends the move", crypto.setup.fileKeyMoveIsPending())
    }

    /** The security screen, behind the row, says what to do. */
    @Test
    fun aRecoveryKeyThatNobodyCanLookAtSaysSoAndNeverTakesBackWhatItsRowSaid() {
        keys.refresh()
        val before = checkNotNull(rows)

        // For a moment, Android cannot say whether Reminders has its recovery key: the file leads to itself.
        val record = keyFile("record")
        assertTrue(checkNotNull(record.parentFile).mkdirs())
        Files.createSymbolicLink(record.toPath(), record.toPath())
        val inSettingsOpenedNow = runBlocking { setup.services.keys.now() }
        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.NOT_READ, appLock = AppLockLine.OFF), inSettingsOpenedNow)
        keys.refresh()

        assertEquals("a row that showed more keeps it", before, rows)
    }

    @Test
    fun withoutTheKeysOfARecoveryKeyThePendingMoveIsLeftAlone() {
        aFileKeyFromBeforeTheRecoveryKey()
        // The setup stopped: the old keyset is there, the keys of the recovery key are not.
        assertTrue(keyFile("record").delete())

        keys.refresh()

        assertTrue("the old keyset stays", crypto.setup.fileKeyMoveIsPending())
        assertEquals(RecoveryKeyLine.UNFINISHED, rows?.recoveryKey)
    }

    @Test
    fun theStartOfTheAppDeletesWhatAStoppedRestorePutAside() {
        // A restore keeps the records of the backup here, not encrypted, until it ends. The app was stopped before that.
        val putAside = File(setup.app.noBackupFilesDir, "shk-restore/a-stopped-restore/records").apply {
            checkNotNull(parentFile).mkdirs()
            writeBytes(ByteArray(1_000))
        }

        runBlocking { setup.services.start().join() }

        assertFalse(putAside.exists())
        assertFalse(checkNotNull(putAside.parentFile).exists())
    }

    @Test
    fun theStartOfTheAppFinishesAPendingFileKeyMove() {
        aFileKeyFromBeforeTheRecoveryKey()

        setup.services.start()

        assertFalse(crypto.setup.fileKeyMoveIsPending())
    }
}
