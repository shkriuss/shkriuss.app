package app.shkriuss.feature.budget

import android.net.Uri
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupOpen
import app.shkriuss.core.backup.BackupRunner
import app.shkriuss.core.backup.BackupScreen
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.security.AppLockLine
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.ui.BudgetModels
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
 * Backup and restore as Settings drives them (docs/apps/budget/spec.md,
 * "As in Water, Tasks and Notes" and "Backup contents"), with real keys
 * on the stand-in for the Keystore and the documents of a test file
 * picker: what the rows show about the keys, the wipe before a backup, a
 * backup that is written and then checked, each answer for a file Budget
 * does not take, each failure, the question before a restore, the sweep
 * after it, and the file key move.
 *
 * The keys are read at once on the test's thread, unless a test holds
 * [work] back. The database answers on
 * a thread of its own, so [write], [look] and [restore] wait until the
 * dialog that ends the step shows. The phone is on Wednesday 16 December
 * 2026, as in the spec's examples, in [zone].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB")
class BackupViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val database = memoryDatabase()
    private val clock = clockAt()
    private var zone: ZoneId = ZoneOffset.UTC
    private val keystore = SoftwareKeysApp(File(context.filesDir, "shk-keys"), BudgetServices.APP_NAME)
    private val crypto get() = keystore.crypto

    /** Where the app does its work. A test can hold it. */
    private val work = HeldWork()
    private val services = BudgetServices(context, BudgetDatabase.file(context), database, clock, TestIdSource(), crypto, work, zone = { zone })
    private val repository get() = services.repository
    private val keys = KeysViewModel(services.keys, Dispatchers.Unconfined)
    private val model = BackupViewModel(services.backups, keys::read, Dispatchers.Unconfined)
    private val state get() = model.state.value
    private val rows get() = keys.state.value
    private val document = TestDocuments.uri("budget-2026-12-16.shkbackup")
    private val phones = mutableListOf<AnotherPhone>()
    private val models = StartedModels()

    @Before
    fun aFilePickerWithAFolder() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun closeTheDatabases() {
        TestDocuments.onOpen = {}
        models.end()
        phones.forEach { it.close() }
        services.scope.cancel()
        database.close()
    }

    /** Another phone with the same recovery key as this one, unless [keys] are others. */
    private fun anotherPhone(keys: SoftwareKeysApp? = null): AnotherPhone =
        AnotherPhone(keys?.crypto ?: crypto, clock).also { phones += it }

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

    /** The app starts. Returns once its sweep is over, so that the test does not close the database under it. */
    private fun startTheApp() {
        services.start()
        runBlocking { services.snackbars.inTurn { } }
    }

    /** The app gets its keys from a new recovery key, as the create flow stores them. */
    private fun giveKeys(): RecoveryKey = crypto.setup.createRecoveryKey().also { crypto.setup.storeDerivedKeys(it) }

    private fun keyFile(name: String) = File(context.filesDir, "shk-keys/$name")

    /** Keeps only the first four bytes of [file], as a write that was cut short would. */
    private fun cutShort(file: File) = file.writeBytes(file.readBytes().copyOf(4))

    /** Every record stored, deleted ones too, as text, without the change numbers. */
    private fun everything(): List<String> = runBlocking {
        database.categories().every().map { it.copy(changeNumber = 0).toString() } +
            database.entries().every().map { it.copy(changeNumber = 0).toString() } +
            database.limits().every().map { it.copy(changeNumber = 0).toString() } +
            database.settings().every().map { it.copy(changeNumber = 0).toString() }
    }.sorted()

    /** When the backup of the question was made, and how many entries it holds, or null while no question shows. */
    private fun asked(): Pair<LocalDateTime, Long>? = (state.step as? BackupStep.Question)?.let { it.madeAt to it.count }

    /** The notes of the entries that are not deleted. */
    private fun notes(): List<String> = runBlocking { database.entries().every() }.filter { it.record.deletedAt == null }.map { it.note }.sorted()

    /** Adds an entry of spending in GEL, as the form does. */
    private fun add(note: String, minor: Long = 1_250, categoryId: String = NO_CATEGORY): Entry =
        checkNotNull(runBlocking { repository.addEntry(NewEntry(Kind.SPENDING, gel(minor), categoryId, DEC_16, note)) })

    /** A category, two entries and a deleted one: two count. A category is no entry, so it does not count either. */
    private fun twoEntriesAndADeletedOne(): Entry {
        val food = checkNotNull(runBlocking { repository.addCategory("Food", Kind.SPENDING) })
        add("Lunch", categoryId = food.id)
        add("Bus", minor = 150)
        val old = add("Old", minor = 500)
        runBlocking { repository.deleteEntry(old.id) }
        return old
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
        keystore.keysetReadFails = { name -> name == "file-key" }

        keys.refresh()

        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.UNFINISHED, appLock = AppLockLine.NEEDS_REPAIR), rows)
    }

    @Test
    fun onAPhoneWithoutAScreenLockAnAppLockThatCannotBeReadSaysOff() {
        giveKeys()
        cutShort(keyFile("file-key"))
        keystore.screenLock = false

        keys.refresh()

        assertEquals(AppLockLine.OFF, rows?.appLock)
        assertNotNull(rows)
    }

    @Test
    fun afterAResetTheAppLockSaysOff() {
        val key = giveKeys()
        crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()

        // The app is locked, and the user removes the phone's screen lock: Android deletes the key of the app lock.
        crypto.appLock.lock()
        keystore.screenLock = false
        keys.refresh()

        assertEquals(AppLockState.RESET, crypto.appLock.state())
        assertEquals(AppLockLine.OFF, rows?.appLock)
    }

    // Going on, once the recovery key is there.

    @Test
    fun aBackupGoesOnToTheCreateDocumentScreenWithTheSuggestedName() {
        giveKeys()

        model.goOn(RecoveryKeyNeed.BACKUP)

        assertEquals(BackupOpen.NewDocument("budget-2026-12-16.shkbackup"), state.open)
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
        model.goOn(RecoveryKeyNeed.APP_LOCK)

        assertEquals("only the first screen opens", BackupOpen.NewDocument("budget-2026-12-16.shkbackup"), state.open)
        model.opened()
        model.goOn(RecoveryKeyNeed.APP_LOCK)
        assertEquals(BackupOpen.AppLock, state.open)
    }

    // Making a backup.

    @Test
    fun aBackupIsWrittenThenReadAgainAndCheckedAndSaysHowManyEntriesItHolds() {
        giveKeys()
        twoEntriesAndADeletedOne()
        val steps = CopyOnWriteArrayList<Pair<String, BackupStep?>>()
        TestDocuments.onOpen = { mode -> steps += mode to state.step }

        write(document)

        assertEquals(
            "written while \"Writing the backup\" shows, then read while \"Checking the backup\" shows",
            listOf("wt" to BackupStep.Writing(), "r" to BackupStep.Checking()),
            steps.toList(),
        )
        // A category and three entries are in the file. The deleted entry and the category do not count.
        assertEquals(BackupStep.Written(count = 2), state.step)
        assertTrue(TestDocuments.file("budget-2026-12-16.shkbackup").length() > 0)

        model.close()
        assertNull(state.step)
    }

    @Test
    fun theWipeComesFirstSoADeletedEntryIsInTheBackupOnlyWiped() {
        giveKeys()
        val old = twoEntriesAndADeletedOne()

        write(document)

        assertEquals(BackupStep.Written(count = 2), state.step)
        val stored = checkNotNull(runBlocking { database.entries().find(old.id) })
        assertEquals("the deleted entry was wiped before the backup", BudgetRules.wiped(stored), stored)
        assertTrue(stored.record.deletedAt != null)
    }

    @Test
    fun aWipeThatTheDatabaseRefusesStopsTheBackupBeforeItIsWritten() {
        giveKeys()
        twoEntriesAndADeletedOne()
        // As on a full disk: the wipe cannot write.
        database.refuseWritesTo(EntryEntity.TABLE)
        val opened = CopyOnWriteArrayList<String>()
        TestDocuments.onOpen = { mode -> opened += mode }

        write(document)

        assertEquals(BackupStep.NotWiped, state.step)
        assertEquals("the file is not even opened", emptyList<String>(), opened.toList())
    }

    /** What a backup holds is read from the records, not from the files of the database. */
    @Test
    fun aWriteAheadFileThatCannotBeCutDoesNotStopTheBackup() {
        giveKeys()
        val old = twoEntriesAndADeletedOne()
        // As while another read stays open: the wipe is written, and the write-ahead file still holds the deleted words.
        var cuts = 0
        val held = BudgetRepository(database, clock, TestIdSource(), checkpoint = { cuts++; false }, defaultCurrency = { "GEL" })
        val app = BudgetBackup(held, BudgetSnackbars(held, services.scope, Dispatchers.Unconfined))
        val content = BudgetBackupContent(database, clock, TestIdSource())
        val runner = BackupRunner(context, crypto, BudgetServices.APP_NAME, app, services.databaseFile, content, clock, { zone }, Dispatchers.Unconfined)

        val ended = runBlocking { runner.write(document) {} }

        assertEquals("the sweep tried", 1, cuts)
        assertEquals(BackupStep.Written(count = 2), ended)
        val stored = checkNotNull(runBlocking { database.entries().find(old.id) })
        assertEquals("the deleted entry is in it only wiped", BudgetRules.wiped(stored), stored)
    }

    @Test
    fun aDeletedEntryWhoseUndoIsStillOpenStopsTheBackup() {
        giveKeys()
        val lunch = add("Lunch")
        // "Entry deleted" with Undo still shows: the sweep leaves the entry as it is.
        runBlocking { services.snackbars.offer(services.snackbars.leaveCount(), deleting = lunch.id) { repository.deleteEntry(lunch.id)?.let(BudgetMessage::EntryDeleted) } }

        write(document)

        assertEquals(BackupStep.NotWiped, state.step)
        assertEquals("the entry keeps its content for Undo", "Lunch", runBlocking { database.entries().find(lunch.id) }?.note)
    }

    /** Without its turn, the wipe would take what **Undo** is about to offer back. */
    @Test
    fun theWipeWaitsForADeletionWhoseUndoDoesNotShowYet() {
        giveKeys()
        val lunch = add("Lunch")
        val deleted = CompletableDeferred<Unit>()
        val shows = CompletableDeferred<Unit>()
        services.scope.launch {
            services.snackbars.offer(services.snackbars.leaveCount(), deleting = lunch.id) {
                repository.deleteEntry(lunch.id)?.let(BudgetMessage::EntryDeleted).also {
                    deleted.complete(Unit)
                    shows.await()
                }
            }
        }
        runBlocking { deleted.await() }

        model.write(document)

        stays { state.step == BackupStep.Writing() }
        shows.complete(Unit)
        waitForTheEnd()
        assertEquals(BackupStep.NotWiped, state.step)
        assertEquals("the entry keeps its content for Undo", "Lunch", runBlocking { database.entries().find(lunch.id) }?.note)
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
        assertFalse(TestDocuments.file("budget-2026-12-16.shkbackup").exists())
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
        twoEntriesAndADeletedOne()
        write(document)
        assertEquals(BackupStep.Written(count = 2), state.step)
        model.close()
        val older = TestDocuments.file("budget-2026-12-16.shkbackup").readBytes()
        clock.advanceBy(60_000)
        add("Dinner")
        // Right after the new backup is written, the storage app hands back the older copy, which also passes its check.
        TestDocuments.onOpen = { mode -> if (mode == "r") TestDocuments.file("budget-2026-12-16.shkbackup").writeBytes(older) }

        write(document)

        assertEquals("not \"Backup written\" with the older copy's entries", BackupStep.WrittenNotChecked(), state.step)
    }

    @Test
    fun aFileThatCannotBeReadBackIsWrittenButNotChecked() {
        giveKeys()
        twoEntriesAndADeletedOne()
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }

        write(document)

        assertEquals(BackupStep.WrittenNotChecked(), state.step)
    }

    @Test
    fun aBackupWhosePhoneLocksBeforeTheCheckIsWrittenButNotChecked() {
        giveKeys()
        twoEntriesAndADeletedOne()
        TestDocuments.onOpen = { mode -> if (mode == "r") keystore.phoneLocked = true }

        write(document)

        assertEquals("nothing is known against the file", BackupStep.WrittenNotChecked(), state.step)
        model.close()
        TestDocuments.onOpen = {}
        keystore.phoneLocked = false
        look(document)
        assertTrue("it is a whole backup", state.step is BackupStep.Question)
    }

    @Test
    fun aFileThatDoesNotPassItsCheckIsNamedAtOnce() {
        giveKeys()
        twoEntriesAndADeletedOne()
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                val file = TestDocuments.file("budget-2026-12-16.shkbackup")
                file.writeBytes(file.readBytes().dropLast(10).toByteArray())
            }
        }

        write(document)

        assertEquals(BackupStep.WrittenNotUsable, state.step)
    }

    @Test
    fun aBackupOfARecordBudgetCannotRestoreIsNamedAtOnce() {
        giveKeys()
        twoEntriesAndADeletedOne()
        // A stored category whose creation time is outside what a record can hold. The backup takes it as it is.
        runBlocking { database.useWriterConnection { it.executeSQL("UPDATE ${CategoryEntity.TABLE} SET createdAt = -1") } }

        write(document)

        assertEquals("Budget's own checks refuse the backup it just wrote", BackupStep.WrittenNotUsable, state.step)
    }

    /** The entry is dated on the nearest day Budget keeps, and its times are within what a record can hold. */
    @Test
    fun anEntrySavedWithAClockFarOffHasTheNearestDayAndItsBackupCanBeRestored() {
        giveKeys()
        val form = models.started(EntryFormViewModel(repository, services.snackbars, services.now, Dispatchers.Unconfined, { ENGLISH_MARKS }))
        val nearest = listOf(1960 to Days.FIRST, 2101 to Days.LAST, 12_000 to Days.LAST)
        nearest.forEachIndexed { index, (year, day) ->
            clock.setTo(THE_TIME.withYear(year))
            form.openNew(NewEntryStart(Kind.SPENDING, NO_CATEGORY, null, "GEL"))
            form.onAmountChange("5")
            form.onNoteChange("$year")
            // The state shows no form until the database has answered: seen open first, a closed form means it was saved.
            form.state.await { it.form?.note == "$year" }
            form.save()
            form.state.await { it.form == null }
            val saved = runBlocking { database.entries().every() }.single { it.note == "$year" }
            assertEquals("the day of an entry saved in $year", Days.of(day), saved.day)

            write(document)
            assertEquals("a backup made in $year", BackupStep.Written(count = index + 1L), state.step)
            model.close()
            look(document)
            restore()
            assertEquals("its restore", BackupStep.Restored, state.step)
            model.close()
        }
    }

    // Restoring a backup.

    @Test
    fun aGoodFileGivesTheQuestionAndRestoreTakesItsRecords() {
        giveKeys()
        anotherPhone().apply {
            val food = addCategory("Food")
            add("Lunch", 1_250, food.id)
            add("Bus", 150)
            add("Rent", 80_000)
            writeBackup(document)
        }
        clock.advanceBy(3_600_000)
        val steps = CopyOnWriteArrayList<BackupStep?>()
        TestDocuments.onOpen = { steps += state.step }

        look(document)

        assertEquals("the whole file is checked first, while \"Checking the backup\" shows", listOf<BackupStep?>(BackupStep.Checking()), steps.toList())
        assertEquals("made at 09:30, with 3 entries", THE_TIME to 3L, asked())
        assertEquals("nothing is taken before the answer", emptyList<String>(), everything())

        restore()

        assertEquals("read again while \"Restoring the backup\" shows", listOf<BackupStep?>(BackupStep.Checking(), BackupStep.Restoring()), steps.toList())
        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf("Bus", "Lunch", "Rent"), notes())
        val food = runBlocking { database.categories().every() }.single()
        assertEquals("an entry is in its category again", food.record.id, runBlocking { database.entries().every() }.single { it.note == "Lunch" }.categoryId)
    }

    @Test
    fun theQuestionSaysWhenTheBackupWasMadeInThePhonesTimeZoneNow() {
        giveKeys()
        anotherPhone().apply {
            add("Lunch", 1_250)
            writeBackup(document)
        }
        zone = ZoneId.of("Asia/Tbilisi")

        look(document)

        assertEquals("09:30 in UTC is 13:30 in Tbilisi", THE_TIME.plusHours(4) to 1L, asked())
    }

    @Test
    fun aRestoreWipesWhatTheBackupHoldsDeletedWithItsContent() {
        giveKeys()
        // Only a backup made outside Budget holds a deleted entry with its content. It is within the limits, so it is taken.
        val gone = EntryEntity(RecordFields(TestIdSource.idNumber(501), 1_000, 5_000, 5_000), 0, 0, 1_250, "GEL", NO_CATEGORY, Days.of(DEC_16), "Lunch")
        val records = listOf(BudgetBackupCodec.encode(gone))
        writeBackup(crypto, BudgetServices.APP_NAME, OtherContent(BudgetBackupContent.DATA_VERSION, records), clock, document)
        look(document)
        assertEquals("a deleted entry does not count", THE_TIME to 0L, asked())

        restore()

        assertEquals(BackupStep.Restored, state.step)
        val stored = checkNotNull(runBlocking { database.entries().find(gone.record.id) })
        assertEquals("the sweep after the restore wiped it", BudgetRules.wiped(stored), stored)
    }

    @Test
    fun aFileThatChangedAfterTheQuestionIsAskedAboutAgainAndNothingIsTakenFirst() {
        giveKeys()
        val phone = anotherPhone().apply {
            add("Lunch", 1_250)
            writeBackup(document)
        }
        look(document)
        assertEquals(THE_TIME to 1L, asked())

        // A storage app syncs a newer backup into the same file before Restore is tapped.
        clock.advanceBy(60_000)
        phone.add("Bus", 150)
        phone.writeBackup(document)
        restore()

        assertEquals("asked again, with what the file holds now", THE_TIME.plusMinutes(1) to 2L, asked())
        assertEquals("nothing is taken before the new answer", emptyList<String>(), everything())

        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf("Bus", "Lunch"), notes())
    }

    @Test
    fun cancelAtTheQuestionChangesNothing() {
        giveKeys()
        twoEntriesAndADeletedOne()
        val before = everything()
        anotherPhone().apply {
            add("Lunch", 1_250)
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
        val lunch = add("Lunch")
        write(document)
        model.close()
        clock.advanceBy(60_000)
        runBlocking { repository.deleteEntry(lunch.id) }

        look(document)
        assertEquals(THE_TIME to 1L, asked())
        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals("the deletion is the newer edit, so it stays", emptyList<String>(), notes())
    }

    // A file Budget does not take: each answer of docs/user/backup.md.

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
        writeBackup(crypto, BudgetServices.APP_NAME, OtherContent(dataVersion = 2, emptyList()), clock, document)

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.NewerVersion), state.step)
    }

    @Test
    fun aBackupOfAnotherAppIsNamedWithThatApp() {
        giveKeys()
        val water = SoftwareKeysApp(temporary.newFolder(), AppName.of("water"))
        water.crypto.setup.storeDerivedKeys(water.crypto.setup.createRecoveryKey())
        writeBackup(water.crypto, AppName.of("water"), OtherContent(dataVersion = 1, emptyList()), clock, document)

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.OtherApp("water")), state.step)
    }

    @Test
    fun aBackupMadeWithOtherWordsIsNamedWithTheShortNameOfItsKey() {
        giveKeys()
        val otherKeys = SoftwareKeysApp(temporary.newFolder(), BudgetServices.APP_NAME)
        otherKeys.crypto.setup.storeDerivedKeys(otherKeys.crypto.setup.createRecoveryKey())
        anotherPhone(otherKeys).apply {
            add("Lunch", 1_250)
            writeBackup(document)
        }

        look(document)

        val keyId = otherKeys.crypto.backups.keyId()
        assertEquals(BackupStep.Refused(BackupAnswer.OtherRecoveryKey(keyId)), state.step)
        assertTrue("eight hex digits: $keyId", Regex("[0-9a-f]{8}").matches(keyId.toString()))
    }

    @Test
    fun withoutKeysARestoreSaysSo() {
        val otherKeys = SoftwareKeysApp(temporary.newFolder(), BudgetServices.APP_NAME)
        otherKeys.crypto.setup.storeDerivedKeys(otherKeys.crypto.setup.createRecoveryKey())
        anotherPhone(otherKeys).apply {
            add("Lunch", 1_250)
            writeBackup(document)
        }

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.NoKeysNow), state.step)
    }

    @Test
    fun aFileThatIsCutShortIsNamedAsDamaged() {
        giveKeys()
        anotherPhone().apply {
            add("Lunch", 1_250)
            writeBackup(document)
        }
        val file = TestDocuments.file("budget-2026-12-16.shkbackup")
        file.writeBytes(file.readBytes().dropLast(1).toByteArray())

        look(document)

        assertEquals(BackupStep.Refused(BackupAnswer.Damaged), state.step)
    }

    // The three failures. In each, nothing in Budget changes.

    @Test
    fun aFileThatCannotBeReadSaysSo() {
        giveKeys()
        TestDocuments.onOpen = { throw FileNotFoundException("the storage app refuses") }

        look(document)

        assertEquals(BackupStep.NotRead, state.step)
    }

    @Test
    fun aBackupWithSomethingBudgetCannotReadIsRefusedAndNothingChanges() {
        giveKeys()
        twoEntriesAndADeletedOne()
        val before = everything()
        val records = listOf(otherRecord("reminder", 1), otherRecord("reminder", 2))
        writeBackup(crypto, BudgetServices.APP_NAME, OtherContent(dataVersion = 1, records), clock, document)

        look(document)

        assertEquals("the check finds it, before the question", BackupStep.Unreadable, state.step)
        assertEquals(before, everything())
    }

    @Test
    fun whenTheBackupCannotBePutAsideThereIsNoRoomAndNothingChanges() {
        giveKeys()
        anotherPhone().apply {
            add("Lunch", 1_250)
            writeBackup(document)
        }
        look(document)
        // The staging folder cannot be made: a file stands in its place.
        val staging = File(context.noBackupFilesDir, "shk-restore")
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
            add("Lunch", 1_250, addCategory("Food").id)
            writeBackup(document)
        }
        look(document)
        // As on a full disk: every write to the table of entries fails. The category comes first, so its write rolls back.
        database.refuseWritesTo(EntryEntity.TABLE)

        restore()

        assertEquals(BackupStep.NoRoom, state.step)
        assertEquals(emptyList<String>(), everything())
    }

    // The file key move (Water's spec, "Files", which Budget follows).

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
    fun aPendingFileKeyMoveIsFinishedBeforeBudgetGoesOn() {
        aFileKeyFromBeforeTheRecoveryKey()

        model.goOn(RecoveryKeyNeed.BACKUP)
        model.opened()
        write(document)

        assertEquals("the backup is not refused as \"not ready\"", BackupStep.Written(count = 0), state.step)
    }

    @Test
    fun theScreensOfBudgetOpenTheFilePickerOnlyOnceTheKeysWereReadAgain() {
        val screens = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val ofScreens = BudgetModels(screens, services)
        aFileKeyFromBeforeTheRecoveryKey()

        try {
            work.hold()
            ofScreens.backup.goOn(RecoveryKeyNeed.BACKUP)
            assertNull("the file picker waits for the keys", ofScreens.backup.state.value.open)

            work.goOn()

            assertFalse("the pending move is finished", crypto.setup.fileKeyMoveIsPending())
            assertEquals("the rows follow", RecoveryKeyLine.SET_UP, ofScreens.keys.state.value?.recoveryKey)
            assertEquals(BackupOpen.NewDocument("budget-2026-12-16.shkbackup"), ofScreens.backup.state.value.open)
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
        keystore.keysetReadFails = { name -> name == "file-key-old" }

        keys.refresh()
        assertEquals("the recovery key is read all the same", KeysNow(recoveryKey = RecoveryKeyLine.SET_UP, appLock = AppLockLine.OFF), rows)
        assertTrue("the move waits", crypto.setup.fileKeyMoveIsPending())
        model.goOn(RecoveryKeyNeed.RESTORE)
        assertEquals("the open document screen opens all the same", BackupOpen.Document, state.open)

        keystore.keysetReadFails = null
        keys.refresh()
        assertFalse("the next read ends the move", crypto.setup.fileKeyMoveIsPending())
    }

    /** The security screen, behind the row, says what to do. */
    @Test
    fun aRecoveryKeyThatNobodyCanLookAtSaysSoAndNeverTakesBackWhatItsRowSaid() {
        keys.refresh()
        val before = checkNotNull(rows)

        // For a moment, Android cannot say whether Budget has its recovery key: the file leads to itself.
        val record = keyFile("record")
        assertTrue(checkNotNull(record.parentFile).mkdirs())
        Files.createSymbolicLink(record.toPath(), record.toPath())
        val inSettingsOpenedNow = runBlocking { services.keys.now() }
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
    fun theStartOfTheAppFinishesAPendingFileKeyMove() {
        aFileKeyFromBeforeTheRecoveryKey()

        startTheApp()

        eventually { !crypto.setup.fileKeyMoveIsPending() }
    }

    @Test
    fun theStartOfTheAppDeletesWhatAStoppedRestorePutAside() {
        // A restore keeps the records of the backup here, not encrypted, until it ends. The app was stopped before that.
        val putAside = File(context.noBackupFilesDir, "shk-restore/a-stopped-restore/records").apply {
            checkNotNull(parentFile).mkdirs()
            writeBytes(ByteArray(1_000))
        }

        startTheApp()

        // On a thread of its own: neither the app's start nor its sweep waits for it.
        eventually { !checkNotNull(putAside.parentFile).exists() }
    }
}
