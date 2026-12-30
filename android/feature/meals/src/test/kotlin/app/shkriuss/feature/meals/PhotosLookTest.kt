package app.shkriuss.feature.meals

import android.net.Uri
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.testing.FaultyStorage.Companion.ALWAYS
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.meals.data.PhotoEntity
import java.io.File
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Photos whose stream is damaged or cannot be read, in a backup and in a
 * restore (docs/apps/meals/spec.md, "Backup contents", points 1 and 3):
 * the look through every photo before a backup, what it leaves out, and
 * what a restore replaces. A fault that passes must never cost a good
 * photo, so most of these tests are about that.
 */
@RunWith(RobolectricTestRunner::class)
class PhotosLookTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = clockAt()
    private val phones = mutableListOf<MealsPhone>()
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
    private fun phone(): MealsPhone = MealsPhone(temporary.newFolder(), clock, gateOpen = gateOpen).also { phone ->
        phones += phone
        recoveryKey = recoveryKey?.let(phone::giveKeys) ?: phone.giveKeys()
    }

    /** A phone with one meal, and the three photos of that meal. */
    private fun phoneWithThreePhotos(): Pair<MealsPhone, List<PhotoEntity>> {
        val phone = phone()
        return phone to phone.photosOf(phone.meal("Lunch", jpeg(), jpeg(320, 240), jpeg(200, 100)))
    }

    private fun backUp(phone: MealsPhone, to: Uri = document, show: (BackupStep) -> Unit = {}): BackupStep =
        runBlocking { phone.services.backups.write(to, show) }

    private fun restore(phone: MealsPhone, from: Uri = document): BackupStep = runBlocking {
        when (val question = phone.services.backups.look(from) {}) {
            is BackupStep.Question -> phone.services.backups.restore(from, question) {}
            else -> question
        }
    }

    /** Changes one byte in the middle of the stored stream of [photo]: its length stays right. */
    private fun damage(phone: MealsPhone, photo: PhotoEntity) = RandomAccessFile(phone.store.stream(photo.record.id), "rw").use {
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
        phone.storage.failing[bad.record.id] = ALWAYS

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        val second = phone()
        assertEquals(BackupStep.Restored, restore(second))
        val restored = second.photos().associateBy { it.record.id }
        assertEquals("its record is in the backup", FileState.NOT_ON_PHONE, second.stateOf(restored.getValue(bad.record.id)))
        for (photo in listOf(first, last)) {
            assertArrayEquals(phone.read(photo), second.read(restored.getValue(photo.record.id)))
        }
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
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(second.photos().single { it.record.id == bad.record.id }))
    }

    @Test
    fun anOlderBackupInTheDocumentIsWholeUntilEveryPhotoWasReadToItsEnd() {
        val (phone, photos) = phoneWithThreePhotos()
        backUp(phone)
        val before = bytesOf(document)
        phone.storage.failing[photos[1].record.id] = ALWAYS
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

        assertEquals(photos.map { it.record.id }.toSet(), readBefore)
    }

    /** The look does not read a stream of a wrong length, and a backup breaks off at one. By then the document is open. */
    @Test
    fun aCutPhotoThatCannotBeLookedAtWhileTheBackupIsWrittenIsLeftOut() {
        val (phone, photos) = phoneWithThreePhotos()
        val cut = phone.store.stream(photos[1].record.id)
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
        photos.forEach { phone.storage.failing[it.record.id] = 1 }

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    @Test
    fun damageThatOnlyOneReadMeetsLeavesNoPhotoOutAndMarksNone() {
        val (phone, photos) = phoneWithThreePhotos()
        photos.forEach { phone.storage.wrong[it.record.id] = 1 }

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        assertEquals(List(3) { FileState.READY }, photos.map(phone::stateOf))
    }

    @Test
    fun aPhotoThatAReadOnceFoundDamagedButIsWholeGoesInAndIsReadyAgain() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        phone.storage.wrong[bad.record.id] = 1
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(bad))

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        assertEquals(FileState.READY, phone.stateOf(bad))
    }

    @Test
    fun whatOneBackupCouldNotReadIsInTheNextOneThatCan() {
        val (phone, photos) = phoneWithThreePhotos()
        phone.storage.failing[photos[1].record.id] = ALWAYS
        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))

        phone.storage.failing.clear()

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    @Test
    fun aPhotoWhoseStreamSyncReplacesDuringTheLookIsNotLeftOut() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        val whole = temporary.newFile().also { phone.store.stream(bad.record.id).copyTo(it, overwrite = true) }
        phone.storage.failing[bad.record.id] = ALWAYS
        var reads = 0
        phone.storage.onRead = { id ->
            // In the middle of the second read of the photo, the last one of the look, sync moves in the stream it fetched.
            if (id == bad.record.id && ++reads == 4) {
                phone.storage.failing.clear()
                runBlocking { phone.repository.moveFetchedStreamIn(id, whole) { true } }
            }
        }

        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))
    }

    /** The look waits for the unlock, and then reads what is there: a stream that cannot be read either would break off the backup. */
    @Test
    fun aStreamThatSyncMovedInWhileTheLookWaitedIsLeftOutToo() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        val fetched = temporary.newFile().also { phone.store.stream(bad.record.id).copyTo(it, overwrite = true) }
        phone.storage.failing[bad.record.id] = ALWAYS
        phone.storage.onRead = { id ->
            // Meals locks in the middle of the second read of the photo, the last one of the look.
            if (id == bad.record.id && gateOpen.value && phone.storage.opened.count { it == id } == 2) {
                gateOpen.value = false
                Thread.sleep(300)
            }
        }
        val ending = CompletableFuture.supplyAsync { backUp(phone) }

        eventually { !gateOpen.value && phone.storage.open.get() == 0 }
        runBlocking { phone.repository.moveFetchedStreamIn(bad.record.id, fetched) { true } }
        gateOpen.value = true

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), ending.get(10, TimeUnit.SECONDS))
    }

    // What is not judged.

    @Test
    fun aPhotoWhoseKeyCannotBeUsedIsNotJudgedButLeftOutIfItCannotBeRead() {
        val (phone, photos) = phoneWithThreePhotos()
        val (first, bad, last) = photos
        for (photo in listOf(first, bad)) {
            phone.damageKey(photo.record.id, photo.wrappedKey.copyOf().also { it[60] = (it[60] + 1).toByte() })
        }
        assertEquals(FileState.DAMAGED, phone.stateOf(first))
        assertEquals(BackupStep.Written(count = 1, files = 3, leftOut = 0), backUp(phone))

        phone.storage.failing[bad.record.id] = ALWAYS

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), backUp(phone))
        assertEquals(FileState.READY, phone.stateOf(last))
    }

    @Test
    fun withoutKeysNoPhotoIsRead() {
        val phone = MealsPhone(temporary.newFolder(), clock).also { phones += it }
        phone.meal("Lunch", jpeg())

        assertEquals(BackupStep.NoKeys, backUp(phone))

        assertEquals(emptyList<String>(), phone.storage.opened)
        assertFalse(TestDocuments.file(DOCUMENT_NAME).exists())
    }

    @Test
    fun aLookWhoseDatabaseCannotBeReadWritesNothing() {
        val (phone, photos) = phoneWithThreePhotos()
        backUp(phone)
        val before = bytesOf(document)
        phone.storage.onRead = { id -> if (id == photos[0].record.id) phone.database.refuseReadsOf(PhotoEntity.TABLE) }

        assertEquals(BackupStep.NotWritten, backUp(phone))

        assertArrayEquals("the older backup is whole", before, bytesOf(document))
    }

    // Locked, or away from the screen.

    @Test
    fun nothingIsReadOrOpenWhileMealsIsLockedAndTheLookGoesOnAfterTheUnlock() {
        val (phone, _) = phoneWithThreePhotos()
        backUp(phone)
        theLookWaits(phone, stop = { gateOpen.value = false }, goOn = { gateOpen.value = true })
    }

    @Test
    fun nothingIsReadOrOpenWhileMealsIsAwayAndTheLookGoesOnOnceItIsBack() {
        val (phone, _) = phoneWithThreePhotos()
        backUp(phone)
        theLookWaits(phone, stop = { phone.services.onScreen(false) }, goOn = { phone.services.onScreen(true) })
    }

    /** Ends the use of the photo keys with [stop] in the middle of the second photo, and lets it go on with [goOn]. */
    private fun theLookWaits(phone: MealsPhone, stop: () -> Unit, goOn: () -> Unit) {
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
    fun aBackupThatStartsWhileMealsIsLockedReadsNothingBeforeTheUnlock() {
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
            if (!locked && id != bad.record.id) {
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
        phone.mealWithBlankPhotos("Feast", 3 * 1_048_560L, 2_400)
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

    /** Meals 1.0.0 put a damaged photo into a backup as a good one, so a backup can hold damaged bytes. */
    @Test
    fun aDamagedCopyInABackupNeverReplacesTheStoredPhoto() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        val stored = phone.store.stream(bad.record.id).readBytes()
        aBackupWithADamagedCopyOf(phone, bad)
        // One read met a fault of the storage that passed: the photo is marked damaged, and its stream is whole.
        phone.storage.wrong[bad.record.id] = 1
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        assertEquals(FileState.DAMAGED, phone.stateOf(bad))

        assertEquals("restoring it again would bring nothing better", BackupStep.Restored, restore(phone, older))

        assertArrayEquals(stored, phone.store.stream(bad.record.id).readBytes())
    }

    @Test
    fun aPhotoThatTheStorageCannotReadIsNotReplaced() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        backUp(phone, older)
        phone.storage.failing[bad.record.id] = ALWAYS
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
        val stream = phone.store.stream(bad.record.id).toPath()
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

    @Test
    fun aDamagedPhotoWhoseCopyCannotMoveInIsNamedInTheEnding() {
        val (phone, photos) = phoneWithThreePhotos()
        val bad = photos[1]
        backUp(phone, older)
        damage(phone, bad)
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        // The streams are held, so the restore waits after its transaction, before the moves. Then its staged photos go.
        runBlocking { phone.repository.streams.lock() }
        val ending = CompletableFuture.supplyAsync { restore(phone, older) }
        eventually { phone.store.movingIn.isNotEmpty() }
        phone.stagingFolder.listFiles().orEmpty().forEach { it.deleteRecursively() }
        phone.repository.streams.unlock()

        assertEquals(BackupStep.RestoredFilesLeft, ending.get(10, TimeUnit.SECONDS))
        assertEquals("the damaged stream stays", FileState.DAMAGED, phone.stateOf(bad))
    }

    /** The records are restored by then: "nothing has changed" would be wrong, and the other photos still move in. */
    @Test
    fun aDatabaseThatCannotBeReadWhileACopyIsCheckedLeavesOnlyThatPhoto() {
        val (phone, photos) = phoneWithThreePhotos()
        val (bad, gone) = photos
        backUp(phone, older)
        damage(phone, bad)
        assertTrue(runCatching { phone.read(bad) }.isFailure)
        assertTrue(phone.store.stream(gone.record.id).delete())
        // The streams are held, so the restore waits after its transaction, before the moves.
        runBlocking { phone.repository.streams.lock() }
        val ending = CompletableFuture.supplyAsync { restore(phone, older) }
        eventually { phone.store.movingIn.isNotEmpty() }
        phone.database.rename("${PhotoEntity.TABLE} RENAME TO away")
        phone.repository.streams.unlock()

        assertEquals(BackupStep.RestoredFilesLeft, ending.get(10, TimeUnit.SECONDS))
        phone.database.rename("away RENAME TO ${PhotoEntity.TABLE}")
        assertEquals("the damaged one stays, the other moved in", listOf(FileState.DAMAGED, FileState.READY), listOf(bad, gone).map(phone::stateOf))
        assertEquals("restoring the same backup again brings it", BackupStep.Restored, restore(phone, older))
        assertEquals(FileState.READY, phone.stateOf(bad))
    }

    /** Writes a backup of [phone] whose copy of [photo] has one wrong byte, into [older]. */
    private fun aBackupWithADamagedCopyOf(phone: MealsPhone, photo: PhotoEntity) {
        val records = phone.meals().map(MealsBackupCodec::encode) + phone.photos().map(MealsBackupCodec::encode)
        val streams = phone.photos().map { it.record.id to phone.store.stream(it.record.id).readBytes() }
        streams.single { (id, _) -> id == photo.record.id }.second.let { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        writeBackup(phone.keys.crypto, MealsServices.APP_NAME, handMade(records, streams), clock, older)
    }

    /** What the storage knows the stored stream of [photo] by: another one after a rename. */
    private fun inode(phone: MealsPhone, photo: PhotoEntity): Any =
        Files.readAttributes(phone.store.stream(photo.record.id).toPath(), BasicFileAttributes::class.java).fileKey()

    private companion object {
        const val DOCUMENT_NAME = "meals.shkbackup"
    }
}
