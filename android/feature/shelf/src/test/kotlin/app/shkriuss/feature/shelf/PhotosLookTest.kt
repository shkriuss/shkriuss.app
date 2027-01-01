package app.shkriuss.feature.shelf

import android.net.Uri
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.backup.FilesNotMovedInException
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.testing.FaultyStorage.Companion.ALWAYS
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.writeBackup
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Photos whose stream is damaged or cannot be read, in a backup and in a
 * restore (docs/apps/shelf/spec.md, "Backup contents", points 1 and 3):
 * the look through every photo before a backup, what it leaves out, and
 * what a restore replaces. A fault that passes must never cost a good
 * photo, so most of these tests are about that.
 */
@RunWith(RobolectricTestRunner::class)
class PhotosLookTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phones = mutableListOf<ShelfPhone>()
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
    private fun phone(): ShelfPhone = ShelfPhone(temporary.newFolder(), gateOpen = gateOpen).also { phone ->
        phones += phone
        recoveryKey = recoveryKey?.let(phone::giveKeys) ?: phone.giveKeys()
    }

    /** A phone with one item, and its three photos. */
    private fun phoneWithThreePhotos(): Pair<ShelfPhone, List<Photo>> {
        val phone = phone()
        return phone to phone.photosOf(phone.item("Folding chair", jpeg(), jpeg(320, 240), jpeg(200, 100)))
    }

    private fun backUp(phone: ShelfPhone, to: Uri = document, show: (BackupStep) -> Unit = {}): BackupStep =
        runBlocking { phone.services.backups.write(to, show) }

    private fun restore(phone: ShelfPhone, from: Uri = document): BackupStep = runBlocking {
        when (val question = phone.services.backups.look(from) {}) {
            is BackupStep.Question -> phone.services.backups.restore(from, question) {}
            else -> question
        }
    }

    /** Changes one byte in the middle of the stored stream of [photo]: its length stays right. */
    private fun damage(phone: ShelfPhone, photo: Photo) = RandomAccessFile(phone.stream(photo), "rw").use {
        it.seek(it.length() / 2)
        val byte = it.read()
        it.seek(it.length() / 2)
        it.write(byte xor 1)
    }

    /** The bytes of the document at [uri]. */
    private fun bytesOf(uri: Uri): ByteArray = TestDocuments.file(checkNotNull(uri.lastPathSegment)).readBytes()

    // What a backup leaves out.

    @Test
    fun aPhotoThatCannotBeReadIsLeftOutAndTheRestIsBackedUp() {
        val (phone, photos) = phoneWithThreePhotos()
        val (first, bad, last) = photos
        phone.storage.failing[bad.id] = ALWAYS

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        val second = phone()
        assertEquals(BackupStep.Restored, restore(second))
        assertEquals("its record is in the backup", phone.everything(), second.everything())
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(bad))
        for (photo in listOf(first, last)) assertArrayEquals(phone.read(photo), second.read(photo))
        assertEquals("a read that failed is no damage", FileState.READY, phone.stateOf(bad))
    }

    @Test
    fun aDamagedPhotoThatNobodyOpenedIsLeftOutAndSaysSo() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        damage(phone, bad)
        assertEquals("nobody opened it yet", FileState.READY, phone.stateOf(bad))

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        assertEquals(FileState.DAMAGED, phone.stateOf(bad))
        val second = phone()
        assertEquals(BackupStep.Restored, restore(second))
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(bad))
    }

    @Test
    fun anOlderBackupInTheDocumentIsWholeUntilEveryPhotoWasReadToItsEnd() {
        val (phone, photos) = phoneWithThreePhotos()
        backUp(phone)
        val before = bytesOf(document)
        phone.storage.failing[photos[1].id] = ALWAYS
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

        assertEquals(photos.map { it.id }.toSet(), readBefore)
    }

    /** The look does not read a stream of a wrong length, and a backup breaks off at one. By then the document is open. */
    @Test
    fun aCutPhotoThatCannotBeLookedAtWhileTheBackupIsWrittenIsLeftOut() {
        val (phone, photos) = phoneWithThreePhotos()
        val cut = phone.stream(photos[1])
        cut.writeBytes(cut.readBytes().copyOf(500))
        val away = File(temporary.newFolder(), "cut")
        TestDocuments.onOpen = { mode ->
            if (mode == "wt") {
                // A link to itself: every look at it fails, until the first photo is read for the backup.
                assertTrue(cut.renameTo(away))
                Files.createSymbolicLink(cut.toPath(), cut.toPath())
                phone.storage.onRead = { if (away.exists()) assertTrue(cut.delete() && away.renameTo(cut)) }
            }
        }

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))
    }

    // What a restore replaces.

    @Test
    fun aRestoreReplacesAPhotoThatWasFoundDamaged() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        val bytes = phone.read(bad)
        backUp(phone, older)
        damage(phone, bad)
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(bad))

        assertEquals(BackupStep.Restored, restore(phone, older))

        assertEquals(FileState.READY, phone.stateOf(bad))
        assertArrayEquals(bytes, phone.read(bad))
        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    // A fault that passes.

    @Test
    fun aReadThatFailsOnceLeavesNoPhotoOut() {
        val (phone, photos) = phoneWithThreePhotos()
        photos.forEach { phone.storage.failing[it.id] = 1 }

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    @Test
    fun damageThatOnlyOneReadMeetsLeavesNoPhotoOutAndMarksNone() {
        val (phone, photos) = phoneWithThreePhotos()
        photos.forEach { phone.storage.wrong[it.id] = 1 }

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        assertEquals(List(3) { FileState.READY }, photos.map(phone::stateOf))
    }

    @Test
    fun aPhotoThatAReadOnceFoundDamagedButIsWholeGoesInAndIsReadyAgain() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        phone.storage.wrong[bad.id] = 1
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(bad))

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        assertEquals(FileState.READY, phone.stateOf(bad))
    }

    @Test
    fun whatOneBackupCouldNotReadIsInTheNextOneThatCan() {
        val (phone, photos) = phoneWithThreePhotos()
        phone.storage.failing[photos[1].id] = ALWAYS
        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        phone.storage.failing.clear()

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    // What is not judged.

    @Test
    fun aPhotoWhoseKeyCannotBeUsedIsNotJudgedButLeftOutIfItCannotBeRead() {
        val (phone, photos) = phoneWithThreePhotos()
        val (first, bad, last) = photos
        for (photo in listOf(first, bad)) {
            phone.damageKey(photo.id, phone.database.photo(photo.id).wrappedKey.also { it[60] = (it[60] + 1).toByte() })
        }
        assertEquals(FileState.DAMAGED, phone.stateOf(first))
        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        phone.storage.failing[bad.id] = ALWAYS

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))
        assertEquals(FileState.READY, phone.stateOf(last))
    }

    @Test
    fun withoutKeysNoPhotoIsRead() {
        val phone = ShelfPhone(temporary.newFolder()).also { phones += it }
        phone.item("Folding chair", jpeg())

        assertEquals(BackupStep.NoKeys, backUp(phone))

        assertEquals(emptyList<String>(), phone.storage.opened)
        assertFalse(TestDocuments.file(DOCUMENT_NAME).exists())
    }

    @Test
    fun aLookWhoseDatabaseCannotBeReadWritesNothing() {
        val (phone, photos) = phoneWithThreePhotos()
        backUp(phone)
        val before = bytesOf(document)
        phone.storage.onRead = { id -> if (id == photos[0].id) phone.database.refuseReadsOfShown("photo") }

        assertEquals(BackupStep.NotWritten, backUp(phone))

        assertArrayEquals("the older backup is whole", before, bytesOf(document))
    }

    // Locked, or away from the screen.

    @Test
    fun nothingIsReadOrOpenWhileShelfIsLockedAndTheLookGoesOnAfterTheUnlock() {
        val (phone, _) = phoneWithThreePhotos()
        backUp(phone)
        theLookWaits(phone, stop = { gateOpen.value = false }, goOn = { gateOpen.value = true })
    }

    @Test
    fun nothingIsReadOrOpenWhileShelfIsAwayAndTheLookGoesOnOnceItIsBack() {
        val (phone, _) = phoneWithThreePhotos()
        backUp(phone)
        theLookWaits(phone, stop = { phone.services.onScreen(false) }, goOn = { phone.services.onScreen(true) })
    }

    /** Ends the use of the photo keys with [stop] in the middle of the second photo, and lets it go on with [goOn]. */
    private fun theLookWaits(phone: ShelfPhone, stop: () -> Unit, goOn: () -> Unit) {
        val before = bytesOf(document)
        val steps = CopyOnWriteArrayList<BackupStep>()
        phone.storage.opened.clear()
        val second = AtomicReference<String?>()
        phone.storage.onRead = { id ->
            // The second photo that the look reads: stopped once, after its first bytes.
            if (phone.storage.opened.size == 2 && second.compareAndSet(null, id)) {
                stop()
                // The photo is small: this read must not reach its end before the look learns of the stop.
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
        assertEquals("the photo that was stopped is read again from its start", openedBefore.last(), phone.storage.opened[openedBefore.size])
    }

    @Test
    fun aBackupThatStartsWhileShelfIsLockedReadsNothingBeforeTheUnlock() {
        val (phone, _) = phoneWithThreePhotos()
        phone.storage.opened.clear()
        gateOpen.value = false
        val ending = CompletableFuture.supplyAsync { backUp(phone) }

        stays { phone.storage.opened.isEmpty() && !ending.isDone && !TestDocuments.file(DOCUMENT_NAME).exists() }
        gateOpen.value = true

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), ending.get(10, TimeUnit.SECONDS))
    }

    @Test
    fun aLockThatTakesTheKeysJustBeforeTheGateClosesLetsTheLookWait() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        damage(phone, bad)
        phone.storage.opened.clear()
        var locked = false
        var closed = false
        phone.storage.onRead = { id ->
            // A lock takes the keys away first: from now on no key can be used. The gate closes a moment later, once: the test opens it again.
            if (!locked && id != bad.id) {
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

        assertEquals("the damaged photo is judged after the unlock", BackupStep.Written(count = 1, files = 2, leftOut = 1), ending.get(10, TimeUnit.SECONDS))
    }

    // What the dialog shows.

    @Test
    fun theLookTellsHowFarItHasComeBeforeTheBackupIsWritten() {
        val phone = phone()
        phone.item("Folding chair", jpeg(2_000, 1_500), jpeg())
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

    /** A backup reads each photo once more after the look, without a check, so it can hold damaged bytes. */
    @Test
    fun aDamagedCopyInABackupNeverReplacesTheStoredPhoto() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        val stored = phone.stream(bad).readBytes()
        aBackupWithADamagedCopyOf(phone, bad)
        // One read met a fault of the storage that passed: the photo is marked damaged, and its stream is whole.
        phone.storage.wrong[bad.id] = 1
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(bad))

        assertEquals("restoring it again would bring nothing better", BackupStep.Restored, restore(phone, older))

        assertArrayEquals(stored, phone.stream(bad).readBytes())
    }

    @Test
    fun aPhotoThatTheStorageCannotReadIsNotReplaced() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        backUp(phone, older)
        phone.storage.failing[bad.id] = ALWAYS
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        val before = inode(phone, bad)

        assertEquals(BackupStep.Restored, restore(phone, older))

        assertEquals("a failed read is no damage", before, inode(phone, bad))
    }

    @Test
    fun aFailedLookAtTheStorageReplacesThePhotoOnlyWithAWholeCopy() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        val bytes = phone.read(bad)
        backUp(phone)
        aBackupWithADamagedCopyOf(phone, bad)
        // A link to itself: every look at it fails, and nothing says that there is no photo.
        val stream = phone.stream(bad).toPath()
        Files.delete(stream)
        Files.createSymbolicLink(stream, stream)

        restore(phone, older)
        assertTrue("the damaged copy did not move in", Files.isSymbolicLink(stream))
        assertEquals(BackupStep.Restored, restore(phone, document))

        assertArrayEquals(bytes, phone.read(bad))
    }

    @Test
    fun aDamagedPhotoWaitsForTheNextRestoreWhileTheCopyCannotBeChecked() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        val bytes = phone.read(bad)
        backUp(phone, older)
        damage(phone, bad)
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        val question = runBlocking { phone.services.backups.look(older) {} } as BackupStep.Question
        gateOpen.value = false

        val locked = runBlocking { phone.services.backups.restore(older, question) {} }

        assertEquals("restoring the same backup again brings it", BackupStep.RestoredFilesLeft, locked)
        gateOpen.value = true
        assertEquals(FileState.DAMAGED, phone.stateOf(bad))
        assertEquals(BackupStep.Restored, restore(phone, older))
        assertArrayEquals(bytes, phone.read(bad))
    }

    /** Restores [backup] on [phone], and some photo is left. [beforeTheMoves] runs once the records are written. */
    private fun assertSomeAreLeft(phone: ShelfPhone, backup: ListingSink, beforeTheMoves: () -> Unit) {
        var passes = 0
        val listed = ListedBackup(backup.records, backup.files, temporary.newFolder())
        val held = object : CheckedBackup by listed {
            // The first time in the transaction, for the checks. The second time for the moves.
            override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) {
                if (++passes == 2) beforeTheMoves()
                listed.forEachFile(action)
            }
        }
        assertThrows(FilesNotMovedInException::class.java) { runBlocking { phone.content(afterRestore = {}).restore(held) } }
        assertEquals(2, passes)
    }

    /** What [phone] puts into a backup now. */
    private fun listed(phone: ShelfPhone) = ListingSink().also { runBlocking { phone.content().list(it) } }

    @Test
    fun aDamagedPhotoWhoseCopyCannotMoveInIsNamedInTheEnding() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        val backup = listed(phone)
        damage(phone, bad)
        assertTrue(runCatching { phone.read(bad) }.isFailure)

        assertSomeAreLeft(phone, backup) { throw IOException("The streams put aside cannot be read") }

        assertEquals("the damaged stream stays", FileState.DAMAGED, phone.stateOf(bad))
    }

    /** The records are restored by then: "nothing has changed" would be wrong, and the other photos still move in. */
    @Test
    fun aDatabaseThatCannotBeReadWhileACopyIsCheckedLeavesOnlyThatPhoto() {
        val (phone, photos) = phoneWithThreePhotos()
        val (bad, gone) = photos
        val backup = listed(phone)
        backUp(phone, older)
        damage(phone, bad)
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        assertTrue(phone.stream(gone).delete())

        assertSomeAreLeft(phone, backup) { phone.database.rename("photo RENAME TO away") }

        phone.database.rename("away RENAME TO photo")
        assertEquals("the damaged one stays, the other moved in", listOf(FileState.DAMAGED, FileState.READY), listOf(bad, gone).map(phone::stateOf))
        assertEquals("restoring the same backup again brings it", BackupStep.Restored, restore(phone, older))
        assertEquals(FileState.READY, phone.stateOf(bad))
    }

    /** Writes a backup of [phone] whose copy of [photo] has one wrong byte, into [older]. */
    private fun aBackupWithADamagedCopyOf(phone: ShelfPhone, photo: Photo) {
        val backup = listed(phone)
        backup.files.single { (id, _) -> id == photo.id }.second.let { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        writeBackup(phone.keys.crypto, ShelfServices.APP_NAME, handMade(backup.records, backup.files), phone.clock, older)
    }

    /** What the storage knows the stored stream of [photo] by: another one after a rename. */
    private fun inode(phone: ShelfPhone, photo: Photo): Any =
        Files.readAttributes(phone.stream(photo).toPath(), BasicFileAttributes::class.java).fileKey()

    private companion object {
        const val DOCUMENT_NAME = "shelf.shkbackup"
    }
}
