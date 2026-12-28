package app.shkriuss.feature.meals

import android.graphics.ImageDecoder
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.core.photos.Made
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoImage
import app.shkriuss.core.photos.PhotoImages
import app.shkriuss.core.photos.PhotoMaker
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.FileKeyMove
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.fixtures.TestSource
import app.shkriuss.core.photos.fixtures.TestTarget
import app.shkriuss.core.photos.fixtures.jpeg
import app.shkriuss.core.photos.fixtures.sizeOf
import app.shkriuss.core.security.deleteUnneededFileKeys
import app.shkriuss.core.testing.UnreadableFolder
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.feature.meals.data.MealsDatabase
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The photos with real keys: a photo made into its encrypted stream
 * (docs/apps/meals/spec.md, "Making the stored photo"), its state and its
 * image ("Photos that cannot be opened", "The photo view"), **Save a
 * copy** ("Saving a copy") and the move of the file keys ("Before the
 * recovery key: the file key move").
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoFilesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val phone by lazy { Phone(folder) }
    private val keys: SoftwareKeysApp by lazy { cryptoIn(File(folder, "shk-keys")) }
    private val crypto get() = keys.crypto
    private val repository get() = phone.repository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val canStart = MutableStateFlow(true)
    private val fileKeys = Mutex()
    private var openUndo: Set<String> = emptySet()

    /** The open Undo as the move asks for it, record by record; [asked] counts the questions. */
    private var asked = 0
    private val undoTurns = object : UndoTurns {
        override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T {
            asked++
            return action(openUndo)
        }
    }

    private val adds by lazy { PhotoAdds(repository, crypto.files, canStart, fileKeys, Dispatchers.IO, MealLimits.MOST_ALL_PHOTO_BYTES) }
    private val reader by lazy { readerOf { FileInputStream(it) } }
    private val images by lazy { PhotoImages(reader, Dispatchers.IO) }

    /** The database file of the app of the test, beside which no damaged one was put aside. */
    private val databaseFile by lazy { MealsDatabase.file(context) }

    /** The reader of the photos, whose files [openStream] opens, and which may use its keys while [usable] is true. */
    private fun readerOf(usable: Flow<Boolean> = canStart, openStream: (File) -> InputStream) = StreamReader(
        repository,
        crypto,
        usable,
        Dispatchers.IO,
        openStream,
    )

    /** The rest of a file whose storage fails in the middle of a read. */
    private class FailingInput : InputStream() {
        override fun read(): Int = throw IOException("The read stopped part way")
    }

    private val keyMove by lazy { FileKeyMove(repository, crypto, fileKeys, undoTurns, Dispatchers.IO, canStart, scope, databaseFile) }

    @After
    fun close() {
        scope.cancel()
        phone.close()
    }

    private fun make(source: PhotoSource = TestSource(), used: Long = 0): PhotoAdded = runBlocking { adds.make(source) { used } }

    /** A new photo of the form, made from [bytes]. */
    private fun kept(bytes: ByteArray = jpeg()): NewFile = (make(TestSource(bytes)) as PhotoAdded.Kept).photo

    /** A saved photo: made, then saved with a new meal. Returns the photo and its meal's `id`. */
    private fun saved(bytes: ByteArray = jpeg()): Pair<NewFile, String> {
        val photo = kept(bytes)
        return photo to phone.meal(photos = listOf(photo))
    }

    private fun read(id: String): ByteArray = runBlocking { reader.open(id).use { it.readBytes() } }

    private fun state(photo: NewFile): FileState = runBlocking { reader.stateOf(photo.id, photo.size) }

    /** Writes [key] into the record of the photo [id], as a damaged one would be, through the one write that may change it. */
    private fun sealKey(id: String, key: ByteArray) = runBlocking {
        RecordWriter(phone.database, phone.database.photos(), phone.clock, phone.ids).sealFileKeyAgain(id) { it.copy(wrappedKey = key) }
    }

    private fun damageKeyOf(id: String) {
        val row = checkNotNull(runBlocking { phone.database.photos().find(id) })
        sealKey(id, row.wrappedKey.copyOf().also { it[60] = (it[60] + 1).toByte() })
    }

    @Test
    fun aMadePhotoIsEncryptedIntoItsStreamAndReadsBackAsItsJpeg() {
        val photo = kept(jpeg(640, 480))

        assertTrue("The stream has the length of its size", phone.store.isWhole(photo.id, photo.size))
        assertFalse("No part is left", phone.store.part(photo.id).exists())
        val stored = read(photo.id)
        assertEquals(photo.size, stored.size.toLong())
        assertEquals(640 to 480, sizeOf(stored))
        assertFalse("The stream is not the JPEG", phone.store.stream(photo.id).readBytes().copyOfRange(45, 45 + stored.size).contentEquals(stored))
        assertTrue(MealRules.isWrappedKey(photo.wrappedKey))
        assertTrue("Its `id` stays reserved until a Save or a drop", repository.hasNewFiles())
        assertEquals(FileState.READY, state(photo))
    }

    @Test
    fun aSavedPhotoIsReadWithTheKeyOfItsRecord() {
        val (photo, _) = saved(jpeg(300, 200))

        assertFalse(repository.hasNewFiles())
        assertEquals(300 to 200, sizeOf(read(photo.id)))
        assertEquals(FileState.READY, state(photo))
    }

    @Test
    fun anEmptyCaptureAddsNothingAndLeavesNothing() {
        val refused = make(TestSource(ByteArray(0), fromCamera = true)) as PhotoAdded.Refused

        assertEquals(PhotoProblem.CameraGaveNoPhoto, refused.problem)
        assertEquals(emptyList<File>(), phone.store.list())
        assertFalse(repository.hasNewFiles())
    }

    @Test
    fun aPhotoThatCannotBeMadeIsRefusedAndLeavesNothing() {
        val tooLarge = PhotoAdds(repository, crypto.files, canStart, fileKeys, Dispatchers.IO, MealLimits.MOST_ALL_PHOTO_BYTES) { Made.TooLarge }

        val refused = listOf(
            make(TestSource("not a photo".toByteArray())),
            make(TestSource(fails = true)),
            runBlocking { tooLarge.make(TestSource()) { 0 } },
        )

        assertEquals(
            listOf(PhotoProblem.CannotDecode, PhotoProblem.CouldNotRead, PhotoProblem.TooLarge),
            refused.map { (it as PhotoAdded.Refused).problem },
        )
        assertEquals(emptyList<File>(), phone.store.list())
        assertFalse(repository.hasNewFiles())
    }

    @Test
    fun at2GbOfPhotosNoPhotoIsReadAndOneThatWouldPassItIsRefused() {
        val reads = AtomicInteger()
        val counted = object : PhotoSource by TestSource() {
            override fun decoderSource(): ImageDecoder.Source = TestSource().decoderSource().also { reads.incrementAndGet() }
        }

        val full = make(counted, used = MealLimits.MOST_ALL_PHOTO_BYTES)
        val past = make(TestSource(), used = MealLimits.MOST_ALL_PHOTO_BYTES - 10)

        assertEquals(PhotoProblem.AllFull, (full as PhotoAdded.Refused).problem)
        assertEquals("No photo is read", 0, reads.get())
        assertEquals(PhotoProblem.AllFull, (past as PhotoAdded.Refused).problem)
        assertEquals(emptyList<File>(), phone.store.list())
        assertFalse(repository.hasNewFiles())
    }

    /** The first photo of an app with no recovery key also stores the first key file. */
    @Test
    fun onAFullPhoneTheFirstPhotoIsNotAddedAndTheWordsSayThatThePhoneMayBeFull() {
        val keyFolder = File(folder, "shk-keys").apply { mkdirs() }
        // A write of the key file can be started, and takes no byte.
        Files.createSymbolicLink(File(keyFolder, "file-key.tmp").toPath(), Path.of("/dev/full"))

        val refused = make()

        assertEquals(PhotoProblem.CouldNotAdd, (refused as PhotoAdded.Refused).problem)
        assertEquals(emptyList<File>(), phone.store.list())
        assertFalse(repository.hasNewFiles())
        assertTrue("with room again", make() is PhotoAdded.Kept)
    }

    @Test
    fun withNoKeyThatCanBeMadeNowThePhotoIsNotAdded() {
        keys.phoneLocked = true

        val refused = make()

        assertEquals(PhotoProblem.KeysNotUsable, (refused as PhotoAdded.Refused).problem)
        assertEquals(emptyList<File>(), phone.store.list())
        assertFalse(repository.hasNewFiles())
    }

    @Test
    fun aPhotoWhoseGateClosesBeforeItsKeyIsMadeWaitsForTheGateAndIsThenMade() = runBlocking {
        val made = AtomicInteger()
        val looks = AtomicInteger()
        val seen = canStart.onStart { looks.incrementAndGet() }
        // The gate closes while the image is read: after the photo began, before its key.
        val closing = PhotoAdds(repository, crypto.files, seen, fileKeys, Dispatchers.IO, MealLimits.MOST_ALL_PHOTO_BYTES) { source ->
            if (made.incrementAndGet() == 1) canStart.value = false
            PhotoMaker.make(source)
        }

        val making = scope.async { closing.make(TestSource()) { 0 } }
        // The second look at the gate, just before the key, finds it closed. At the third the photo waits until it opens.
        eventually { looks.get() >= 3 }
        stays(millis = 100) { !making.isCompleted && made.get() == 1 }
        assertEquals(emptyList<File>(), phone.store.list())
        canStart.value = true

        val photo = (making.awaitEnd() as PhotoAdded.Kept).photo
        assertEquals("Made again once the gate opened", 2, made.get())
        assertTrue(phone.store.isWhole(photo.id, photo.size))
        assertEquals("Only the photo that was kept holds an `id`", 1, phone.store.list()?.size)
    }

    @Test
    fun aLockThatTakesTheKeysJustAfterTheLastLookAtTheGateLetsThePhotoWait() = runBlocking {
        val gate = MutableStateFlow(true)
        val looks = AtomicInteger()
        // The second look at the gate is the one just before the key. The app locks right after it: the keys go, then the
        // gate closes, as the app lock does. A look ends at its first value, so the lock comes before that value is given.
        val seen = flow {
            if (looks.incrementAndGet() == 2) {
                val open = gate.value
                crypto.appLock.lock()
                keys.keystoreFails = true
                gate.value = false
                emit(open)
            } else {
                emitAll(gate)
            }
        }
        val locked = PhotoAdds(repository, crypto.files, seen, fileKeys, Dispatchers.IO, MealLimits.MOST_ALL_PHOTO_BYTES)

        val making = scope.async { locked.make(TestSource()) { 0 } }
        // The third look comes after the key failed; at the fourth the photo waits for the gate again.
        eventually { looks.get() >= 4 }
        assertFalse("It waits, with no message", making.isCompleted)
        assertFalse("No `id` is held while it waits", repository.hasNewFiles())
        keys.keystoreFails = false
        gate.value = true

        assertTrue(making.awaitEnd() is PhotoAdded.Kept)
    }

    @Test
    fun theStateOfAPhotoSaysWhyItCannotBeOpened() {
        val (missing, _) = saved()
        val (cut, _) = saved()
        val (damagedKey, _) = saved()
        phone.store.stream(missing.id).delete()
        phone.store.stream(cut.id).writeBytes(phone.store.stream(cut.id).readBytes().copyOf(100))
        damageKeyOf(damagedKey.id)

        assertEquals(FileState.NOT_ON_PHONE, state(missing))
        assertEquals(FileState.DAMAGED, state(cut))
        assertEquals(FileState.DAMAGED, state(damagedKey))
    }

    @Test
    fun aPhotoWhoseKeysCannotBeUsedNowSaysSo() {
        val (photo, _) = saved()

        keys.keystoreFails = true
        crypto.appLock.lock()
        assertEquals(FileState.KEYS_NOT_USABLE, state(photo))
        keys.keystoreFails = false
        assertEquals(FileState.READY, state(photo))
    }

    @Test
    fun aPhotoIsDecodedToFitItsPlaceOrToCoverIt() = runBlocking {
        val (photo, _) = saved(jpeg(640, 480))

        val fitted = checkNotNull(images.decode(photo.id, photo.size, 320, 320))
        val covered = checkNotNull(images.decode(photo.id, photo.size, 100, 100, cover = true))
        val notEnlarged = checkNotNull(images.decode(photo.id, photo.size, 2_000, 2_000))

        assertEquals(320 to 240, fitted.width to fitted.height)
        assertEquals("Scaled to cover it and cut to its middle", 100 to 100, covered.width to covered.height)
        assertEquals(640 to 480, notEnlarged.width to notEnlarged.height)
    }

    @Test
    fun aStreamThatDecryptsToAnotherLengthThanItsRecordIsDamagedFromThen() = runBlocking {
        val (photo, _) = saved()

        assertNull(images.decode(photo.id, photo.size + 1, 100))

        assertEquals(FileState.DAMAGED, state(photo))
        assertNull("A place of no size shows nothing", images.decode(photo.id, photo.size, 0))
    }

    /** The words for a damaged photo ask the user to remove it, so a failure that passes must never be taken for damage. */
    @Test
    fun aReadThatFailsForAMomentSaysNothingOfThePhotoAndTheNextShowsIt() = runBlocking {
        val (photo, _) = saved()
        val failures = listOf<(File) -> InputStream>(
            { throw IOException("The file cannot be opened now") },
            { file -> SequenceInputStream(ByteArrayInputStream(file.readBytes().copyOf(1_000)), FailingInput()) },
            { throw OutOfMemoryError("The memory is short now") },
        )
        for (failure in failures) {
            var fails = true
            val reading = readerOf { file -> if (fails) failure(file) else FileInputStream(file) }

            assertEquals(PhotoImage.NotNow, PhotoImages(reading, Dispatchers.IO).imageOf(photo.id, photo.size, 100))
            assertEquals(FileState.READY, reading.stateOf(photo.id, photo.size))

            fails = false
            assertTrue(PhotoImages(reading, Dispatchers.IO).imageOf(photo.id, photo.size, 100) is PhotoImage.Shown)
        }

        phone.database.refuseReadsOf("photo")
        assertEquals(PhotoImage.NotNow, images.imageOf(photo.id, photo.size, 100))
        phone.database.acceptReadsOf("photo")
        assertTrue(images.imageOf(photo.id, photo.size, 100) is PhotoImage.Shown)
    }

    /** "Not on this phone" sends the user to a backup, and offers Remove. A look at the storage that fails is no reason for it. */
    @Test
    fun aStorageThatFailsEachLookDoesNotSayThatAPhotoIsNotOnThisPhone() = runBlocking {
        val (photo, _) = saved()
        val streams = phone.store.folder
        val aside = File(folder, "aside")
        assertTrue(streams.renameTo(aside))
        // A file where the folder was: each look into it and each read of it fails.
        assertTrue(streams.createNewFile())

        assertEquals(FileState.READY, state(photo))
        assertEquals(PhotoImage.NotNow, images.imageOf(photo.id, photo.size, 100))

        assertTrue(streams.delete() && aside.renameTo(streams))
        assertTrue(images.imageOf(photo.id, photo.size, 100) is PhotoImage.Shown)
    }

    @Test
    fun aPhotoThatCannotBeOpenedSaysWhyWhenItIsToBeShown() = runBlocking {
        val (missing, _) = saved()
        val (damaged, _) = saved()
        val (damagedKey, _) = saved()
        val (whole, _) = saved()
        phone.store.stream(missing.id).delete()
        val stream = phone.store.stream(damaged.id)
        stream.writeBytes(stream.readBytes().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() })
        damageKeyOf(damagedKey.id)

        suspend fun shown(photo: NewFile) = images.imageOf(photo.id, photo.size, 100)
        assertEquals(PhotoImage.CannotOpen(FileState.NOT_ON_PHONE), shown(missing))
        assertEquals(PhotoImage.CannotOpen(FileState.DAMAGED), shown(damaged))
        assertEquals(PhotoImage.CannotOpen(FileState.DAMAGED), shown(damagedKey))
        keys.keystoreFails = true
        crypto.appLock.lock()
        assertEquals(PhotoImage.CannotOpen(FileState.KEYS_NOT_USABLE), shown(whole))
    }

    /** Damage in the first bytes of a stream is refused before any part of it is read. */
    @Test
    fun aStreamWhoseFirstBytesAreDamagedIsADamagedPhotoForAnImageAndForACopy() = runBlocking {
        // `SHK`, the version, and the kind.
        for (at in 0..4) {
            val (shown, _) = saved()
            val (copied, _) = saved()
            for (photo in listOf(shown, copied)) {
                val stream = phone.store.stream(photo.id)
                stream.writeBytes(stream.readBytes().also { it[at] = (it[at] + 1).toByte() })
            }

            assertNull(images.decode(shown.id, shown.size, 100))
            assertEquals("Byte $at", FileState.DAMAGED, state(shown))
            assertEquals("Byte $at", CopyResult.DAMAGED, reader.saveCopy(copied.id, copied.size, TestTarget(startsEmpty = false)))
            assertEquals("Byte $at", FileState.DAMAGED, state(copied))
        }
    }

    /** Sync or a restore can move a whole stream in while a read still has the damaged one of before open. */
    @Test
    fun damageInTheStreamOfBeforeSaysNothingOfTheOneThatMovedIn() = runBlocking {
        val damages = listOf<(ByteArray) -> ByteArray>(
            { bytes -> bytes.also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() } },
            { bytes -> bytes.also { it[0] = (it[0] + 1).toByte() } },
        )
        for (damage in damages) {
            val (photo, _) = saved()
            val stream = phone.store.stream(photo.id)
            val whole = File(temporary.newFolder(), "whole").apply { writeBytes(stream.readBytes()) }
            stream.writeBytes(damage(stream.readBytes()))
            lateinit var reading: StreamReader
            reading = readerOf { file ->
                FileInputStream(file).also {
                    phone.store.moveIn(photo.id) { target -> assertTrue(whole.renameTo(target)) }
                    reading.streamMovedIn(photo.id)
                }
            }

            assertNull("It reads the stream of before", PhotoImages(reading, Dispatchers.IO).decode(photo.id, photo.size, 100))

            assertEquals(FileState.READY, reading.stateOf(photo.id, photo.size))
        }
    }

    /** Meals drops its file keys when it leaves the screen. A read that comes to its turn after that must not load them again. */
    @Test
    fun aReadOpensItsKeyOnlyWhileMealsMayUseItsKeys() = runBlocking {
        val (photo, _) = saved()
        val opened = AtomicInteger()
        val reading = readerOf { file -> FileInputStream(file).also { opened.incrementAndGet() } }
        canStart.value = false

        val state = scope.async { reading.stateOf(photo.id, photo.size) }
        val image = scope.async { PhotoImages(reading, Dispatchers.IO).decode(photo.id, photo.size, 100) }
        val copy = scope.async { reading.saveCopy(photo.id, photo.size, TestTarget()) }

        stays { !state.isCompleted && opened.get() == 0 }
        canStart.value = true
        assertEquals(FileState.READY, state.awaitEnd())
        assertNotNull(image.awaitEnd())
        assertEquals(CopyResult.SAVED, copy.awaitEnd())
    }

    @Test
    fun aReadThatMealsLeavesRightBeforeItsKeyOpensWaitsUntilMealsIsBack() = runBlocking {
        val (photo, _) = saved()
        val looks = AtomicInteger()
        // Meals is on the screen at the first look and has left it by the second, the one right before the key.
        val usable = flow { if (looks.incrementAndGet() == 1) emit(true) else emitAll(canStart) }
        canStart.value = false

        val state = scope.async { readerOf(usable) { FileInputStream(it) }.stateOf(photo.id, photo.size) }

        stays { !state.isCompleted }
        canStart.value = true
        assertEquals(FileState.READY, state.awaitEnd())
    }

    @Test
    fun aCopyIsTheStoredJpegByteForByte() = runBlocking {
        val (photo, _) = saved()
        val target = TestTarget()

        assertEquals(CopyResult.SAVED, reader.saveCopy(photo.id, photo.size, target))

        assertArrayEquals(read(photo.id), target.written.toByteArray())
    }

    @Test
    fun aFailedCopyLeavesItsDocumentAndSaysWhetherPartOfItMayBeThere() = runBlocking {
        val (good, _) = saved()
        val (gone, _) = saved()
        val (damaged, _) = saved()
        assertTrue(phone.store.stream(gone.id).delete())
        val stream = phone.store.stream(damaged.id)
        stream.writeBytes(stream.readBytes().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() })

        assertEquals(CopyResult.FAILED_PART_LEFT, reader.saveCopy(good.id, good.size, TestTarget(failWrite = true)))
        assertEquals("An empty document stays", CopyResult.FAILED_PART_LEFT, reader.saveCopy(gone.id, gone.size, TestTarget()))
        assertEquals("A document that held something stays as it was", CopyResult.FAILED, reader.saveCopy(gone.id, gone.size, TestTarget(startsEmpty = false)))
        assertEquals(CopyResult.DAMAGED_PART_LEFT, reader.saveCopy(damaged.id, damaged.size, TestTarget()))
        assertEquals(FileState.DAMAGED, state(damaged))
    }

    @Test
    fun oneCopyIsSavedAtATime() = runBlocking {
        val (photo, _) = saved()
        val opened = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        val slow = object : CopyTarget {
            override fun open(): OutputStream {
                opened.countDown()
                goOn.await(10, TimeUnit.SECONDS)
                return TestTarget().open()
            }

            override fun isEmpty(): Boolean = true
        }

        val first = scope.async { reader.saveCopy(photo.id, photo.size, slow) }
        assertTrue(opened.await(10, TimeUnit.SECONDS))
        val second = reader.saveCopy(photo.id, photo.size, TestTarget())
        goOn.countDown()

        assertEquals(CopyResult.BUSY, second)
        assertEquals(CopyResult.SAVED, first.awaitEnd())
    }

    @Test
    fun withNoRecoveryKeyThereIsNoMoveAndPhotosWorkFromTheFirstStart() = runBlocking {
        val (photo, _) = saved()

        assertTrue(keyMove.run())
        assertEquals(FileState.READY, state(photo))
    }

    @Test
    fun theKeysOfPhotosMadeBeforeTheRecoveryKeyMoveToItWithUpdatedAtAsItWas() = runBlocking {
        val (shown, _) = saved()
        val (deleted, meal) = saved()
        checkNotNull(repository.deleteMeal(meal))
        val before = phone.database.photos().every().associateBy { it.record.id }
        crypto.getRecoveryKey()
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        phone.clock.advanceBy(60_000)

        assertTrue(keyMove.run())

        assertFalse(crypto.setup.fileKeyMoveIsPending())
        val after = phone.database.photos().every().associateBy { it.record.id }
        assertEquals("A deleted photo that is not wiped moves too", setOf(shown.id, deleted.id), after.keys)
        after.values.forEach { row ->
            assertEquals(before.getValue(row.record.id).record, row.record)
            assertTrue(crypto.files.isSealedByCurrentKey(row.wrappedKey))
        }
        assertEquals(FileState.READY, state(shown))
        assertEquals(2, asked)
    }

    @Test
    fun theMoveDeletesTheOldKeysOnlyOnceTheNewSealsAreFlushed() = runBlocking {
        saved()
        crypto.getRecoveryKey()
        // Whether the old keys were still there, and every key sealed again, each time the move flushed.
        val whenFlushed = mutableListOf<Pair<Boolean, Boolean>>()
        var flushes = false
        val flushing = MealsRepository(phone.database, phone.clock, phone.ids, phone.store, checkpoint = {
            whenFlushed += crypto.setup.fileKeyMoveIsPending() to
                phone.database.photos().every().all { crypto.files.isSealedByCurrentKey(it.wrappedKey) }
            flushes
        })
        val move = FileKeyMove(flushing, crypto, fileKeys, undoTurns, Dispatchers.IO, canStart, scope, databaseFile)

        assertFalse(move.run())
        assertTrue("A power loss could still bring the old seals back", crypto.setup.fileKeyMoveIsPending())

        flushes = true
        assertTrue(move.run())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals(listOf(true to true, true to true), whenFlushed)
    }

    /** The rows of the damaged database hold keys that only the old keyset opens, and nothing can seal them again. */
    @Test
    fun theOldKeysStayWhileADamagedDatabaseIsPutAside() {
        MealsPhone(folder).use { phone ->
            val file = phone.services.databaseFile
            val kept = File(phone.keysFolder, "file-key-kept")
            phone.meal("Soup", jpeg())
            putDamagedAside(file.context, file.name, atMillis = 1)
            phone.giveKeys()

            assertTrue(runBlocking { phone.services.keyMove.run() })

            assertFalse("The move is done all the same", phone.keys.crypto.setup.fileKeyMoveIsPending())
            assertTrue(kept.exists())
            runBlocking { deleteUnneededFileKeys(file, phone.keys.crypto) }
            assertTrue("The damaged file is still there", kept.exists())

            // As a stop right after Settings deleted the file leaves it: the next start deletes the keys.
            assertTrue(runBlocking { file.delete(file.setAside().single()) })
            phone.services.start()
            runBlocking { withTimeout(5_000) { while (kept.exists()) delay(10) } }
        }
    }

    /** A read that fails is not a folder with nothing in it: the old keys may be the only ones for the files of a damaged database. */
    @Test
    fun theOldKeysStayWhileItIsNotKnownWhetherADatabaseIsPutAside() {
        MealsPhone(folder).use { phone ->
            UnreadableFolder().use { unreadable ->
                val file = phone.services.databaseFile
                val kept = File(phone.keysFolder, "file-key-kept")
                phone.meal("Soup", jpeg())
                unreadable.standInFor(File(file.context.noBackupFilesDir, "shk-damaged"))
                phone.giveKeys()

                assertTrue(runBlocking { phone.services.keyMove.run() })
                assertTrue("The end of the move deleted them", kept.exists())

                runBlocking { deleteUnneededFileKeys(file, phone.keys.crypto) }
                assertTrue("A start deleted them", kept.exists())
            }
        }
    }

    @Test
    fun theOldKeysGoWithTheMoveIfNoDatabaseIsPutAside() {
        MealsPhone(folder).use { phone ->
            phone.meal("Soup", jpeg())
            phone.giveKeys()

            assertTrue(runBlocking { phone.services.keyMove.run() })

            assertEquals(listOf("backup", "file-key", "record"), phone.keysFolder.list()?.sorted())
        }
    }

    @Test
    fun theMoveWaitsWhileTheFormHoldsANewPhotoAndEndsOnceItIsSaved() = runBlocking {
        val new = kept()
        crypto.getRecoveryKey()

        assertFalse(keyMove.run())
        assertTrue("Its key is wrapped before its record exists", crypto.setup.fileKeyMoveIsPending())

        phone.meal(photos = listOf(new))
        assertTrue(keyMove.run())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals(FileState.READY, state(new))
    }

    @Test
    fun theMoveLeavesAloneTheRecordsOfAnOpenUndoAndWaitsForIt() = runBlocking {
        val (_, meal) = saved()
        val undo = checkNotNull(repository.deleteMeal(meal))
        openUndo = undo.ids
        crypto.getRecoveryKey()

        assertFalse(keyMove.run())
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        assertTrue("The Undo still counts", repository.undo(undo))

        openUndo = emptySet()
        assertTrue(keyMove.run())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aKeyThatCannotBeSealedAgainKeepsTheMovePendingUntilItsMealIsDeletedAndWiped() = runBlocking {
        val (good, _) = saved()
        val (damaged, meal) = saved()
        damageKeyOf(damaged.id)
        crypto.getRecoveryKey()

        assertFalse(keyMove.run())
        assertTrue("Meals never ends the move by itself", crypto.setup.fileKeyMoveIsPending())

        repository.wipe(checkNotNull(repository.deleteMeal(meal)))
        assertTrue(keyMove.run())
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals(FileState.READY, state(good))
    }

    @Test
    fun aPendingMoveLoadsNoFileKeyWhileMealsIsAwayAndGoesOnByItselfOnceMealsIsBack() = runBlocking {
        saved()
        crypto.getRecoveryKey()
        canStart.value = false

        assertFalse(keyMove.run())

        assertEquals("No photo is sealed again", 0, asked)
        assertTrue(crypto.setup.fileKeyMoveIsPending())
        canStart.value = true
        eventually { !crypto.setup.fileKeyMoveIsPending() }
    }

    @Test
    fun aMoveStopsBeforeTheNextPhotoWhenMealsLeavesAndGoesOnOnceMealsIsBack() = runBlocking {
        saved()
        saved()
        crypto.getRecoveryKey()
        // Meals leaves the screen while the first photo is sealed again.
        val leaving = object : UndoTurns {
            var turns = 0

            override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T {
                turns++
                return action(emptySet()).also { if (turns == 1) canStart.value = false }
            }
        }

        assertFalse(FileKeyMove(repository, crypto, fileKeys, leaving, Dispatchers.IO, canStart, scope, databaseFile).run())

        assertEquals("Only the first photo", 1, leaving.turns)
        assertEquals(1, phone.database.photos().every().count { !crypto.files.isSealedByCurrentKey(it.wrappedKey) })
        canStart.value = true
        eventually { !crypto.setup.fileKeyMoveIsPending() }
        assertEquals(2, leaving.turns)
    }

    @Test
    fun aPhotoThatWaitedForItsTurnIsNotSealedAgainOnceMealsHasLeft() = runBlocking {
        saved()
        crypto.getRecoveryKey()
        // Meals leaves the screen while the move waits for its first turn.
        val waiting = object : UndoTurns {
            var turns = 0

            override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T {
                if (turns++ == 0) canStart.value = false
                return action(emptySet())
            }
        }

        assertFalse(FileKeyMove(repository, crypto, fileKeys, waiting, Dispatchers.IO, canStart, scope, databaseFile).run())

        assertEquals(1, phone.database.photos().every().count { !crypto.files.isSealedByCurrentKey(it.wrappedKey) })
        canStart.value = true
        eventually { !crypto.setup.fileKeyMoveIsPending() }
    }
}
