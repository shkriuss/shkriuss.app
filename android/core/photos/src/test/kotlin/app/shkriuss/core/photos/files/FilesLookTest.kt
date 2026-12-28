package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.FaultyStorage
import app.shkriuss.core.testing.FaultyStorage.Companion.ALWAYS
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The look through every file before a backup, with real keys and a
 * storage that fails as a test says: what may go into a backup, and
 * whether a copy is whole. Meals' `PhotosLookTest` has the whole way, with
 * backups and restores.
 */
@RunWith(RobolectricTestRunner::class)
class FilesLookTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val storage = FaultyStorage()
    private val records by lazy { TestRecords() }
    private val crypto by lazy { SoftwareKeysApp(File(temporary.newFolder(), "shk-keys"), AppName.of("test")).crypto }
    private val usable = MutableStateFlow(true)
    private val reader by lazy { StreamReader(records, crypto, usable, Dispatchers.IO, storage::open) }
    private val look by lazy { FilesLook(records, reader, usable, Dispatchers.IO) }

    /** A stored file of [size] bytes. */
    private fun stored(size: Int): NewFile = runBlocking {
        val written = NewFileWriter(records, crypto.files, usable, Mutex()).write { it.write(ByteArray(size) { at -> at.toByte() }) }
        (written as FileWritten.Kept).file.also(records::save)
    }

    private fun runLook(show: (done: Long, total: Long) -> Unit = { _, _ -> }) = runBlocking { look.run(show) }

    private fun stateOf(file: NewFile): FileState = runBlocking { reader.stateOf(file.id, file.size) }

    private fun mayGoIn(file: NewFile): Boolean = look.mayGoIntoABackup(file.id, file.size)

    /** Damages the wrapped key in the record of [file]. */
    private fun breakKeyOf(file: NewFile) {
        records.saved[file.id] = file.wrappedKey.copyOf().also { it[60] = (it[60] + 1).toByte() }
    }

    /** The stored stream of [file], with one byte changed. */
    private fun damagedCopyOf(file: NewFile): ByteArray = records.store.stream(file.id).readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }

    @Test
    fun onlyWhatFailsTwiceStaysOut() {
        val (good, damaged, unreadable) = listOf(stored(2_400), stored(5_000), stored(700))
        val (damagedOnce, unreadableOnce) = listOf(stored(300), stored(400))
        records.store.stream(damaged.id).writeBytes(damagedCopyOf(damaged))
        storage.failing[unreadable.id] = ALWAYS
        storage.wrong[damagedOnce.id] = 1
        storage.failing[unreadableOnce.id] = 1

        runLook()

        val goIn = listOf(good, damagedOnce, unreadableOnce)
        assertEquals(List(3) { true }, goIn.map(::mayGoIn))
        assertEquals(List(3) { FileState.READY }, goIn.map(::stateOf))
        assertFalse(mayGoIn(damaged))
        assertEquals(FileState.DAMAGED, stateOf(damaged))
        assertFalse(mayGoIn(unreadable))
        assertEquals("a failed read is no damage", FileState.READY, stateOf(unreadable))
        assertFalse(look.isFoundDamaged(unreadable.id))
    }

    @Test
    fun aNewStreamOfAFileEndsWhatWasFoundOfTheOneBefore() {
        val (damaged, unreadable) = listOf(stored(5_000), stored(700))
        records.store.stream(damaged.id).writeBytes(damagedCopyOf(damaged))
        storage.failing[unreadable.id] = ALWAYS
        runLook()

        listOf(damaged, unreadable).forEach { look.streamMovedIn(it.id) }

        assertTrue(mayGoIn(damaged))
        assertTrue(mayGoIn(unreadable))
    }

    /** Its bytes cannot be judged without the key, but a stream that cannot be read is found all the same. */
    @Test
    fun aFileWhoseKeyDoesNotOpenIsNotJudged() {
        val (closed, unreadable) = listOf(stored(5_000), stored(700))
        records.store.stream(closed.id).writeBytes(damagedCopyOf(closed))
        listOf(closed, unreadable).forEach(::breakKeyOf)
        storage.failing[unreadable.id] = ALWAYS

        runLook()

        assertTrue(mayGoIn(closed))
        assertFalse(look.isFoundDamaged(closed.id))
        assertFalse(mayGoIn(unreadable))
    }

    @Test
    fun nothingIsOpenWhileTheKeysMayNotBeUsedAndTheLookGoesOnAfterThat() = runBlocking {
        val files = List(3) { stored(2_400) }
        storage.onRead = {
            if (storage.opened.size == 2 && usable.value) {
                usable.value = false
                // The file is small: this read must not reach its end before the look learns of it.
                Thread.sleep(300)
            }
        }
        val looking = async(Dispatchers.Default) { look.run { _, _ -> } }

        withTimeout(WAIT_MILLIS) { while (usable.value || storage.open.get() > 0) delay(5) }
        val openedBefore = storage.opened.toList()
        delay(500)
        assertFalse("it waits", looking.isCompleted)
        assertEquals("nothing is open", 0, storage.open.get())
        assertEquals("nothing else is opened", openedBefore, storage.opened)
        storage.onRead = {}
        usable.value = true
        looking.await()

        assertEquals("the file that was stopped is read again", openedBefore + openedBefore.last(), storage.opened.take(3))
        assertEquals(List(3) { true }, files.map(::mayGoIn))
    }

    @Test
    fun aFileThatIsNotHereIsNotRead() {
        val (gone, cut) = listOf(stored(2_400), stored(700))
        records.store.stream(gone.id).delete()
        records.store.stream(cut.id).writeBytes(ByteArray(10))
        val shown = mutableListOf<Pair<Long, Long>>()

        runLook { done, total -> shown += done to total }

        assertEquals(emptyList<String>(), storage.opened)
        assertEquals(emptyList<Pair<Long, Long>>(), shown)
        assertEquals("and does not go into a backup", List(2) { false }, listOf(gone, cut).map(::mayGoIn))
    }

    /** One look at the storage that fails says nothing against a good file. A backup breaks off at a stream of a wrong length. */
    @Test
    fun aFileThatCannotBeLookedAtNowGoesInOnlyIfTheLookFoundItWhole() {
        val (good, cut) = listOf(stored(2_400), stored(700))
        records.store.stream(cut.id).writeBytes(ByteArray(10))
        runLook()
        listOf(good, cut).map { records.store.stream(it.id).toPath() }.forEach { stream ->
            // A link to itself: every look at it fails.
            Files.delete(stream)
            Files.createSymbolicLink(stream, stream)
        }

        assertTrue(mayGoIn(good))
        assertFalse(mayGoIn(cut))
    }

    /** A lock takes the keys away and then closes the gate. The unlock can come before the look hears of either. */
    @Test
    fun aLockAndAnUnlockThatTheLookIsNotToldOfLeaveNoFileUnjudged() = runBlocking {
        val file = stored(2_400)
        records.store.stream(file.id).writeBytes(damagedCopyOf(file))
        breakKeyOf(file)
        var asked = 0
        val gate = flow {
            when (asked++) {
                0 -> {
                    emit(true)
                    awaitCancellation()
                }
                // After the read without a key.
                1 -> emit(false)
                else -> {
                    records.saved[file.id] = file.wrappedKey
                    emit(true)
                }
            }
        }

        withTimeout(WAIT_MILLIS) { FilesLook(records, reader, gate, Dispatchers.IO).run { _, _ -> } }

        assertTrue("it is read again with its key", look.isFoundDamaged(file.id))
    }

    @Test
    fun theLookTellsTheBytesOfTheFilesUpToAllOfThem() {
        val sizes = listOf(200_000, 700)
        sizes.forEach(::stored)
        val shown = mutableListOf<Pair<Long, Long>>()

        runLook { done, total -> shown += done to total }

        val all = sizes.sum().toLong()
        assertEquals(0L to all, shown.first())
        assertEquals(all to all, shown.last())
        assertEquals("it only goes up", shown.map { it.first }.sorted(), shown.map { it.first })
    }

    @Test
    fun aCopyIsWholeDamagedOrCannotBeToldNow() = runBlocking {
        val file = stored(2_400)
        val whole = records.store.stream(file.id).readBytes()
        val damaged = damagedCopyOf(file)

        assertEquals(true, look.isWholeCopy(file.id, file.size, whole::inputStream))
        assertEquals(false, look.isWholeCopy(file.id, file.size, damaged::inputStream))
        assertEquals("cut", false, look.isWholeCopy(file.id, file.size, whole.copyOf(whole.size - 1)::inputStream))
        assertNull(look.isWholeCopy(file.id, file.size) { throw IOException("The storage cannot read the copy") })
        usable.value = false
        assertNull("it does not wait for the keys", look.isWholeCopy(file.id, file.size, whole::inputStream))
        usable.value = true
        assertFalse("a damaged copy says nothing of the stored file", look.isFoundDamaged(file.id))
    }

    private companion object {
        const val WAIT_MILLIS = 10_000L
    }
}
