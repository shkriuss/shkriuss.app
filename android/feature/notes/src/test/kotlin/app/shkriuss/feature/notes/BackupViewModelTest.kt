package app.shkriuss.feature.notes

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
import app.shkriuss.core.security.AppLockLine
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.notes.data.NoteEntity
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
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

/**
 * Backup and restore as Settings drives them (docs/apps/notes/spec.md,
 * "As in Water and Tasks" and "Backup contents"), with real keys on the
 * stand-in for the Keystore and the documents of a test file picker:
 * what the rows show about the keys, a backup that is written and then
 * checked, what stops a backup before it is written, the question before
 * a restore, the answers, and the move of the file keys.
 *
 * The work runs on threads of its own, so [write], [look] and [restore]
 * wait until the dialog that ends the step shows. The phone's clock is at
 * Tuesday 24 November 2026, 09:30 UTC, as in the spec's examples, and the
 * phone is in [zone].
 */
@RunWith(RobolectricTestRunner::class)
class BackupViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private var zone: ZoneId = ZoneOffset.UTC
    private val phone by lazy { NotesPhone(temporary.newFolder(), zone = { zone }) }
    private val crypto get() = phone.keys.crypto
    private val keys by lazy { KeysViewModel(phone.services.keys, Dispatchers.Unconfined) }
    private val model by lazy { BackupViewModel(phone.services.backups, keys::read, Dispatchers.Unconfined) }
    private val state get() = model.state.value
    private val rows get() = keys.state.value
    private val document = TestDocuments.uri("notes-2026-11-24.shkbackup")
    private val others = mutableListOf<NotesPhone>()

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

    /** A phone of another copy of Notes, with the same recovery key as this one, unless it is given others. */
    private fun anotherPhone(sameKey: RecoveryKey? = null): NotesPhone =
        NotesPhone(temporary.newFolder(), phone.clock).also { other ->
            others += other
            other.giveKeys(sameKey ?: other.keys.crypto.setup.createRecoveryKey())
        }

    /** Two notes with three files, and a note that is deleted: two notes and three files count. */
    private fun twoNotesWithThreeFiles() {
        val trip = phone.note("Trip", "- [ ] Passport")
        phone.add(trip, picked("ticket.jpg", 2_400), picked("map.pdf", 5_000))
        val shop = phone.note("Shopping")
        phone.add(shop, picked("list.txt", 30, type = "text/plain"))
        val gone = phone.note("Old")
        runBlocking { phone.repository.wipe(checkNotNull(phone.repository.deleteNote(gone))) }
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
    fun whileTheKeyOfTheFilesCannotBeReadItSaysNeedsRepairAlsoBeforeTheRecoveryKey() {
        // The key of this file was made at random. The app lock, once it is on, is a part of the same key file.
        phone.add(phone.note("Trip"), picked("ticket.jpg", 2_400))
        // Storage fails each read of it for a moment.
        phone.keys.keysetReadFails = { name -> name == "file-key" }

        // The first read since Notes started: with no answer, Settings would show no Backup, no Sync and no Security.
        keys.refresh()
        keys.state.await { it != null }

        assertEquals(KeysNow(recoveryKey = RecoveryKeyLine.NOT_SET_UP, appLock = AppLockLine.NEEDS_REPAIR), rows)
    }

    @Test
    fun aRecoveryKeyThatNobodyCanLookAtSaysSoAndNeverTakesBackWhatItsRowSaid() = runBlocking {
        keys.read()
        val before = checkNotNull(rows)

        // For a moment, Android cannot say whether Notes has its recovery key: the file leads to itself.
        assertTrue(phone.keysFolder.mkdirs())
        val record = keyFile("record").toPath()
        Files.createSymbolicLink(record, record)
        assertEquals("in Settings opened now", KeysNow(recoveryKey = RecoveryKeyLine.NOT_READ, appLock = AppLockLine.OFF), phone.services.keys.now())
        keys.read()

        assertEquals("a row that showed more keeps it", before, rows)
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

        assertEquals(BackupOpen.NewDocument("notes-2026-11-24.shkbackup"), state.open)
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
    fun theFileKeysMoveToTheRecoveryKeyBeforeItGoesOn() {
        val trip = phone.note("Trip")
        val ticket = phone.add(trip, picked("ticket.jpg", 2_400)).single()
        giveKeys()
        assertTrue(crypto.setup.fileKeyMoveIsPending())

        model.goOn(RecoveryKeyNeed.BACKUP)
        model.state.await { it.open != null }

        assertFalse("the move is done", crypto.setup.fileKeyMoveIsPending())
        val moved = phone.files().single()
        assertTrue(crypto.files.isSealedByCurrentKey(moved.wrappedKey))
        assertEquals("the record keeps its time", ticket.record, moved.record)
        assertEquals(FileState.READY, phone.stateOf(moved))
    }

    // Making a backup.

    @Test
    fun aBackupIsWrittenThenCheckedAndSaysHowManyNotesAndFilesItHolds() {
        giveKeys()
        twoNotesWithThreeFiles()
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
    fun aBackupSaysHowManyFilesItLeftOut() {
        giveKeys()
        val trip = phone.note("Trip")
        val (ticket, _) = phone.add(trip, picked("ticket.jpg", 2_400), picked("map.pdf", 5_000))
        phone.store.stream(ticket.record.id).delete()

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
        val trip = phone.note("Trip", "Passport")
        runBlocking { phone.repository.deleteNote(trip) }
        phone.database.refuseWritesTo("note")
        TestDocuments.onOpen = { error("no document is opened") }

        write(document)

        assertEquals(BackupStep.NotWiped, state.step)
        model.close()
        phone.database.acceptWritesTo("note")
        TestDocuments.onOpen = {}
        write(document)
        assertEquals(BackupStep.Written(count = 0, files = 0, leftOut = 0), state.step)
    }

    @Test
    fun aDeletedNoteWhoseUndoIsStillOpenStopsTheBackup() {
        giveKeys()
        val trip = phone.note("Trip", "Passport")
        val snackbars = phone.services.snackbars
        runBlocking { snackbars.offer(snackbars.leaveCount()) { NotesMessage.NoteDeleted(checkNotNull(phone.repository.deleteNote(trip))) } }
        TestDocuments.onOpen = { error("no document is opened") }

        write(document)

        assertEquals(BackupStep.NotWiped, state.step)
    }

    @Test
    fun aBackupLetsTheFileKeysMoveFirstSoItHoldsEveryFile() {
        val trip = phone.note("Trip")
        phone.add(trip, picked("ticket.jpg", 2_400))
        // The app got its keys from a recovery key, and nothing has read them since.
        giveKeys()
        assertTrue(crypto.setup.fileKeyMoveIsPending())

        write(document)

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), state.step)
        assertFalse("the move is done", crypto.setup.fileKeyMoveIsPending())
        assertTrue(crypto.files.isSealedByCurrentKey(phone.files().single().wrappedKey))
    }

    @Test
    fun aFileKeyThatCannotMoveStopsTheBackupWithItsOwnWords() {
        val trip = phone.note("Trip")
        val ticket = phone.add(trip, picked("ticket.jpg", 2_400)).single()
        // The wrapped key is damaged after its first bytes: it can no longer be sealed again.
        phone.damageKey(ticket.record.id, ticket.wrappedKey.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        giveKeys()

        write(document)

        assertEquals(BackupStep.FilesStillMoving, state.step)
        assertTrue(crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aPlaceThatCannotBeWrittenSaysTheBackupCouldNotBeWritten() {
        giveKeys()
        TestDocuments.onOpen = { mode -> if (mode != "r") throw FileNotFoundException("This place cannot be written now") }

        write(document)

        assertEquals(BackupStep.NotWritten, state.step)
    }

    @Test
    fun aFileThatCannotBeReadAgainIsWrittenButNotChecked() {
        giveKeys()
        val trip = phone.note("Trip")
        val ticket = phone.add(trip, picked("ticket.jpg", 2_400)).single()
        phone.store.stream(ticket.record.id).delete()
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("Not yet") }

        write(document)

        assertEquals(BackupStep.WrittenNotChecked(leftOut = 1), state.step)
    }

    @Test
    fun aBackupWhosePhoneLocksBeforeTheCheckIsWrittenButNotChecked() {
        giveKeys()
        phone.add(phone.note("Trip"), picked("ticket.jpg", 2_400))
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
    fun aBackupOfARecordNotesCannotRestoreIsNamedAtOnce() {
        giveKeys()
        phone.note("Kept")
        // A stored note whose count of file changes is outside its limits. The sweep before the backup repairs only times,
        // so the backup takes it as it is.
        runBlocking { phone.database.useWriterConnection { it.executeSQL("UPDATE ${NoteEntity.TABLE} SET fileChanges = -1") } }

        write(document)

        assertEquals("Notes' own checks refuse the backup it just wrote", BackupStep.WrittenNotUsable, state.step)
    }

    // Restoring a backup.

    @Test
    fun aRestoreAsksFirstWithWhatTheBackupHoldsAndCancelChangesNothing() {
        giveKeys()
        twoNotesWithThreeFiles()
        write(document)
        model.close()

        look(document)

        val question = state.step as BackupStep.Question
        assertEquals(LocalDateTime.of(2026, 11, 24, 9, 30), question.madeAt.withSecond(0).withNano(0))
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
        phone.note("Trip")
        write(document)
        model.close()
        zone = ZoneId.of("Asia/Tbilisi")

        look(document)

        val question = state.step as BackupStep.Question
        assertEquals("09:30 in UTC is 13:30 in Tbilisi", LocalDateTime.of(2026, 11, 24, 13, 30), question.madeAt.withSecond(0).withNano(0))
    }

    @Test
    fun aBackupOfAnotherCopyOfNotesIsRestoredWithItsFiles() {
        val key = giveKeys()
        val other = anotherPhone(key)
        val trip = other.note("Trip", "Passport")
        val ticket = other.add(trip, picked("ticket.jpg", 2_400)).single()
        assertEquals(BackupStep.Written(1, 1, 0), runBlocking { other.services.backups.write(document) {} })

        look(document)
        restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals("Passport", phone.notes().single().body)
        assertEquals(FileState.READY, phone.stateOf(phone.filesOf(trip).single()))
        assertTrue(phone.read(phone.filesOf(trip).single()).contentEquals(other.read(ticket)))
    }

    @Test
    fun aRestoreThatTheDatabaseRefusesChangesNothingAndSaysThereIsNoRoom() {
        val key = giveKeys()
        val other = anotherPhone(key)
        other.note("Trip", "Passport")
        runBlocking { other.services.backups.write(document) {} }
        // As on a full disk: every insert into the table of notes fails.
        phone.database.refuseWritesTo("note")

        look(document)
        restore()

        assertEquals(BackupStep.NoRoom, state.step)
        assertEquals(emptyList<String>(), phone.notes().map { it.title })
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
    fun aBackupWithSomethingNotesCannotReadChangesNothing() {
        giveKeys()
        val kept = phone.note("Kept")
        writeBackup(phone.keys.crypto, NotesServices.APP_NAME, handMade(listOf(BackupRecord("note", fieldsOf(kept, later = 99), ByteArray(3)))), phone.clock, document)

        look(document)

        assertEquals("the check finds it, before the question", BackupStep.Unreadable, state.step)
        assertEquals("Kept", phone.notes().single().title)
    }

    @Test
    fun aDialogWithNoButtonCannotBeClosed() {
        giveKeys()
        val release = java.util.concurrent.CountDownLatch(1)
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
    fun aBackupStartsWithTheLookThroughTheFilesWhichWaitsWhileNotesIsAway() {
        giveKeys()
        phone.add(phone.note("Trip"), picked("ticket.jpg", 2_400))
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
