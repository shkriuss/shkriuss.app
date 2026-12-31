package app.shkriuss.feature.meals

import android.net.Uri
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupOpen
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupScreen
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.security.AppLockLine
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.meals.data.MealEntity
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Backup and restore as Settings drives them (docs/apps/meals/spec.md,
 * "Backup, restore, recovery key and app lock" and "Backup contents"),
 * with real keys on the stand-in for the Keystore and the documents of a
 * test file picker: what the rows show about the keys, a backup that is
 * written and then checked, what stops a backup before it is written,
 * the question before a restore, the answers, and the move of the photo
 * keys.
 *
 * The work runs on threads of its own, so [write], [look] and [restore]
 * wait until the dialog that ends the step shows. The phone's clock is at
 * Wednesday 16 December 2026, 13:05 UTC, as in the spec's examples, and the
 * phone is in [zone].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private var zone: ZoneId = ZoneOffset.UTC
    private val phone by lazy { MealsPhone(temporary.newFolder(), zone = { zone }) }
    private val crypto get() = phone.keys.crypto
    private val keys by lazy { KeysViewModel(phone.services.keys, Dispatchers.Unconfined) }
    private val model by lazy { BackupViewModel(phone.services.backups, keys::read, Dispatchers.Unconfined) }
    private val state get() = model.state.value
    private val rows get() = keys.state.value
    private val document = TestDocuments.uri("meals-2026-12-16.shkbackup")
    private val others = mutableListOf<MealsPhone>()

    @Before
    fun aFilePickerWithAFolder() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun closeTheDatabases() {
        TestDocuments.onOpen = {}
        others.forEach { it.close() }
        phone.close()
    }

    /** Waits until the state shows a step that [ends]. */
    private fun waitFor(ends: (BackupStep?) -> Boolean) {
        model.state.await { ends(it.step) }
    }

    /** Waits until no progress dialog shows any more: the work has ended. */
    private fun waitForTheEnd() = waitFor { it !is BackupStep.Working }

    private fun write(to: Uri?) {
        model.write(to)
        waitForTheEnd()
    }

    private fun look(from: Uri?) {
        model.look(from)
        waitForTheEnd()
    }

    private fun restore() {
        model.restore()
        waitForTheEnd()
    }

    private fun giveKeys(): RecoveryKey = phone.giveKeys()

    private fun keyFile(name: String) = File(phone.keysFolder, name)

    /** Keeps only the first four bytes of [file], as a write that was cut short would. */
    private fun cutShort(file: File) = file.writeBytes(file.readBytes().copyOf(4))

    /** A phone of another copy of Meals, with the same recovery key as this one, unless it is given others. */
    private fun anotherPhone(sameKey: RecoveryKey? = null): MealsPhone =
        MealsPhone(temporary.newFolder(), phone.clock).also { other ->
            others += other
            other.giveKeys(sameKey ?: other.keys.crypto.setup.createRecoveryKey())
        }

    /** Two meals with three photos, and a meal that is deleted: two meals and three photos count. */
    private fun twoMealsWithThreePhotos() {
        phone.meal("Khachapuri", jpeg(), jpeg(320, 240), note = "With an egg")
        phone.meal("Soup", jpeg(200, 100))
        val gone = phone.meal("Cake")
        runBlocking { phone.repository.wipe(checkNotNull(phone.repository.deleteMeal(gone))) }
    }

    // The rows of Settings.

    @Test
    fun beforeTheFirstReadNothingIsShown() {
        assertNull(rows)
        assertEquals(BackupScreen(), state)
    }

    @Test
    fun theRowsSayWhereTheRecoveryKeyStandsAndWhetherTheAppLockIsOn() {
        keys.refresh()
        keys.state.await { it != null }
        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.NOT_SET_UP, appLock = AppLockLine.OFF), rows)

        val key = giveKeys()
        keys.refresh()
        keys.state.await { it?.recoveryKey == RecoveryKeyLine.SET_UP }
        crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()
        keys.refresh()
        keys.state.await { it?.appLock == AppLockLine.ON }

        assertTrue(keyFile("record").delete())
        keys.refresh()
        keys.state.await { it?.recoveryKey == RecoveryKeyLine.UNFINISHED }
    }

    /** Broken storage: Android cannot even say whether the key file `record` is there. The row opens the screen that says what is wrong. */
    @Test
    fun aRecoveryKeyThatNobodyCanLookAtHidesNothingAndKeepsWhatItsRowShowed() {
        val key = giveKeys()
        val record = keyFile("record")
        val whole = record.readBytes()
        fun hideRecord() {
            assertTrue(record.delete())
            // Linux refuses each look at a link to itself with an error of its own, never with "not found".
            Files.createSymbolicLink(record.toPath(), record.toPath())
        }
        hideRecord()
        keys.refresh()
        keys.state.await { it != null }
        assertEquals("Nobody can tell how it stands", KeysNow(recoveryKey = RecoveryKeyLine.NOT_READ, appLock = AppLockLine.OFF), rows)

        Files.delete(record.toPath())
        record.writeBytes(whole)
        crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()
        keys.refresh()
        keys.state.await { it?.appLock == AppLockLine.ON }
        assertEquals(RecoveryKeyLine.SET_UP, rows?.recoveryKey)

        crypto.appLock.turnOff()
        hideRecord()
        keys.refresh()
        keys.state.await { it?.appLock == AppLockLine.OFF }
        assertEquals("Its row keeps what it showed", RecoveryKeyLine.SET_UP, rows?.recoveryKey)
    }

    /** Storage can fail a read of the key file `record`. While Android says that the file is there, Meals has its keys. */
    @Test
    fun aRecoveryKeyThatCannotBeReadIsStillSetUp() {
        giveKeys()
        phone.keys.keysetReadFails = { file -> file == "record" }
        keys.refresh()
        keys.state.await { it != null }
        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.SET_UP, appLock = AppLockLine.OFF), rows)
    }

    @Test
    fun whileNobodyCanTellWhetherTheAppLockIsOnItSaysNeedsRepair() {
        val key = giveKeys()
        crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()
        keys.refresh()
        keys.state.await { it?.appLock == AppLockLine.ON }

        // Android can no longer read the first bytes of the file that says whether the app lock is on.
        cutShort(keyFile("file-key"))
        keys.refresh()
        keys.state.await { it?.appLock == AppLockLine.NEEDS_REPAIR }

        assertEquals(AppLockLine.NEEDS_REPAIR, rows?.appLock)
        assertEquals("the recovery key stands", RecoveryKeyLine.SET_UP, rows?.recoveryKey)
    }

    @Test
    fun onAPhoneWithoutAScreenLockAnAppLockThatCannotBeReadSaysOff() {
        giveKeys()
        cutShort(keyFile("file-key"))
        phone.keys.screenLock = false
        keys.refresh()
        keys.state.await { it != null }

        // Without a screen lock the app lock cannot be on, and the gate does not count it as on either.
        assertEquals(AppLockLine.OFF, rows?.appLock)
    }

    @Test
    fun afterAResetTheAppLockSaysOff() {
        val key = giveKeys()
        crypto.appLock.beginTurnOn(checkNotNull(crypto.setup.checkAllWords(key))).finish()
        keys.refresh()
        keys.state.await { it?.appLock == AppLockLine.ON }

        // The app is locked, and the user removes the phone's screen lock: Android deletes the key of the app lock.
        crypto.appLock.lock()
        phone.keys.screenLock = false
        keys.refresh()
        keys.state.await { it?.appLock == AppLockLine.OFF }

        assertEquals(AppLockState.RESET, crypto.appLock.state())
        assertEquals("as the notice of core/security says: the app lock is off", AppLockLine.OFF, rows?.appLock)
    }

    // Going on, once the recovery key is there.

    @Test
    fun aBackupGoesOnToTheCreateDocumentScreenAndASecondRequestBeforeItIsIgnored() {
        giveKeys()

        model.goOn(RecoveryKeyNeed.BACKUP)
        model.goOn(RecoveryKeyNeed.APP_LOCK)
        model.state.await { it.open != null }

        assertEquals(BackupOpen.NewDocument("meals-2026-12-16.shkbackup"), state.open)
        model.opened()
        model.goOn(RecoveryKeyNeed.RESTORE)
        model.state.await { it.open != null }
        assertEquals(BackupOpen.Document, state.open)
        model.opened()
        model.goOn(RecoveryKeyNeed.APP_LOCK)
        model.state.await { it.open != null }
        assertEquals(BackupOpen.AppLock, state.open)
    }

    @Test
    fun thePhotoKeysMoveToTheRecoveryKeyBeforeItGoesOn() {
        val lunch = phone.meal("Lunch", jpeg())
        val photo = phone.photosOf(lunch).single()
        giveKeys()
        assertTrue(crypto.setup.fileKeyMoveIsPending())

        model.goOn(RecoveryKeyNeed.BACKUP)
        model.state.await { it.open != null }

        assertFalse("the move is done", crypto.setup.fileKeyMoveIsPending())
        val moved = phone.photos().single()
        assertTrue(crypto.files.isSealedByCurrentKey(moved.wrappedKey))
        assertEquals("the record keeps its time", photo.record, moved.record)
        assertEquals(FileState.READY, phone.stateOf(moved))
    }

    // Making a backup.

    @Test
    fun aBackupIsWrittenThenCheckedAndSaysHowManyMealsAndPhotosItHolds() {
        giveKeys()
        twoMealsWithThreePhotos()
        val opened = CopyOnWriteArrayList<Pair<String, BackupStep?>>()
        TestDocuments.onOpen = { mode -> opened += mode to state.step }

        write(document)

        assertEquals(listOf("wt", "r"), opened.map { it.first })
        assertTrue("written while \"Writing the backup\" shows", opened[0].second is BackupStep.Writing)
        assertTrue("read again while \"Checking the backup\" shows", opened[1].second is BackupStep.Checking)
        assertEquals(BackupStep.Written(count = 2, files = 3, leftOut = 0), state.step)
        model.close()
        assertNull(state.step)
    }

    @Test
    fun aBackupSaysHowManyPhotosItLeftOut() {
        giveKeys()
        val lunch = phone.meal("Lunch", jpeg(), jpeg(320, 240))
        phone.store.stream(phone.photosOf(lunch).first().record.id).delete()

        write(document)

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 1), state.step)
    }

    @Test
    fun withoutKeysNoBackupIsMade() {
        write(document)

        assertEquals(BackupStep.NoKeys, state.step)
    }

    @Test
    fun aWipeThatFailsStopsTheBackupBeforeItIsWritten() {
        giveKeys()
        val lunch = phone.meal("Lunch", note = "An egg")
        runBlocking { phone.repository.deleteMeal(lunch) }
        phone.database.refuseWritesTo("meal")
        TestDocuments.onOpen = { error("no document is opened") }

        write(document)

        assertEquals(BackupStep.NotWiped, state.step)
        model.close()
        phone.database.acceptWritesTo("meal")
        TestDocuments.onOpen = {}
        write(document)
        assertEquals(BackupStep.Written(count = 0, files = 0, leftOut = 0), state.step)
    }

    @Test
    fun aCaptureFileThatCannotBeRemovedStopsTheBackup() {
        giveKeys()
        phone.meal("Lunch")
        // A folder that holds something stands in for a capture file that cannot be deleted.
        val left = File(phone.services.camera.folder, "left.jpg")
        val inTheWay = File(left, "kept")
        assertTrue(left.mkdirs() && inTheWay.createNewFile())
        TestDocuments.onOpen = { error("no document is opened") }

        write(document)

        assertEquals(BackupStep.NotWiped, state.step)
        model.close()
        assertTrue(inTheWay.delete())
        TestDocuments.onOpen = {}
        write(document)
        assertEquals(BackupStep.Written(count = 1, files = 0, leftOut = 0), state.step)
        assertFalse(left.exists())
    }

    @Test
    fun aDeletedMealWhoseUndoIsStillOpenStopsTheBackup() {
        giveKeys()
        val lunch = phone.meal("Lunch", note = "An egg")
        val snackbars = phone.services.snackbars
        runBlocking { snackbars.offer(snackbars.leaveCount()) { phone.repository.deleteMeal(lunch)?.let(MealsMessage::MealDeleted) } }
        TestDocuments.onOpen = { error("no document is opened") }

        write(document)

        assertEquals(BackupStep.NotWiped, state.step)
    }

    @Test
    fun aBackupLetsThePhotoKeysMoveFirstSoItHoldsEveryPhoto() {
        val lunch = phone.meal("Lunch", jpeg())
        // The app got its keys from a recovery key, and nothing has read them since.
        giveKeys()
        assertTrue(crypto.setup.fileKeyMoveIsPending())

        write(document)

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), state.step)
        assertFalse("the move is done", crypto.setup.fileKeyMoveIsPending())
        assertTrue(crypto.files.isSealedByCurrentKey(phone.photosOf(lunch).single().wrappedKey))
    }

    @Test
    fun aPhotoKeyThatCannotMoveStopsTheBackupWithItsOwnWords() {
        val lunch = phone.meal("Lunch", jpeg())
        val photo = phone.photosOf(lunch).single()
        // The wrapped key is damaged after its first bytes: it can no longer be sealed again.
        phone.damageKey(photo.record.id, photo.wrappedKey.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        giveKeys()

        write(document)

        assertEquals(BackupStep.FilesStillMoving, state.step)
        assertTrue(crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aPhotoWhoseKeyWasGivenUpStopsTheBackupUntilItIsRemoved() {
        val lunch = phone.meal("Lunch", jpeg())
        val photo = phone.photosOf(lunch).single()
        // The key of the photos is damaged before there is a recovery key: the user gives it up, and adds a photo after that.
        // Meals is not running then: a key that is still in memory would be stored again.
        crypto.appLock.lock()
        cutShort(keyFile("file-key"))
        crypto.setup.giveUpDamagedFileKeys()
        phone.meal("Soup", jpeg())
        giveKeys()

        write(document)

        assertEquals("the dialog names photos that can no longer be opened", BackupStep.FilesStillMoving, state.step)
        assertEquals("and the photo says so", FileState.NO_LONGER_OPENS, phone.stateOf(photo))
        model.close()
        runBlocking { phone.repository.saveMeal(lunch, MealChanges(removedPhotoIds = setOf(photo.record.id)), phone.services.snackbars) }
        write(document)
        assertEquals(BackupStep.Written(count = 2, files = 1, leftOut = 0), state.step)
    }

    @Test
    fun aPlaceThatCannotBeWrittenSaysTheBackupCouldNotBeWritten() {
        giveKeys()
        TestDocuments.onOpen = { mode -> if (mode != "r") throw FileNotFoundException("This place cannot be written now") }

        write(document)

        assertEquals(BackupStep.NotWritten, state.step)
    }

    @Test
    fun aBackupThatCannotBeReadAgainIsWrittenButNotChecked() {
        giveKeys()
        val lunch = phone.meal("Lunch", jpeg())
        phone.store.stream(phone.photosOf(lunch).single().record.id).delete()
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("Not yet") }

        write(document)

        assertEquals(BackupStep.WrittenNotChecked(leftOut = 1), state.step)
    }

    @Test
    fun aBackupWhosePhoneLocksBeforeTheCheckIsWrittenButNotChecked() {
        giveKeys()
        twoMealsWithThreePhotos()
        TestDocuments.onOpen = { mode -> if (mode == "r") phone.keys.phoneLocked = true }

        write(document)

        assertEquals("nothing is known against the file", BackupStep.WrittenNotChecked(leftOut = 0), state.step)
        model.close()
        TestDocuments.onOpen = {}
        phone.keys.phoneLocked = false
        look(document)
        assertTrue("it is a whole backup", state.step is BackupStep.Question)
    }

    @Test
    fun aBackupOfARecordMealsCannotRestoreIsNamedAtOnce() {
        giveKeys()
        phone.meal("Kept")
        // A stored meal whose count of photo changes is outside its limits: the backup takes it as it is.
        runBlocking { phone.database.useWriterConnection { it.executeSQL("UPDATE ${MealEntity.TABLE} SET photoChanges = -1") } }

        write(document)

        assertEquals("Meals' own checks refuse the backup it just wrote", BackupStep.WrittenNotUsable, state.step)
    }

    // Restoring a backup.

    @Test
    fun aRestoreAsksFirstWithWhatTheBackupHoldsAndCancelChangesNothing() {
        giveKeys()
        twoMealsWithThreePhotos()
        write(document)
        model.close()

        look(document)

        val question = state.step as BackupStep.Question
        assertEquals(LocalDateTime.of(2026, 12, 16, 13, 5), question.madeAt.withSecond(0).withNano(0))
        assertEquals(2L, question.count)
        assertEquals(3L, question.backup.files)
        model.close()
        assertNull(state.step)
        model.restore()
        assertNull("Restore after Cancel does nothing", state.step)
    }

    @Test
    fun theQuestionSaysWhenTheBackupWasMadeInThePhonesTimeZoneNow() {
        giveKeys()
        phone.meal("Lunch")
        write(document)
        model.close()
        zone = ZoneId.of("Asia/Tbilisi")

        look(document)

        val question = state.step as BackupStep.Question
        assertEquals("13:05 in UTC is 17:05 in Tbilisi", LocalDateTime.of(2026, 12, 16, 17, 5), question.madeAt.withSecond(0).withNano(0))
    }

    @Test
    fun aBackupOfAnotherCopyOfMealsIsRestoredWithItsPhotos() {
        val key = giveKeys()
        val other = anotherPhone(key)
        val lunch = other.meal("Khachapuri", jpeg(), note = "With an egg")
        assertEquals(BackupStep.Written(1, 1, 0), runBlocking { other.services.backups.write(document) {} })

        look(document)
        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals("With an egg", phone.meals().single().note)
        assertEquals(FileState.READY, phone.stateOf(phone.photosOf(lunch).single()))
        assertArrayEquals(other.read(other.photosOf(lunch).single()), phone.read(phone.photosOf(lunch).single()))
    }

    /** The times of a record are held to what a backup can hold, so no backup is made that a restore refuses. */
    @Test
    fun aMealSavedWithAClockFarOffComesBackFromItsBackup() {
        val key = giveKeys()
        val other = anotherPhone(key)
        val names = listOf(1960, 2101, 12_000).map { year ->
            other.clock.setTo(THE_TIME.withYear(year))
            "Soup of $year".also { other.meal(it, jpeg()) }
        }
        assertEquals(BackupStep.Written(3, 3, 0), runBlocking { other.services.backups.write(document) {} })
        phone.clock.setTo(THE_TIME)

        look(document)
        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals(names, phone.meals().map { it.name }.sortedBy { names.indexOf(it) })
        phone.meals().forEach { meal -> assertEquals(meal.name, FileState.READY, phone.stateOf(phone.photosOf(meal.record.id).single())) }
    }

    @Test
    fun aRestoreThatTheDatabaseRefusesChangesNothingAndSaysThereIsNoRoom() {
        val key = giveKeys()
        val other = anotherPhone(key)
        other.meal("Khachapuri", note = "With an egg")
        runBlocking { other.services.backups.write(document) {} }
        // As on a full disk: every insert into the table of meals fails.
        phone.database.refuseWritesTo("meal")

        look(document)
        restore()

        assertEquals(BackupStep.NoRoom, state.step)
        assertEquals(emptyList<String>(), phone.meals().map { it.name })
    }

    @Test
    fun aBackupMadeWithOtherWordsNamesTheKeyItNeeds() {
        giveKeys()
        val other = anotherPhone()
        runBlocking { other.services.backups.write(document) {} }

        look(document)

        val refused = state.step as BackupStep.Refused
        assertEquals(BackupAnswer.OtherRecoveryKey(other.keys.crypto.backups.keyId()), refused.answer)
    }

    @Test
    fun aFileThatIsNoBackupAndAFileThatCannotBeReadChangeNothing() {
        giveKeys()
        TestDocuments.file("holiday.jpg").writeBytes(ByteArray(3_000) { it.toByte() })

        look(TestDocuments.uri("holiday.jpg"))
        assertEquals(BackupStep.Refused(BackupAnswer.NotABackup), state.step)
        model.close()

        TestDocuments.onOpen = { throw FileNotFoundException("The storage app stopped") }
        look(TestDocuments.uri("holiday.jpg"))
        assertEquals(BackupStep.NotRead, state.step)
    }

    @Test
    fun aBackupWithSomethingMealsCannotReadChangesNothing() {
        giveKeys()
        val kept = phone.meal("Kept")
        writeBackup(phone.keys.crypto, MealsServices.APP_NAME, handMade(listOf(BackupRecord("meal", fieldsOf(kept, later = 99), ByteArray(3)))), phone.clock, document)

        look(document)

        assertEquals("the check finds it, before the question", BackupStep.Unreadable, state.step)
        assertEquals("Kept", phone.meals().single().name)
    }

    @Test
    fun aDialogWithNoButtonCannotBeClosed() {
        giveKeys()
        val release = CountDownLatch(1)
        TestDocuments.onOpen = { release.await() }

        model.write(document)
        waitFor { it is BackupStep.Writing }
        model.close()

        assertTrue(state.step is BackupStep.Writing)
        release.countDown()
        waitForTheEnd()
        assertTrue(state.step is BackupStep.Written)
    }

    @Test
    fun aBackupStartsWithTheLookThroughThePhotosWhichWaitsWhileMealsIsAway() {
        giveKeys()
        phone.meal("Khachapuri", jpeg())
        phone.services.onScreen(false)

        model.write(document)

        assertTrue("from the first moment", state.step is BackupStep.CheckingFiles)
        waitFor { it == BackupStep.CheckingFiles(0) }
        model.close()
        assertEquals("a dialog with no button cannot be closed", BackupStep.CheckingFiles(0), state.step)
        assertFalse("the document was not opened", TestDocuments.file(checkNotNull(document.lastPathSegment)).exists())
        phone.services.onScreen(true)
        waitForTheEnd()
        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), state.step)
    }
}
