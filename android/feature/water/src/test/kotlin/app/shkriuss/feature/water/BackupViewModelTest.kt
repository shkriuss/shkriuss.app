package app.shkriuss.feature.water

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
import app.shkriuss.core.notify.Alarm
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
import app.shkriuss.feature.water.data.GoalEntity
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.ui.WaterModels
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
 * Backup and restore as Settings drives them (docs/apps/water/spec.md,
 * "Backup and restore screens"), with real keys on the stand-in for the
 * Keystore and the documents of a test file picker: what the rows show
 * about the keys, a backup that is written and then checked, each answer
 * for a file Water does not take, each failure, the question before a
 * restore, and the file key move of "Files".
 *
 * The keys are read at once on the test's thread. The database answers on
 * a thread of its own, so [write], [look] and [restore] wait until the
 * dialog that ends the step shows. The local time is UTC, on Friday 13
 * November 2026.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class)
class BackupViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = clockAt(at(14, 5))
    private val water = RemindersSetup(clock)
    private val crypto get() = water.keys.crypto
    private val repository get() = water.repository
    private val keys = KeysViewModel(water.services.keys, Dispatchers.Unconfined)
    private val model = BackupViewModel(water.services.backups, keys::read, Dispatchers.Unconfined)
    private val state get() = model.state.value
    private val rows get() = keys.state.value
    private val document = TestDocuments.uri("water-2026-11-13.shkbackup")

    @Before
    fun aFilePickerWithAFolder() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun closeTheDatabase() {
        TestDocuments.onOpen = {}
        water.database.close()
    }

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

    private fun keyFile(name: String) = File(water.app.filesDir, "shk-keys/$name")

    /** Keeps only the first four bytes of [file], as a write that was cut short would. */
    private fun cutShort(file: File) = file.writeBytes(file.readBytes().copyOf(4))

    /** Everything stored, as text, without the change numbers. */
    /** When the backup of the question was made, and how many drinks it holds, or null while no question shows. */
    private fun asked(): Pair<LocalDateTime, Long>? = (state.step as? BackupStep.Question)?.let { it.madeAt to it.count }

    private fun everything(): List<String> = runBlocking {
        val database = water.database
        (database.intake().all().map { it.copy(changeNumber = 0).toString() } +
            database.goals().all().map { it.copy(changeNumber = 0).toString() } +
            database.settings().all().map { it.copy(changeNumber = 0).toString() }).sorted()
    }

    /** Three drinks, one of them deleted, a goal and a setting: five records, two of them drinks that count. */
    private fun twoDrinksAndMore() = runBlocking {
        repository.addDrink(THE_DAY, 8 * 60, 250)
        repository.addDrink(THE_DAY, 10 * 60, 300)
        val gone = repository.addDrink(THE_DAY, 12 * 60, 500)
        repository.deleteDrink(gone.id)
        repository.setGoal(THE_DAY, 2_500)
        repository.changeSettings { it.copy(cup1Ml = 200) }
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
        water.keys.keysetReadFails = { name -> name == "file-key" }

        keys.refresh()

        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.UNFINISHED, appLock = AppLockLine.NEEDS_REPAIR), rows)
    }

    @Test
    fun onAPhoneWithoutAScreenLockAnAppLockThatCannotBeReadSaysOff() {
        giveKeys()
        cutShort(keyFile("file-key"))
        water.keys.screenLock = false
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
        water.keys.screenLock = false
        keys.refresh()

        assertEquals(AppLockState.RESET, crypto.appLock.state())
        assertEquals("as the notice of core/security says: the app lock is off", AppLockLine.OFF, rows?.appLock)
    }

    // Going on, once the recovery key is there.

    @Test
    fun aBackupGoesOnToTheCreateDocumentScreenWithTheSuggestedName() {
        giveKeys()

        model.goOn(RecoveryKeyNeed.BACKUP)

        assertEquals(BackupOpen.NewDocument("water-2026-11-13.shkbackup"), state.open)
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

        assertEquals("only the first screen opens", BackupOpen.NewDocument("water-2026-11-13.shkbackup"), state.open)
        model.opened()
        model.goOn(RecoveryKeyNeed.APP_LOCK)
        assertEquals("once it opened, the next request goes on", BackupOpen.AppLock, state.open)
    }

    // Making a backup.

    @Test
    fun aBackupIsWrittenThenReadAgainAndCheckedAndSaysHowManyDrinksItHolds() {
        giveKeys()
        twoDrinksAndMore()
        val steps = CopyOnWriteArrayList<Pair<String, BackupStep?>>()
        TestDocuments.onOpen = { mode -> steps += mode to state.step }

        write(document)

        assertEquals(
            "written while \"Writing the backup\" shows, then read while \"Checking the backup\" shows",
            listOf("wt" to BackupStep.Writing(), "r" to BackupStep.Checking()),
            steps.toList(),
        )
        // Three drinks, a goal and a setting are in the file. The deleted drink, the goal and the setting are no drinks.
        assertEquals(BackupStep.Written(count = 2), state.step)
        assertTrue(TestDocuments.file("water-2026-11-13.shkbackup").length() > 0)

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
        assertFalse(TestDocuments.file("water-2026-11-13.shkbackup").exists())
    }

    @Test
    fun aPlaceThatCannotBeWrittenSaysTheBackupCouldNotBeWritten() {
        giveKeys()
        TestDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }

        write(document)

        assertEquals(BackupStep.NotWritten, state.step)
    }

    @Test
    fun aFileThatCannotBeReadBackIsWrittenButNotChecked() {
        giveKeys()
        twoDrinksAndMore()
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }

        write(document)

        assertEquals(BackupStep.WrittenNotChecked(), state.step)
    }

    @Test
    fun aBackupWhosePhoneLocksBeforeTheCheckIsWrittenButNotChecked() {
        giveKeys()
        twoDrinksAndMore()
        TestDocuments.onOpen = { mode -> if (mode == "r") water.keys.phoneLocked = true }

        write(document)

        assertEquals("nothing is known against the file", BackupStep.WrittenNotChecked(), state.step)
        model.close()
        TestDocuments.onOpen = {}
        water.keys.phoneLocked = false
        look(document)
        assertTrue("it is a whole backup", state.step is BackupStep.Question)
    }

    @Test
    fun anOlderCopyThatTheStorageAppHandsBackIsNotTakenForTheNewBackup() {
        giveKeys()
        twoDrinksAndMore()
        write(document)
        assertEquals(BackupStep.Written(count = 2), state.step)
        model.close()
        val older = TestDocuments.file("water-2026-11-13.shkbackup").readBytes()
        runBlocking { repository.addDrink(THE_DAY, 13 * 60, 150) }
        clock.advanceBy(60_000)
        // Right after the new backup is written, the storage app hands back the older copy, which also passes its check.
        TestDocuments.onOpen = { mode -> if (mode == "r") TestDocuments.file("water-2026-11-13.shkbackup").writeBytes(older) }

        write(document)

        assertEquals("not \"Backup written\" with the older copy's drinks", BackupStep.WrittenNotChecked(), state.step)
    }

    @Test
    fun aFileThatDoesNotPassItsCheckIsNamedAtOnce() {
        giveKeys()
        twoDrinksAndMore()
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                val file = TestDocuments.file("water-2026-11-13.shkbackup")
                file.writeBytes(file.readBytes().dropLast(10).toByteArray())
            }
        }

        write(document)

        assertEquals(BackupStep.WrittenNotUsable, state.step)
    }

    @Test
    fun aBackupOfARecordWaterCannotRestoreIsNamedAtOnce() {
        giveKeys()
        twoDrinksAndMore()
        // A stored drink whose creation time is outside what a record can hold. The backup takes it as it is.
        runBlocking { water.database.useWriterConnection { it.executeSQL("UPDATE ${IntakeEntity.TABLE} SET createdAt = -1") } }

        write(document)

        assertEquals("Water's own checks refuse the backup it just wrote", BackupStep.WrittenNotUsable, state.step)
    }

    /** What Water 1.0.0 could store while the phone's clock was before 1970: drinks created before it. */
    private fun drinksThatAnOlderVersionStampedBefore1970() = runBlocking {
        water.database.useWriterConnection { it.executeSQL("UPDATE ${IntakeEntity.TABLE} SET createdAt = -1") }
    }

    @Test
    fun theStartOfTheAppRepairsDrinksThatAnOlderVersionStampedBefore1970SoABackupPassesItsCheck() {
        giveKeys()
        twoDrinksAndMore()
        drinksThatAnOlderVersionStampedBefore1970()
        write(document)
        assertEquals("no phone could restore it", BackupStep.WrittenNotUsable, state.step)
        model.close()

        runBlocking { water.services.start().join() }
        write(document)

        assertEquals(BackupStep.Written(count = 2), state.step)
    }

    @Test
    fun aStartWhoseRepairTheDatabaseRefusesFailsNothingAndTheNextStartRepairs() {
        giveKeys()
        twoDrinksAndMore()
        drinksThatAnOlderVersionStampedBefore1970()
        // An error that reaches no handler would stop the app.
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught += error }
        try {
            water.database.refuseWritesTo(IntakeEntity.TABLE)

            runBlocking { water.services.start().join() }

            assertEquals("the start failed nothing", emptyList<Throwable>(), uncaught.toList())
            write(document)
            assertEquals("nothing was repaired", BackupStep.WrittenNotUsable, state.step)
            model.close()
            water.database.acceptWritesTo(IntakeEntity.TABLE)

            water.startTheApp()
            runBlocking { water.services.start().join() }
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
        clock.setTo(at(9, 30))
        backupOfAnotherPhone(crypto, clock, document) {
            addDrink(THE_DAY, 7 * 60, 150)
            addDrink(THE_DAY, 8 * 60, 250)
            addDrink(THE_DAY, 9 * 60, 300)
            setGoal(THE_DAY, 3_000)
        }
        clock.setTo(at(14, 5))
        val steps = CopyOnWriteArrayList<BackupStep?>()
        TestDocuments.onOpen = { steps += state.step }

        look(document)

        assertEquals("the whole file is checked first, while \"Checking the backup\" shows", listOf<BackupStep?>(BackupStep.Checking()), steps.toList())
        assertEquals(at(9, 30) to 3L, asked())
        assertEquals("nothing is taken before the answer", emptyList<String>(), everything())

        restore()

        assertEquals("read again while \"Restoring the backup\" shows", listOf<BackupStep?>(BackupStep.Checking(), BackupStep.Restoring()), steps.toList())
        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf(300, 250, 150), runBlocking { repository.drinksOf(THE_DAY).first().getOrThrow() }.map { it.amountMl })
        assertEquals(3_000, runBlocking { repository.factsOf(THE_DAY) }.goalMl)
    }

    @Test
    fun aFileThatChangedAfterTheQuestionIsAskedAboutAgainAndNothingIsTakenFirst() {
        giveKeys()
        clock.setTo(at(9, 30))
        backupOfAnotherPhone(crypto, clock, document) { addDrink(THE_DAY, 7 * 60, 150) }
        clock.setTo(at(14, 5))
        look(document)
        assertEquals(at(9, 30) to 1L, asked())

        // A storage app syncs a newer backup into the same file before Restore is tapped.
        clock.setTo(at(14, 10))
        backupOfAnotherPhone(crypto, clock, document) {
            addDrink(THE_DAY, 7 * 60, 150)
            addDrink(THE_DAY, 8 * 60, 250)
        }
        restore()

        assertEquals("asked again, with what the file holds now", at(14, 10) to 2L, asked())
        assertEquals("nothing is taken before the new answer", emptyList<String>(), everything())

        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf(250, 150), runBlocking { repository.drinksOf(THE_DAY).first().getOrThrow() }.map { it.amountMl })
    }

    @Test
    fun cancelAtTheQuestionChangesNothing() {
        giveKeys()
        twoDrinksAndMore()
        val before = everything()
        backupOfAnotherPhone(crypto, clock, document) { addDrink(THE_DAY, 7 * 60, 150) }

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
        val drink = runBlocking { repository.addDrink(THE_DAY, 8 * 60, 250) }
        write(document)
        model.close()
        clock.setTo(at(15, 0))
        runBlocking { repository.deleteDrink(drink.id) }

        look(document)
        assertEquals(at(14, 5) to 1L, asked())
        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals("the deletion is the newer edit, so it stays", emptyList<Drink>(), runBlocking { repository.drinksOf(THE_DAY).first().getOrThrow() })
    }

    @Test
    fun afterARestoreTheRemindersFollowTheRestoredData() {
        giveKeys()
        backupOfAnotherPhone(crypto, clock, document) { changeSettings { it.copy(remindersOn = true) } }
        assertEquals("no reminders yet on this phone", emptyList<Long>(), water.waiting())

        look(document)
        restore()

        assertEquals("the alarm of the restored settings", listOf(water.millisOf(at(15, 0))), water.waiting())
    }

    @Test
    fun afterARestoreTheSyncAppIsPokedSoThatTheRestoredRecordsGo() {
        giveKeys()
        backupOfAnotherPhone(crypto, clock, document) { addDrink(THE_DAY, 7 * 60, 150) }
        assertTrue(runBlocking { water.services.sync.setOn(true) })
        look(document)
        val before = water.syncApp.pokes.get()

        restore()

        assertEquals(BackupStep.Restored, state.step)
        // Nothing waits for a poke, so it can come a moment after the restore ended.
        runBlocking { withTimeout(10_000) { while (water.syncApp.pokes.get() == before) delay(5) } }
        assertEquals(before + 1, water.syncApp.pokes.get())
    }

    @Test
    fun aRestoreStandsWhenTheRemindersCannotReadTheDatabaseAfterIt() {
        giveKeys()
        backupOfAnotherPhone(crypto, clock, document) { addDrink(THE_DAY, 7 * 60, 150) }
        // A reminder shows, so after the restore the reminders read today's goal to see whether it still fits.
        runBlocking { repository.changeSettings { it.copy(remindersOn = true) } }
        clock.setTo(at(15, 0))
        water.reminders.onAlarm(Alarm(WaterReminders.ALARM, water.millisOf(at(15, 0))), water.app.notify.notifications)
        assertNotNull(water.reminder())
        look(document)
        water.database.refuseReadsOf(GoalEntity.TABLE)

        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf(150), runBlocking { water.database.intake().all() }.map { it.amountMl })
        assertNotNull("the reminder stays until the next change", water.reminder())
    }

    // A file Water does not take: each answer of docs/user/backup.md.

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
        writeBackup(crypto, WaterServices.APP_NAME, OtherContent(dataVersion = 2, emptyList()), clock, document)

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.NewerVersion), state.step)
    }

    @Test
    fun aBackupOfAnotherAppIsNamedWithThatApp() {
        giveKeys()
        val notes = SoftwareKeysApp(temporary.newFolder(), AppName.of("notes"))
        notes.crypto.setup.storeDerivedKeys(notes.crypto.setup.createRecoveryKey())
        writeBackup(notes.crypto, AppName.of("notes"), OtherContent(dataVersion = 1, emptyList()), clock, document)

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.OtherApp("notes")), state.step)
    }

    @Test
    fun aBackupMadeWithOtherWordsIsNamedWithTheShortNameOfItsKey() {
        giveKeys()
        val other = SoftwareKeysApp(temporary.newFolder(), WaterServices.APP_NAME)
        other.crypto.setup.storeDerivedKeys(other.crypto.setup.createRecoveryKey())
        backupOfAnotherPhone(other.crypto, clock, document) { addDrink(THE_DAY, 7 * 60, 150) }

        look(document)

        val keyId = other.crypto.backups.keyId()
        assertEquals(BackupStep.Refused(BackupAnswer.OtherRecoveryKey(keyId)), state.step)
        assertTrue("eight hex digits: $keyId", Regex("[0-9a-f]{8}").matches(keyId.toString()))
    }

    @Test
    fun withoutKeysARestoreSaysSo() {
        val other = SoftwareKeysApp(temporary.newFolder(), WaterServices.APP_NAME)
        other.crypto.setup.storeDerivedKeys(other.crypto.setup.createRecoveryKey())
        backupOfAnotherPhone(other.crypto, clock, document) { addDrink(THE_DAY, 7 * 60, 150) }

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.NoKeysNow), state.step)
    }

    @Test
    fun aFileThatIsCutShortIsNamedAsDamaged() {
        giveKeys()
        backupOfAnotherPhone(crypto, clock, document) { addDrink(THE_DAY, 7 * 60, 150) }
        val file = TestDocuments.file("water-2026-11-13.shkbackup")
        file.writeBytes(file.readBytes().dropLast(1).toByteArray())

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.Damaged), state.step)
    }

    // The three failures. In each, nothing in Water changes.

    @Test
    fun aFileThatCannotBeReadSaysSo() {
        giveKeys()
        TestDocuments.onOpen = { throw FileNotFoundException("the storage app refuses") }

        look(document)

        assertEquals(BackupStep.NotRead, state.step)
    }

    @Test
    fun aBackupWithSomethingWaterCannotReadIsRefusedAndNothingChanges() {
        giveKeys()
        twoDrinksAndMore()
        val before = everything()
        val records = listOf(otherRecord("note", 1), otherRecord("note", 2))
        writeBackup(crypto, WaterServices.APP_NAME, OtherContent(dataVersion = 1, records), clock, document)

        look(document)

        assertEquals("the check finds it, before the question", BackupStep.Unreadable, state.step)
        assertEquals(before, everything())
    }

    @Test
    fun whenTheBackupCannotBePutAsideThereIsNoRoomAndNothingChanges() {
        giveKeys()
        backupOfAnotherPhone(crypto, clock, document) { addDrink(THE_DAY, 7 * 60, 150) }
        look(document)
        // The staging folder cannot be made: a file stands in its place.
        val staging = File(water.app.noBackupFilesDir, "shk-restore")
        staging.deleteRecursively()
        staging.writeText("in the way")

        restore()

        assertEquals(BackupStep.NoRoom, state.step)
        assertEquals(emptyList<String>(), everything())
    }

    @Test
    fun aRestoreThatTheDatabaseRefusesChangesNothingAndSaysThereIsNoRoom() {
        giveKeys()
        backupOfAnotherPhone(crypto, clock, document) {
            addDrink(THE_DAY, 7 * 60, 150)
            setGoal(THE_DAY, 2_500)
        }
        look(document)
        // As on a full disk: every write to the table of goals fails. The drink comes first, so its write rolls back.
        water.database.refuseWritesTo(GoalEntity.TABLE)

        restore()

        assertEquals(BackupStep.NoRoom, state.step)
        assertEquals(emptyList<String>(), everything())
    }

    // The file key move (spec, "Files").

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
    fun aPendingFileKeyMoveIsFinishedBeforeWaterGoesOn() {
        aFileKeyFromBeforeTheRecoveryKey()

        model.goOn(RecoveryKeyNeed.BACKUP)
        model.opened()
        write(document)

        assertEquals("the backup is not refused as \"not ready\"", BackupStep.Written(count = 0), state.step)
    }

    @Test
    fun theScreensOfWaterReadTheKeysOnTheWayOnToo() {
        val screens = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val models = WaterModels(screens, water.services)
        aFileKeyFromBeforeTheRecoveryKey()

        try {
            models.backup.goOn(RecoveryKeyNeed.BACKUP)

            assertFalse("the pending move is finished", crypto.setup.fileKeyMoveIsPending())
            assertEquals("the rows follow", RecoveryKeyLine.SET_UP, models.keys.state.value?.recoveryKey)
            assertEquals(BackupOpen.NewDocument("water-2026-11-13.shkbackup"), models.backup.state.value.open)
        } finally {
            // The reads of all screens end before the database closes.
            screens.viewModelStore.clear()
            ShadowLooper.idleMainLooper()
        }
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
    fun aMoveOfTheFileKeysThatCannotGoOnNowHidesNothingAndDoesNotStopTheWayOn() {
        keys.refresh()
        assertEquals(RecoveryKeyLine.NOT_SET_UP, rows?.recoveryKey)
        aFileKeyFromBeforeTheRecoveryKey()
        water.keys.keysetReadFails = { name -> name == "file-key-old" }

        keys.refresh()
        assertEquals("the recovery key is read all the same", KeysNow(recoveryKey = RecoveryKeyLine.SET_UP, appLock = AppLockLine.OFF), rows)
        assertTrue("the move waits", crypto.setup.fileKeyMoveIsPending())
        model.goOn(RecoveryKeyNeed.RESTORE)
        assertEquals("the open document screen opens all the same", BackupOpen.Document, state.open)

        water.keys.keysetReadFails = null
        keys.refresh()
        assertFalse("the next read ends the move", crypto.setup.fileKeyMoveIsPending())
    }

    /** The security screen, behind the row, says what to do. */
    @Test
    fun aRecoveryKeyThatNobodyCanLookAtSaysSoAndNeverTakesBackWhatItsRowSaid() {
        keys.refresh()
        val before = checkNotNull(rows)

        // For a moment, Android cannot say whether Water has its recovery key: the file leads to itself.
        val record = keyFile("record")
        assertTrue(checkNotNull(record.parentFile).mkdirs())
        Files.createSymbolicLink(record.toPath(), record.toPath())
        val inSettingsOpenedNow = runBlocking { water.services.keys.now() }
        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.NOT_READ, appLock = AppLockLine.OFF), inSettingsOpenedNow)
        keys.refresh()

        assertEquals("a row that showed more keeps it", before, rows)
    }
    @Test
    fun theStartOfTheAppDeletesWhatAStoppedRestorePutAsideAndEndsAPendingMoveOfTheFileKeys() {
        // A restore keeps the records of the backup here, not encrypted, until it ends. The app was stopped before that.
        val putAside = File(water.app.noBackupFilesDir, "shk-restore/a-stopped-restore/records").apply {
            checkNotNull(parentFile).mkdirs()
            writeBytes(ByteArray(1_000))
        }
        aFileKeyFromBeforeTheRecoveryKey()

        runBlocking { water.services.start().join() }

        assertFalse(checkNotNull(putAside.parentFile).exists())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
    }
}
