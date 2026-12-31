package app.shkriuss.feature.notes

import android.net.Uri
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.testing.FaultyStorage.Companion.ALWAYS
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.notes.data.AttachmentEntity
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Files whose stream is damaged or cannot be read, in a backup and in a
 * restore (docs/apps/notes/spec.md, "Writing", points 2 and 4, and "After
 * a restore", point 1): the look through every file before a backup, what
 * it leaves out, and what a restore replaces. A fault that passes must
 * never cost a good file, so most of these tests are about that.
 */
@RunWith(RobolectricTestRunner::class)
class FilesLookTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock(THE_TIME)
    private val phones = mutableListOf<NotesPhone>()
    private val document = TestDocuments.uri(DOCUMENT_NAME)
    private val older = TestDocuments.uri("older.shkbackup")

    /** The gate of the app lock of the phones of a test. */
    private val gateOpen = MutableStateFlow(true)

    @Before
    fun aFilePickerWithAFolder() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun closeTheDatabases() {
        TestDocuments.onOpen = {}
        phones.forEach { it.close() }
    }

    /** The recovery key of every phone of a test. */
    private var recoveryKey: RecoveryKey? = null

    /** A phone with the recovery key of the test. */
    private fun phone(): NotesPhone = NotesPhone(temporary.newFolder(), clock, gateOpen = gateOpen).also { phone ->
        phones += phone
        recoveryKey = recoveryKey?.let(phone::giveKeys) ?: phone.giveKeys()
    }

    /** A phone with the note "Trip", and the three files of that note. */
    private fun phoneWithThreeFiles(): Pair<NotesPhone, List<AttachmentEntity>> {
        val phone = phone()
        return phone to phone.add(phone.note("Trip"), picked("ticket.jpg", 2_400), picked("map.pdf", 5_000), picked("photo.jpg", 700))
    }

    private fun backUp(phone: NotesPhone, to: Uri = document, show: (BackupStep) -> Unit = {}): BackupStep =
        runBlocking { phone.services.backups.write(to, show) }

    private fun restore(phone: NotesPhone, from: Uri = document): BackupStep = runBlocking {
        when (val question = phone.services.backups.look(from) {}) {
            is BackupStep.Question -> phone.services.backups.restore(from, question) {}
            else -> question
        }
    }

    /** Changes one byte in the middle of the stored stream of [file]: its length stays right. */
    private fun damage(phone: NotesPhone, file: AttachmentEntity) = RandomAccessFile(phone.store.stream(file.record.id), "rw").use {
        it.seek(it.length() / 2)
        val byte = it.read()
        it.seek(it.length() / 2)
        it.write(byte xor 1)
    }

    /** The bytes of the document at [uri]. */
    private fun bytesOf(uri: Uri): ByteArray = TestDocuments.file(checkNotNull(uri.lastPathSegment)).readBytes()

    // What a backup leaves out.

    @Test
    fun aFileThatCannotBeReadIsLeftOutAndTheRestIsBackedUp() {
        val (phone, files) = phoneWithThreeFiles()
        val (ticket, map, photo) = files
        phone.storage.failing[map.record.id] = ALWAYS

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        val second = phone()
        assertEquals(BackupStep.Restored, restore(second))
        val restored = second.files().associateBy { it.record.id }
        assertEquals("its record is in the backup", FileState.NOT_ON_PHONE, second.stateOf(restored.getValue(map.record.id)))
        for (file in listOf(ticket, photo)) {
            assertArrayEquals(phone.read(file), second.read(restored.getValue(file.record.id)))
        }
        assertEquals("a read that failed is no damage", FileState.READY, phone.stateOf(map))
    }

    @Test
    fun aDamagedFileThatNobodyOpenedIsLeftOutAndSaysSo() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        damage(phone, map)
        assertEquals("nobody opened it yet", FileState.READY, phone.stateOf(map))

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        assertEquals(FileState.DAMAGED, phone.stateOf(map))
        val second = phone()
        assertEquals(BackupStep.Restored, restore(second))
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(second.files().single { it.record.id == map.record.id }))
    }

    @Test
    fun anOlderBackupInTheDocumentIsWholeUntilEveryFileWasReadToItsEnd() {
        val (phone, files) = phoneWithThreeFiles()
        backUp(phone)
        val before = bytesOf(document)
        phone.storage.failing[files[1].record.id] = ALWAYS
        phone.storage.opened.clear()
        phone.storage.onRead = { assertArrayEquals(before, bytesOf(document)) }
        var readBefore = emptySet<String>()
        TestDocuments.onOpen = { mode ->
            if (mode == "wt") {
                readBefore = phone.storage.opened.toSet()
                phone.storage.onRead = {}
            }
        }

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        assertEquals(files.map { it.record.id }.toSet(), readBefore)
    }

    /** The look does not read a stream of a wrong length, and a backup breaks off at one. By then the document is open. */
    @Test
    fun aCutFileThatCannotBeLookedAtWhileTheBackupIsWrittenIsLeftOut() {
        val (phone, files) = phoneWithThreeFiles()
        val cut = phone.store.stream(files[1].record.id)
        cut.writeBytes(cut.readBytes().copyOf(500))
        val away = File(temporary.newFolder(), "cut")
        TestDocuments.onOpen = { mode ->
            if (mode == "wt") {
                // A link to itself: every look at it fails, until the first file is read for the backup.
                assertTrue(cut.renameTo(away))
                Files.createSymbolicLink(cut.toPath(), cut.toPath())
                phone.storage.onRead = { if (away.exists()) assertTrue(cut.delete() && away.renameTo(cut)) }
            }
        }

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))
    }

    /** One look at the storage that fails says nothing against a file that the look found whole, at its first read or its second. */
    @Test
    fun aFileThatCannotBeLookedAtNowGoesInOnlyIfTheLookFoundItWhole() {
        val (phone, files) = phoneWithThreeFiles()
        val (whole, wholeAtItsSecondRead, cut) = files
        phone.storage.failing[wholeAtItsSecondRead.record.id] = 1
        phone.store.stream(cut.record.id).writeBytes(ByteArray(10))
        val look = phone.services.filesLook
        runBlocking { look.run { _, _ -> } }
        files.map { phone.store.stream(it.record.id).toPath() }.forEach { stream ->
            // A link to itself: every look at it fails.
            Files.delete(stream)
            Files.createSymbolicLink(stream, stream)
        }

        val goIn = files.associateWith { look.mayGoIntoABackup(it.record.id, it.size) }

        assertEquals(mapOf(whole to true, wholeAtItsSecondRead to true, cut to false), goIn)
    }

    // What a restore replaces.

    @Test
    fun aRestoreReplacesAFileThatWasFoundDamaged() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        val bytes = phone.read(map)
        backUp(phone, older)
        damage(phone, map)
        assertTrue(runCatching { phone.read(map) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(map))

        assertEquals(BackupStep.Restored, restore(phone, older))

        assertEquals(FileState.READY, phone.stateOf(map))
        assertArrayEquals(bytes, phone.read(map))
        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    // A fault that passes.

    @Test
    fun aReadThatFailsOnceLeavesNoFileOut() {
        val (phone, files) = phoneWithThreeFiles()
        files.forEach { phone.storage.failing[it.record.id] = 1 }

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    @Test
    fun damageThatOnlyOneReadMeetsLeavesNoFileOutAndMarksNone() {
        val (phone, files) = phoneWithThreeFiles()
        files.forEach { phone.storage.wrong[it.record.id] = 1 }

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        assertEquals(List(3) { FileState.READY }, files.map(phone::stateOf))
    }

    @Test
    fun aFileThatAReadOnceFoundDamagedButIsWholeGoesInAndIsReadyAgain() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        phone.storage.wrong[map.record.id] = 1
        assertTrue(runCatching { phone.read(map) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(map))

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        assertEquals(FileState.READY, phone.stateOf(map))
    }

    @Test
    fun whatOneBackupCouldNotReadIsInTheNextOneThatCan() {
        val (phone, files) = phoneWithThreeFiles()
        phone.storage.failing[files[1].record.id] = ALWAYS
        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        phone.storage.failing.clear()

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    @Test
    fun aFileWhoseStreamSyncReplacesDuringTheLookIsNotLeftOut() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        val whole = temporary.newFile().also { phone.store.stream(map.record.id).copyTo(it, overwrite = true) }
        phone.storage.failing[map.record.id] = ALWAYS
        var reads = 0
        phone.storage.onRead = { id ->
            // In the middle of the second read of the file, the last one of the look, sync moves in the stream it fetched.
            if (id == map.record.id && ++reads == 4) {
                phone.storage.failing.clear()
                runBlocking { phone.repository.moveFetchedStreamIn(id, whole) { true } }
            }
        }

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    /** The look waits for the unlock, and then reads what is there: a stream that cannot be read either would break off the backup. */
    @Test
    fun aStreamThatSyncMovedInWhileTheLookWaitedIsLeftOutToo() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        val fetched = temporary.newFile().also { phone.store.stream(map.record.id).copyTo(it, overwrite = true) }
        phone.storage.failing[map.record.id] = ALWAYS
        phone.storage.onRead = { id ->
            // Notes locks in the middle of the second read of the file, the last one of the look.
            if (id == map.record.id && gateOpen.value && phone.storage.opened.count { it == id } == 2) {
                gateOpen.value = false
                Thread.sleep(300)
            }
        }
        val ending = CompletableFuture.supplyAsync { backUp(phone) }

        eventually { !gateOpen.value && phone.storage.open.get() == 0 }
        runBlocking { phone.repository.moveFetchedStreamIn(map.record.id, fetched) { true } }
        gateOpen.value = true

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), ending.get(10, TimeUnit.SECONDS))
    }

    // What is not judged.

    @Test
    fun aFileWhoseKeyCannotBeUsedIsNotJudgedButLeftOutIfItCannotBeRead() {
        val (phone, files) = phoneWithThreeFiles()
        val (ticket, map, photo) = files
        for (file in listOf(ticket, map)) {
            phone.damageKey(file.record.id, file.wrappedKey.copyOf().also { it[60] = (it[60] + 1).toByte() })
        }
        assertEquals(FileState.DAMAGED, phone.stateOf(ticket))
        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        phone.storage.failing[map.record.id] = ALWAYS

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))
        assertEquals(FileState.READY, phone.stateOf(photo))
    }

    @Test
    fun withoutKeysNoFileIsRead() {
        val phone = NotesPhone(temporary.newFolder(), clock).also { phones += it }
        phone.add(phone.note("Trip"), picked("ticket.jpg", 2_400))

        assertEquals(BackupStep.NoKeys, backUp(phone))

        assertEquals(emptyList<String>(), phone.storage.opened)
        assertFalse(TestDocuments.file(DOCUMENT_NAME).exists())
    }

    @Test
    fun aLookWhoseDatabaseCannotBeReadWritesNothing() {
        val (phone, files) = phoneWithThreeFiles()
        backUp(phone)
        val before = bytesOf(document)
        phone.storage.onRead = { id -> if (id == files[0].record.id) phone.database.refuseReadsOf(AttachmentEntity.TABLE) }

        assertEquals(BackupStep.NotWritten, backUp(phone))

        assertArrayEquals("the older backup is whole", before, bytesOf(document))
    }

    // Locked, or away from the screen.

    @Test
    fun nothingIsReadOrOpenWhileNotesIsLockedAndTheLookGoesOnAfterTheUnlock() {
        val (phone, _) = phoneWithThreeFiles()
        backUp(phone)
        theLookWaits(phone, stop = { gateOpen.value = false }, goOn = { gateOpen.value = true })
    }

    @Test
    fun nothingIsReadOrOpenWhileNotesIsAwayAndTheLookGoesOnOnceItIsBack() {
        val (phone, _) = phoneWithThreeFiles()
        backUp(phone)
        theLookWaits(phone, stop = { phone.services.onScreen(false) }, goOn = { phone.services.onScreen(true) })
    }

    /** Ends the use of the file keys with [stop] in the middle of the second file, and lets it go on with [goOn]. */
    private fun theLookWaits(phone: NotesPhone, stop: () -> Unit, goOn: () -> Unit) {
        val before = bytesOf(document)
        val steps = CopyOnWriteArrayList<BackupStep>()
        phone.storage.opened.clear()
        val second = AtomicReference<String?>()
        phone.storage.onRead = { id ->
            // The second file that the look reads: stopped once, after its first bytes.
            if (phone.storage.opened.size == 2 && second.compareAndSet(null, id)) {
                stop()
                // The file is small: this read must not reach its end before the look learns of the stop.
                Thread.sleep(300)
            }
        }
        val ending = CompletableFuture.supplyAsync { backUp(phone) { steps += it } }

        eventually { second.get() != null && phone.storage.open.get() == 0 }
        val openedBefore = phone.storage.opened.toList()
        stays { phone.storage.open.get() == 0 && phone.storage.opened == openedBefore }
        assertFalse("it waits", ending.isDone)
        assertArrayEquals("the document was not opened", before, bytesOf(document))
        assertTrue(steps.all { it is BackupStep.CheckingFiles })
        goOn()

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), ending.get(10, TimeUnit.SECONDS))
        assertEquals("the file that was stopped is read again from its start", openedBefore.last(), phone.storage.opened[openedBefore.size])
    }

    @Test
    fun aBackupThatStartsWhileNotesIsLockedReadsNothingBeforeTheUnlock() {
        val (phone, _) = phoneWithThreeFiles()
        phone.storage.opened.clear()
        gateOpen.value = false
        val ending = CompletableFuture.supplyAsync { backUp(phone) }

        stays { phone.storage.opened.isEmpty() && !ending.isDone && !TestDocuments.file(DOCUMENT_NAME).exists() }
        gateOpen.value = true

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), ending.get(10, TimeUnit.SECONDS))
    }

    @Test
    fun aLockThatTakesTheKeysJustBeforeTheGateClosesLetsTheLookWait() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        damage(phone, map)
        phone.storage.opened.clear()
        var locked = false
        var closed = false
        phone.storage.onRead = { id ->
            // A lock takes the keys away first: from now on no key can be used. The gate closes a moment later, once: the test opens it again.
            if (!locked && id != map.record.id) {
                locked = true
                phone.keys.keystoreFails = true
                phone.keys.crypto.appLock.lock()
            } else if (locked && !closed) {
                closed = true
                gateOpen.value = false
            }
        }
        val ending = CompletableFuture.supplyAsync { backUp(phone) }

        eventually { !gateOpen.value }
        phone.keys.keystoreFails = false
        gateOpen.value = true

        assertEquals("the damaged file is judged after the unlock", BackupStep.Written(count = 1, files = 2, leftOut = 1), ending.get(10, TimeUnit.SECONDS))
    }

    /** A lock takes the keys away and then closes the gate. The unlock can come before the look hears of either. */
    @Test
    fun aLockAndAnUnlockThatTheLookIsNotToldOfLeaveNoFileUnjudged() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        damage(phone, map)
        phone.damageKey(map.record.id, map.wrappedKey.copyOf().also { it[60] = (it[60] + 1).toByte() })
        var asked = 0
        val usable = flow {
            when (asked++) {
                // The first file, and then the damaged one, whose key cannot be used now.
                0, 1 -> {
                    emit(true)
                    awaitCancellation()
                }
                2 -> emit(false)
                else -> {
                    phone.damageKey(map.record.id, map.wrappedKey)
                    emit(true)
                }
            }
        }
        val look = FilesLook(phone.repository, phone.services.reader, usable, Dispatchers.IO)

        runBlocking { withTimeout(10_000) { look.run { _, _ -> } } }

        assertTrue("it is read again with its key", look.isFoundDamaged(map.record.id))
    }

    // What the dialog shows.

    @Test
    fun theLookTellsHowFarItHasComeBeforeTheBackupIsWritten() {
        val phone = phone()
        phone.add(phone.note("Trip"), picked("map.pdf", 3 * 1_048_560), picked("ticket.jpg", 2_400))
        val steps = mutableListOf<BackupStep>()

        backUp(phone) { steps += it }

        val percents = steps.takeWhile { it is BackupStep.CheckingFiles }.map { (it as BackupStep.CheckingFiles).percent }
        assertEquals(0, percents.first())
        assertEquals(100, percents.last())
        assertTrue("it only goes up", percents.zipWithNext().all { (before, after) -> after!! >= before!! })
        assertEquals("then the backup is written", BackupStep.Writing(null), steps[percents.size])
        assertFalse(steps.drop(percents.size).any { it is BackupStep.CheckingFiles })
    }

    // What a restore never replaces.

    /** Notes up to 1.1.1 put a damaged file into a backup as a good one, so a backup can hold damaged bytes. */
    @Test
    fun aDamagedCopyInABackupNeverReplacesTheStoredFile() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        val stored = phone.store.stream(map.record.id).readBytes()
        aBackupWithADamagedCopyOf(phone, map)
        // One read met a fault of the storage that passed: the file is marked damaged, and its stream is whole.
        phone.storage.wrong[map.record.id] = 1
        assertTrue(runCatching { phone.read(map) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(map))

        assertEquals("restoring it again would bring nothing better", BackupStep.Restored, restore(phone, older))

        assertArrayEquals(stored, phone.store.stream(map.record.id).readBytes())
    }

    @Test
    fun aFileThatTheStorageCannotReadIsNotReplaced() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        backUp(phone, older)
        phone.storage.failing[map.record.id] = ALWAYS
        assertTrue(runCatching { phone.read(map) }.isFailure)
        val before = inode(phone, map)

        assertEquals(BackupStep.Restored, restore(phone, older))

        assertEquals("a failed read is no damage", before, inode(phone, map))
    }

    @Test
    fun aFailedLookAtTheStorageReplacesTheFileOnlyWithAWholeCopy() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        val bytes = phone.read(map)
        backUp(phone)
        aBackupWithADamagedCopyOf(phone, map)
        // A link to itself: every look at it fails, and nothing says that there is no file.
        val stream = phone.store.stream(map.record.id).toPath()
        Files.delete(stream)
        Files.createSymbolicLink(stream, stream)

        restore(phone, older)
        assertTrue("the damaged copy did not move in", Files.isSymbolicLink(stream))
        assertEquals(BackupStep.Restored, restore(phone, document))

        assertArrayEquals(bytes, phone.read(map))
    }

    @Test
    fun aDamagedFileWaitsForTheNextRestoreWhileTheCopyCannotBeChecked() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        val bytes = phone.read(map)
        backUp(phone, older)
        damage(phone, map)
        assertTrue(runCatching { phone.read(map) }.isFailure)
        val question = runBlocking { phone.services.backups.look(older) {} } as BackupStep.Question
        gateOpen.value = false

        val locked = runBlocking { phone.services.backups.restore(older, question) {} }

        assertEquals("restoring the same backup again brings it", BackupStep.RestoredFilesLeft, locked)
        gateOpen.value = true
        assertEquals(FileState.DAMAGED, phone.stateOf(map))
        assertEquals(BackupStep.Restored, restore(phone, older))
        assertArrayEquals(bytes, phone.read(map))
    }

    @Test
    fun aDamagedFileWhoseCopyCannotMoveInIsNamedInTheEnding() {
        val (phone, files) = phoneWithThreeFiles()
        val map = files[1]
        backUp(phone, older)
        damage(phone, map)
        assertTrue(runCatching { phone.read(map) }.isFailure)
        // The streams are held, so the restore waits after its transaction, before the moves. Then its staged files go.
        runBlocking { phone.repository.streams.lock() }
        val ending = CompletableFuture.supplyAsync { restore(phone, older) }
        eventually { phone.store.movingIn.isNotEmpty() }
        phone.stagingFolder.listFiles().orEmpty().forEach { it.deleteRecursively() }
        phone.repository.streams.unlock()

        assertEquals(BackupStep.RestoredFilesLeft, ending.get(10, TimeUnit.SECONDS))
        assertEquals("the damaged stream stays", FileState.DAMAGED, phone.stateOf(map))
    }

    /** The records are restored by then: "nothing has changed" would be wrong, and the other files still move in. */
    @Test
    fun aDatabaseThatCannotBeReadWhileACopyIsCheckedLeavesOnlyThatFile() {
        val (phone, files) = phoneWithThreeFiles()
        val (bad, gone) = files
        backUp(phone, older)
        damage(phone, bad)
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        assertTrue(phone.store.stream(gone.record.id).delete())
        // The streams are held, so the restore waits after its transaction, before the moves.
        runBlocking { phone.repository.streams.lock() }
        val ending = CompletableFuture.supplyAsync { restore(phone, older) }
        eventually { phone.store.movingIn.isNotEmpty() }
        phone.database.rename("${AttachmentEntity.TABLE} RENAME TO away")
        phone.repository.streams.unlock()

        assertEquals(BackupStep.RestoredFilesLeft, ending.get(10, TimeUnit.SECONDS))
        phone.database.rename("away RENAME TO ${AttachmentEntity.TABLE}")
        assertEquals("the damaged one stays, the other moved in", listOf(FileState.DAMAGED, FileState.READY), listOf(bad, gone).map(phone::stateOf))
        assertEquals("restoring the same backup again brings it", BackupStep.Restored, restore(phone, older))
        assertEquals(FileState.READY, phone.stateOf(bad))
    }

    /** Writes a backup of [phone] whose copy of [file] has one wrong byte, into [older]. */
    private fun aBackupWithADamagedCopyOf(phone: NotesPhone, file: AttachmentEntity) {
        val records = phone.notes().map(NotesBackupCodec::encode) + phone.files().map(NotesBackupCodec::encode)
        val streams = phone.files().map { it.record.id to phone.store.stream(it.record.id).readBytes() }
        streams.single { (id, _) -> id == file.record.id }.second.let { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        writeBackup(phone.keys.crypto, NotesServices.APP_NAME, handMade(records, streams), clock, older)
    }

    /** What the storage knows the stored stream of [file] by: another one after a rename. */
    private fun inode(phone: NotesPhone, file: AttachmentEntity): Any =
        Files.readAttributes(phone.store.stream(file.record.id).toPath(), BasicFileAttributes::class.java).fileKey()

    private companion object {
        const val DOCUMENT_NAME = "notes.shkbackup"
    }
}
