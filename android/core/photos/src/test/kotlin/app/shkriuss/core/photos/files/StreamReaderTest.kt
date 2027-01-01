package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.TestTarget
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The state of a file of any kind, its content and **Save a copy**, with
 * real keys and with records of an app in memory. The tests of Meals show
 * the same with its database, and with photos (`PhotoFilesTest`).
 */
@RunWith(RobolectricTestRunner::class)
class StreamReaderTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val keysFolder by lazy { File(folder, "shk-keys") }
    private val keys by lazy { SoftwareKeysApp(keysFolder, AppName.of("test")) }
    private val records by lazy { TestRecords() }
    private val usable = MutableStateFlow(true)
    private val reader by lazy { StreamReader(records, keys.crypto, usable, Dispatchers.IO) }

    /** A file with a record, whose content is [content]. */
    private fun saved(content: ByteArray = CONTENT): NewFile = runBlocking {
        val written = NewFileWriter(records, keys.crypto.files, usable, Mutex()).write { it.write(content) }
        (written as FileWritten.Kept).file.also(records::save)
    }

    private fun stateOf(file: NewFile): FileState = runBlocking { reader.stateOf(file.id, file.size) }

    private fun File.change(at: Int) = writeBytes(readBytes().also { it[at] = (it[at] + 1).toByte() })

    @Test
    fun aFileIsReadyAndACopyOfItIsItsContent() = runBlocking {
        val file = saved()
        val target = TestTarget()

        assertEquals(FileState.READY, stateOf(file))
        assertEquals(CopyResult.SAVED, reader.saveCopy(file.id, file.size, target))
        assertArrayEquals(CONTENT, target.written.toByteArray())
    }

    /** What a copy wrote before it failed is not encrypted: the user must hear that it is there. */
    @Test
    fun aCopyThatFailedAfterItOpenedItsDocumentSaysThatPartOfItMayBeThere() = runBlocking {
        val file = saved()
        val noStream = saved().also { records.store.remove(it.id) }

        assertEquals(CopyResult.FAILED_PART_LEFT, reader.saveCopy(file.id, file.size, TestTarget(failWrite = true, startsEmpty = false)))
        assertEquals("Not opened, and not empty", CopyResult.FAILED, reader.saveCopy(noStream.id, noStream.size, TestTarget(startsEmpty = false)))
        assertEquals("Android made it for this copy", CopyResult.FAILED_PART_LEFT, reader.saveCopy(noStream.id, noStream.size, TestTarget()))
    }

    @Test
    fun aFileWithNoStreamOrNoRecordIsNotOnThisPhone() {
        val noStream = saved().also { records.store.remove(it.id) }
        val noRecord = saved().also { records.saved -= it.id }

        assertEquals(FileState.NOT_ON_PHONE, stateOf(noStream))
        assertEquals(FileState.NOT_ON_PHONE, stateOf(noRecord))
        assertThrows(FileNotFoundException::class.java) { runBlocking { reader.open(noRecord.id) } }
    }

    @Test
    fun aStreamOfAnotherLengthOrADamagedKeyIsDamage() {
        val cut = saved().also { file -> records.store.stream(file.id).let { it.writeBytes(it.readBytes().dropLast(1).toByteArray()) } }
        val damagedKey = saved().also { file -> records.saved[file.id] = file.wrappedKey.copyOf().also { it[60] = (it[60] + 1).toByte() } }

        assertEquals(FileState.DAMAGED, stateOf(cut))
        assertEquals(FileState.DAMAGED, stateOf(damagedKey))
    }

    @Test
    fun damageThatAReadMeetsStaysUntilAnotherStreamMovesIn() = runBlocking {
        val file = saved()
        val stream = records.store.stream(file.id)
        val whole = stream.readBytes()
        stream.change(stream.length().toInt() - 5)
        assertEquals("Its length says nothing of it", FileState.READY, stateOf(file))

        assertThrows(BlobException::class.java) { runBlocking { reader.open(file.id).use { it.readBytes() } } }
        assertEquals(FileState.DAMAGED, stateOf(file))
        assertEquals(CopyResult.DAMAGED_PART_LEFT, reader.saveCopy(file.id, file.size, TestTarget()))
        assertEquals(CopyResult.DAMAGED_PART_LEFT, reader.saveCopy(file.id, file.size, TestTarget(startsEmpty = false)))

        stream.writeBytes(whole)
        reader.streamMovedIn(file.id)
        assertEquals(1L, reader.streamsMovedIn.value)
        assertEquals(FileState.READY, stateOf(file))
    }

    /** An app with large files shows how far a copy is, and lets the user stop it. What it wrote is not encrypted, and stays. */
    @Test
    fun aCopySaysHowFarItIsAndCanBeStoppedThere() {
        val content = ByteArray(300_000) { (it % 251).toByte() }
        val file = saved(content)
        val seen = mutableListOf<Long>()
        assertEquals(CopyResult.SAVED, runBlocking { reader.saveCopy(file.id, file.size, TestTarget()) { seen += it } })
        assertEquals(content.size.toLong(), seen.last())
        assertEquals(seen.sorted().distinct(), seen)
        assertTrue("$seen", seen.size > 2)

        val stopped = TestTarget()
        assertThrows(CancellationException::class.java) {
            runBlocking { reader.saveCopy(file.id, file.size, stopped) { if (it > 100_000) throw CancellationException("Stop") } }
        }
        val part = stopped.written.toByteArray()
        assertTrue("${part.size}", part.size in 100_001 until content.size)
        assertArrayEquals(content.copyOf(part.size), part)
        assertEquals("The next copy", CopyResult.SAVED, runBlocking { reader.saveCopy(file.id, file.size, TestTarget()) })
    }

    @Test
    fun aStreamWhoseFirstBytesAreDamagedIsClosedAndDamagedFromThen() {
        val file = saved()
        records.store.stream(file.id).change(at = 0)
        var closed = false
        val watched = StreamReader(records, keys.crypto, usable, Dispatchers.IO) { stream ->
            object : FileInputStream(stream) {
                override fun close() {
                    closed = true
                    super.close()
                }
            }
        }
        assertEquals("Its length says nothing of it", FileState.READY, runBlocking { watched.stateOf(file.id, file.size) })

        assertThrows(BlobException::class.java) { runBlocking { watched.open(file.id) } }

        assertTrue(closed)
        assertEquals(FileState.DAMAGED, runBlocking { watched.stateOf(file.id, file.size) })
    }

    /** The caller never gets such a stream, so it cannot close it. */
    @Test
    fun aStreamWhoseCallerGoesWhileItOpensIsClosed() = runBlocking {
        val file = saved()
        val opens = CountDownLatch(1)
        val hold = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val reader = StreamReader(records, keys.crypto, usable, Dispatchers.IO) { stream ->
            opens.countDown()
            hold.await()
            object : FileInputStream(stream) {
                override fun close() {
                    super.close()
                    closed.countDown()
                }
            }
        }
        val opening = async(Dispatchers.IO) { reader.open(file.id) }
        assertTrue(opens.await(30, TimeUnit.SECONDS))
        opening.cancel()
        hold.countDown()
        opening.join()

        assertEquals("It is closed before the caller is told", 0, closed.count)
    }

    /** The words of a damaged file ask to remove it. While the user can still put the keys right, no file may say so. */
    @Test
    fun whileAKeysetFileIsDamagedNoFileCountsAsDamagedOrLost() {
        val before = saved()
        damageKeyset("file-key")
        assertEquals("With no recovery key yet", FileState.KEYS_NOT_USABLE, stateOf(before))
    }

    @Test
    fun aFileThatWaitsForTheMoveOfItsKeyIsNotLostWhileTheOldKeysetIsDamaged() {
        val before = saved()
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        val after = saved()
        assertEquals(FileState.READY, stateOf(before))

        damageKeyset("file-key-old")

        assertEquals(FileState.KEYS_NOT_USABLE, stateOf(before))
        assertEquals("The key of the recovery key opens it", FileState.READY, stateOf(after))
    }

    @Test
    fun aFileWhoseKeyNeedsAnotherRecoveryKeyNoLongerOpens() {
        val file = saved()
        val others = SoftwareKeysApp(File(folder, "other-keys"), AppName.of("test")).crypto
        others.setup.storeDerivedKeys(others.setup.createRecoveryKey())
        records.saved[file.id] = others.files.wrap(file.id, others.files.newFileKey())
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())

        assertEquals(FileState.NO_LONGER_OPENS, stateOf(file))
    }

    /**
     * Damages the keyset file [name] while no key is in memory, as in an app that is not running. An app that still
     * holds the key would store it again.
     */
    private fun damageKeyset(name: String) {
        keys.crypto.onScreenOff()
        File(keysFolder, name).run { change(readBytes().size - 3) }
    }

    private companion object {
        val CONTENT = ByteArray(70_000) { (it % 251).toByte() }
    }
}
