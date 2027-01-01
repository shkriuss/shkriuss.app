package app.shkriuss.feature.repairs

import android.net.Uri
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.testing.FaultyStorage.Companion.ALWAYS
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.repairs.data.EntryEntity
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Photos that are missing, damaged or cannot be read, in a backup and in a
 * restore (docs/apps/repairs/spec.md, "Backup contents"): what a backup
 * leaves out and says so, what a restore moves in or replaces, and what is
 * left to do after one that could not move everything. How the look through
 * every photo works is tested in `core/photos`. A fault that passes must
 * never cost a good photo.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = PhoneTestApp::class)
class RestoredPhotosTest {
    @get:Rule
    val temporary = TemporaryFolder()

    /** The gate of the app lock of [phone]. */
    private val gateIsOpen = MutableStateFlow(true)
    private val phone = RepairsPhone(File(context.cacheDir, "phone"), gateIsOpen = gateIsOpen)
    private val recoveryKey = phone.giveKeys()

    /** Another phone of the user. It has nothing yet. */
    private val other by lazy { RepairsPhone(File(context.cacheDir, "other")).also { it.giveKeys(recoveryKey) } }
    private val pictures = List(3, ::picture)
    private val entry = phone.add(content(), *pictures.toTypedArray())
    private val photos = phone.photosOf(entry)
    private val document = TestDocuments.uri("repairs.shkbackup")
    private val older = TestDocuments.uri("older.shkbackup")

    @Before
    fun aFilePicker() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun close() {
        TestDocuments.onOpen = {}
        other.close()
        phone.close()
    }

    private fun statesOf(phone: RepairsPhone) = phone.photosOf(entry).map(phone::stateOf)

    /** Changes one byte in the middle of the stored stream of [photo]: its length stays right. */
    private fun damage(photo: Photo) = RandomAccessFile(phone.stream(photo), "rw").use {
        it.seek(it.length() / 2)
        val byte = it.read()
        it.seek(it.length() / 2)
        it.write(byte xor 1)
    }

    private fun cut(photo: Photo) = RandomAccessFile(phone.stream(photo), "rw").use { it.setLength(it.length() - 1) }

    /** A screen reads the photo and finds it damaged, or meets a fault of the storage. */
    private fun assertCannotBeRead(photo: Photo) = assertTrue(runCatching { phone.read(photo) }.isFailure)

    private fun bytesOf(uri: Uri): ByteArray = TestDocuments.file(checkNotNull(uri.lastPathSegment)).readBytes()

    /** A folder that is not empty stands where the stream of [photo] goes, so nothing can move there. */
    private fun RepairsPhone.block(photo: Photo): File = stream(photo).apply {
        delete()
        check(File(this, "other").mkdirs())
    }

    /** Runs [then] once a restore of [from] has taken its records and waits before its first photo. The step it ends with. */
    private fun restoreHeldBeforeItsPhotos(phone: RepairsPhone, from: Uri, hasRecords: () -> Boolean, then: () -> Unit): BackupStep {
        val removals = phone.repository.files.removals
        runBlocking { removals.lock() }
        val ending = CompletableFuture.supplyAsync { phone.restore(from) }
        waitUntil(holds = hasRecords)
        then()
        removals.unlock()
        return ending.get(WAIT, TimeUnit.MILLISECONDS)
    }

    // What a backup leaves out.

    @Test
    fun aPhotoThatIsMissingCutDamagedOrNotReadableIsLeftOutAndCountedAndItsRecordGoesIn() {
        val (missing, cut, damaged) = photos
        val unreadable = phone.photosOf(phone.add(content(title = "Boiler"), picture(4), picture(5))).first()
        assertTrue(phone.stream(missing).delete())
        cut(cut)
        damage(damaged)
        phone.storage.failing[unreadable.id] = ALWAYS
        assertEquals("nobody opened it yet", FileState.READY, phone.stateOf(damaged))

        assertEquals(BackupStep.Written(count = 2, files = 1, leftOut = 4), phone.backUp(document))

        assertEquals("the look found it", FileState.DAMAGED, phone.stateOf(damaged))
        assertEquals("a read that failed is no damage", FileState.READY, phone.stateOf(unreadable))
        assertEquals(BackupStep.Restored, other.restore(document))
        assertEquals(phone.database.everything(), other.database.everything())
        assertEquals(List(3) { FileState.NOT_ON_PHONE }, statesOf(other))
        assertEquals(1, other.records.streams().size)
    }

    @Test
    fun aFaultThatPassesLeavesNoPhotoOut() {
        val (failsOnce, wrongOnce, foundDamaged) = photos
        phone.storage.wrong[foundDamaged.id] = 1
        assertCannotBeRead(foundDamaged)
        assertEquals(FileState.DAMAGED, phone.stateOf(foundDamaged))
        phone.storage.failing[failsOnce.id] = 1
        phone.storage.wrong[wrongOnce.id] = 1

        assertEquals(BackupStep.Written(count = 1, files = 3), phone.backUp(document))
        assertEquals(List(3) { FileState.READY }, statesOf(phone))
    }

    /** A backup that breaks off at a bad photo would leave the older one destroyed. */
    @Test
    fun anOlderBackupInTheDocumentIsWholeUntilEveryPhotoWasReadToItsEnd() {
        phone.backUp(document)
        val before = bytesOf(document)
        phone.storage.failing[photos[1].id] = ALWAYS
        phone.storage.opened.clear()
        var readBefore = emptySet<String>()
        TestDocuments.onOpen = { mode ->
            if (mode == "wt") {
                readBefore = phone.storage.opened.toSet()
                assertArrayEquals(before, bytesOf(document))
            }
        }

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 1), phone.backUp(document))
        assertEquals(photos.map { it.id }.toSet(), readBefore)
    }

    /** The photo keys are in use only while Repairs shows behind an open gate. */
    @Test
    fun whileRepairsIsLockedOrAwayTheLookWaitsAndNothingIsOpen() {
        val stops = listOf<Pair<() -> Unit, () -> Unit>>(
            { gateIsOpen.value = false } to { gateIsOpen.value = true },
            { phone.services.onScreen(false) } to { phone.services.onScreen(true) },
        )
        stops.forEach { (stop, goOn) ->
            stop()
            phone.storage.opened.clear()
            val steps = CopyOnWriteArrayList<BackupStep>()
            val ending = CompletableFuture.supplyAsync { phone.backUp(document) { steps += it } }

            waitUntil { steps.isNotEmpty() }
            staysSo { phone.storage.opened.isEmpty() && !ending.isDone }
            assertTrue(steps.all { it is BackupStep.CheckingFiles })
            goOn()

            assertEquals(BackupStep.Written(count = 1, files = 3), ending.get(WAIT, TimeUnit.MILLISECONDS))
        }
    }

    // What a restore moves in and replaces.

    /** **Undo** makes the record of a photo newer than the one in the backup, but the photo keeps its key and its bytes. */
    @Test
    fun aMissingOrCutPhotoComesBackAlsoAfterAnUndoAndAWholeOneStays() {
        phone.backUp(document)
        val (missing, cut, whole) = photos
        assertTrue(phone.stream(missing).delete())
        cut(cut)
        assertCannotBeRead(cut)
        assertEquals("found by a read", FileState.DAMAGED, phone.stateOf(cut))
        // Other bytes than those of the backup, to show that they stay.
        val stays = ByteArray(phone.stream(whole).length().toInt()) { 7 }
        phone.stream(whole).writeBytes(stays)
        phone.clock.advanceBy(60_000)
        runBlocking { phone.repository.undo(checkNotNull(phone.repository.deleteEntry(entry))) }
        val before = phone.database.everything()

        assertEquals(BackupStep.Restored, phone.restore(document))

        assertEquals("the newer records stay as they are", before, phone.database.everything())
        assertArrayEquals(pictures[0], phone.read(missing))
        assertArrayEquals(pictures[1], phone.read(cut))
        assertEquals("its damage is forgotten", FileState.READY, phone.stateOf(cut))
        assertArrayEquals(stays, phone.stream(whole).readBytes())
    }

    @Test
    fun aRemovedPhotoDoesNotComeBack() {
        phone.backUp(document)
        phone.clock.advanceBy(60_000)
        val removed = photos.first()
        runBlocking { phone.repository.changeEntry(entry, EntryChanges(photos = PhotoChanges(removed = setOf(removed.id))), FreeTurns) }

        assertEquals(BackupStep.Restored, phone.restore(document))

        assertEquals(photos.drop(1).map { it.id }, phone.photosOf(entry).map { it.id })
        assertFalse(phone.stream(removed).exists())
    }

    @Test
    fun aPhotoThatWasFoundDamagedIsReplacedAndOneThatNobodyFoundStays() {
        phone.backUp(older)
        val (found, notFound) = photos
        damage(found)
        damage(notFound)
        val stays = phone.stream(notFound).readBytes()
        assertCannotBeRead(found)

        assertEquals(BackupStep.Restored, phone.restore(older))

        assertEquals(FileState.READY, phone.stateOf(found))
        assertArrayEquals(pictures[0], phone.read(found))
        assertArrayEquals("no read said that it is damaged", stays, phone.stream(notFound).readBytes())
        assertCannotBeRead(notFound)
        assertEquals("the same backup again, now that a read found it", BackupStep.Restored, phone.restore(older))
        assertArrayEquals(pictures[1], phone.read(notFound))
    }

    /** Writes a backup into [older] whose copy of [photo] is damaged. */
    private fun backUpWithADamagedCopyOf(photo: Photo) {
        val records = phone.contentOfABackup()
        val streams = photos.map { it.id to phone.stream(it).readBytes().apply { if (it == photo) this[size / 2] = (this[size / 2] + 1).toByte() } }
        writeBackup(phone.crypto, RepairsServices.APP_NAME, OtherContent(1, records, streams), phone.clock, older)
    }

    /** One read met a fault of the storage that passed: the photo looks damaged, and its stream is whole. */
    @Test
    fun aDamagedCopyInABackupNeverReplacesTheStoredPhoto() {
        val photo = photos.first()
        backUpWithADamagedCopyOf(photo)
        val stored = phone.stream(photo).readBytes()
        phone.storage.wrong[photo.id] = 1
        assertCannotBeRead(photo)
        assertEquals(FileState.DAMAGED, phone.stateOf(photo))

        assertEquals("restoring it again would bring nothing better", BackupStep.Restored, phone.restore(older))

        assertArrayEquals(stored, phone.stream(photo).readBytes())
    }

    @Test
    fun aPhotoThatTheStorageCannotReadIsNotReplaced() {
        phone.backUp(older)
        val photo = photos.first()
        phone.storage.failing[photo.id] = ALWAYS
        assertCannotBeRead(photo)
        val before = Files.getAttribute(phone.stream(photo).toPath(), "unix:ino")

        assertEquals(BackupStep.Restored, phone.restore(older))

        assertEquals("a failed read is no damage", before, Files.getAttribute(phone.stream(photo).toPath(), "unix:ino"))
    }

    @Test
    fun aPhotoWhoseFileCannotBeLookedAtIsReplacedOnlyByAWholeCopy() {
        val photo = photos.first()
        phone.backUp(document)
        backUpWithADamagedCopyOf(photo)
        // A link to itself: every look at it fails, and nothing says that there is no photo.
        val stream = phone.stream(photo).toPath()
        Files.delete(stream)
        Files.createSymbolicLink(stream, stream)

        phone.restore(older)
        assertTrue("the damaged copy did not move in", Files.isSymbolicLink(stream))
        assertEquals(BackupStep.Restored, phone.restore(document))

        assertArrayEquals(pictures[0], phone.read(photo))
    }

    /** No Repairs writes such a backup: the `id` of a photo has one content for good. If one comes, its stream is not the photo's. */
    @Test
    fun aStreamThatIsNotAsLongAsTheStoredRecordSaysDoesNotMoveIn() {
        val owner = EntryEntity(fieldsOf(randomId()), 0, OTHER, 0, "Boiler", 20_000, null, "", "", 0, null, null)
        val photo = photoOf(randomId(), owner.record.id, size = 700).changed(later = 5)
        fun restore(vararg streams: Pair<String, ByteArray>, size: Long, later: Long) {
            val rows = listOf(owner, photo.copy(record = photo.record.copy(updatedAt = 2_000 + later), size = size))
            writeBackup(phone.crypto, RepairsServices.APP_NAME, OtherContent(1, rows.map(RepairsBackupCodec::encode), streams.toList()), phone.clock, document)
            assertEquals(BackupStep.Restored, phone.restore(document))
        }
        restore(size = 700, later = 5)
        restore(photo.record.id to ByteArray(StreamLength.of(2_400).toInt()), size = 2_400, later = 0)

        assertEquals("the newer record stays", 700L, phone.records.photoRow(photo.record.id).size)
        assertFalse(phone.store.has(photo.record.id))
    }

    // What could not move in.

    @Test
    fun aPhotoThatCannotMoveInIsNamedAndTheSameBackupAgainBringsIt() {
        phone.backUp(document)
        val inTheWay = other.block(photos[1])

        assertEquals(BackupStep.RestoredFilesLeft, other.restore(document))

        assertEquals("the records and the other photos are there", phone.database.everything(), other.database.everything())
        assertEquals(listOf(FileState.READY, FileState.NOT_ON_PHONE, FileState.READY), statesOf(other))
        inTheWay.deleteRecursively()
        assertEquals(BackupStep.Restored, other.restore(document))
        photos.zip(pictures).forEach { (photo, picture) -> assertArrayEquals(picture, other.read(photo)) }
    }

    /** The photo is older than the deletion of its entry, so the sweep takes it away: nothing is missing. */
    @Test
    fun aPhotoThatCannotMoveInButGoesWithItsDeletedEntryIsNotNamed() {
        val owner = RepairsRules.wiped(EntryEntity(fieldsOf(randomId()), 0, OTHER, 0, "Boiler", 20_000, null, "", "", 0, null, null).changed(later = 5, deleted = true))
        val photo = photoOf(randomId(), owner.record.id)
        val content = OtherContent(1, listOf(owner, photo).map(RepairsBackupCodec::encode), listOf(photo.record.id to ByteArray(StreamLength.of(3_000).toInt())))
        writeBackup(phone.crypto, RepairsServices.APP_NAME, content, phone.clock, document)
        check(File(phone.store.stream(photo.record.id), "other").mkdirs())

        assertEquals(BackupStep.Restored, phone.restore(document))
        assertNotNull(phone.records.photoRow(photo.record.id).record.deletedAt)
    }

    @Test
    fun aRestoreWhosePhotosCannotBeListedKeepsItsRecordsSweepsAndSaysSo() {
        phone.backUp(document)
        val stray = other.store.stream(TestIdSource.idNumber(1)).apply {
            check(checkNotNull(parentFile).mkdirs())
            writeBytes(ByteArray(10))
        }

        val step = restoreHeldBeforeItsPhotos(other, document, hasRecords = { other.database.everything().isNotEmpty() }) {
            other.aside.listFiles().orEmpty().forEach { it.deleteRecursively() }
        }

        assertEquals(BackupStep.RestoredFilesLeft, step)
        assertEquals(phone.database.everything(), other.database.everything())
        assertEquals(List(3) { FileState.NOT_ON_PHONE }, statesOf(other))
        assertFalse("the sweep ran", stray.exists())
    }

    /** Not "Nothing in Repairs has changed": the records are restored. */
    @Test
    fun aDatabaseThatCannotBeReadAfterTheRecordsStillEndsAsRestored() {
        phone.backUp(document)
        other.block(photos[1])

        val step = restoreHeldBeforeItsPhotos(other, document, hasRecords = { other.database.everything().isNotEmpty() }) { other.records.hide("photo") }

        assertEquals(BackupStep.RestoredFilesLeft, step)
        other.records.bringBack("photo")
        assertEquals(phone.database.everything(), other.database.everything())
    }

    @Test
    fun aDamagedPhotoWaitsForTheNextRestoreWhileItsCopyCannotBeChecked() {
        phone.backUp(older)
        val photo = photos.first()
        damage(photo)
        assertCannotBeRead(photo)
        val question = runBlocking { phone.services.backups.look(older) {} } as BackupStep.Question
        gateIsOpen.value = false

        assertEquals(BackupStep.RestoredFilesLeft, runBlocking { phone.services.backups.restore(older, question) {} })

        gateIsOpen.value = true
        assertEquals("the damaged stream stays", FileState.DAMAGED, phone.stateOf(photo))
        assertEquals(BackupStep.Restored, phone.restore(older))
        assertArrayEquals(pictures[0], phone.read(photo))
    }

    /** The rename lands, and then what follows it throws, as a flush of the folder that fails. */
    @Test
    fun aStreamThatLandsAlthoughItsMoveThrowsIsThereAndNoLongerDamaged() {
        val photo = photos.first()
        val whole = phone.stream(photo).copyTo(temporary.newFile(), overwrite = true)
        cut(photo)
        assertCannotBeRead(photo)
        val file = object : CheckedFile {
            override val id = photo.id
            override val length = whole.length()

            override fun open(): InputStream = whole.inputStream()

            override fun moveTo(target: File) {
                Files.move(whole.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                throw IOException("The folder could not be flushed")
            }
        }
        val records = phone.contentOfABackup()
        val backup = object : CheckedBackup {
            override val dataVersion = RepairsBackupContent.DATA_VERSION
            override val madeAt = 0L
            override val recordCount = records.size.toLong()
            override val fileCount = 1L

            override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

            override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = action(file)
        }

        runBlocking { phone.backupContent().restore(backup) }

        assertEquals(FileState.READY, phone.stateOf(photo))
        assertArrayEquals(pictures[0], phone.read(photo))
    }
}
