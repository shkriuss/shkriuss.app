package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A new file of any kind, encrypted into its stream before its record exists, with real keys. */
@RunWith(RobolectricTestRunner::class)
class NewFileWriterTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val keys by lazy { SoftwareKeysApp(File(folder, "shk-keys"), AppName.of("test")) }
    private val records by lazy { TestRecords() }
    private val usable = MutableStateFlow(true)
    private val fileKeys = Mutex()
    private val writer by lazy { NewFileWriter(records, keys.crypto.files, usable, fileKeys) }
    private val reader by lazy { StreamReader(records, keys.crypto, usable, Dispatchers.IO) }

    private fun read(id: String): ByteArray = runBlocking { reader.open(id).use { it.readBytes() } }

    /** No stream, no part, no `id` and no key is left of a file that was not kept. */
    private fun assertNothingIsLeft() {
        assertEquals(emptyList<File>(), records.store.list())
        assertFalse(records.hasNewFiles())
        assertTrue(records.held.isEmpty())
        assertFalse("The next file can be written", fileKeys.isLocked)
    }

    @Test
    fun aFileIsStoredEncryptedWithItsLengthAndReadsBackAsItWas() {
        // Nothing, one byte, and more than one segment of the stream, in writes of other sizes than the segments.
        listOf(0, 1, 2_400, 200_000).forEach { size ->
            val content = ByteArray(size) { (it % 251).toByte() }

            val written = runBlocking {
                writer.write { output ->
                    content.take(10).forEach { output.write(it.toInt()) }
                    content.drop(10).chunked(7_000).forEach { output.write(it.toByteArray()) }
                }
            }

            val file = (written as FileWritten.Kept).file
            assertEquals(size.toLong(), file.size)
            assertSame(file, records.held[file.id])
            assertTrue("Its `id` stays reserved until its record is written or it is dropped", file.id in records.reserved)
            assertTrue(records.store.isWhole(file.id, file.size))
            assertEquals(StreamLength.of(size.toLong()), records.store.stream(file.id).length())
            assertFalse(records.store.part(file.id).exists())
            assertArrayEquals(content, read(file.id))
        }
    }

    @Test
    fun aFileWhoseContentCannotBeWrittenLeavesNothing() = runBlocking {
        val written = writer.write { output ->
            output.write(ByteArray(100_000))
            throw IOException("The phone is full")
        }

        assertSame(FileWritten.NotStored, written)
        assertNothingIsLeft()
    }

    /** What an app writes may come from another app, whose provider fails in its own way. */
    @Test
    fun aFileWhoseContentFailsInAnyOtherWayLeavesNothingEither() {
        val thrown = assertThrows(SecurityException::class.java) {
            runBlocking {
                writer.write { output ->
                    output.write(ByteArray(100_000))
                    throw SecurityException("The provider took the grant away")
                }
            }
        }

        assertEquals("The provider took the grant away", thrown.message)
        assertNothingIsLeft()
    }

    @Test
    fun noFolderForTheStreamsStoresNothing() = runBlocking {
        val blocked = TestRecords().apply { store.folder.writeBytes(byteArrayOf(1)) }

        val written = NewFileWriter(blocked, keys.crypto.files, usable, fileKeys).write { it.write(1) }

        assertSame(FileWritten.NotStored, written)
        assertFalse(blocked.hasNewFiles())
    }

    @Test
    fun aLockedAppMakesNoKeyAndReservesNothing() = runBlocking {
        usable.value = false
        var asked = false

        val written = writer.write { asked = true }

        assertSame(FileWritten.Locked, written)
        assertFalse("The content is not asked for", asked)
        assertNothingIsLeft()
    }

    /** The app lock takes the keys away first, and closes the gate after that. */
    @Test
    fun keysThatGoJustBeforeTheKeyIsWrappedAreALockIfTheGateClosesAndAFailureIfItDoesNot() = runBlocking {
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        keys.phoneLocked = true
        var looks = 0
        val closing = flow { emit(looks++ == 0) }

        assertSame(FileWritten.Locked, NewFileWriter(records, keys.crypto.files, closing, fileKeys).write { it.write(1) })
        assertNothingIsLeft()
        assertSame(FileWritten.KeysNotUsable, writer.write { it.write(1) })
        assertNothingIsLeft()
    }

    /** The key of the file is wrapped and no record says so: the end of the move would delete what opens it. */
    @Test
    fun theLockOfTheFileKeysIsHeldFromTheKeyToTheStream() = runBlocking {
        val held = mutableListOf<Boolean>()

        writer.write { output ->
            held += fileKeys.isLocked
            output.write(1)
        }

        assertEquals(listOf(true), held)
        assertFalse(fileKeys.isLocked)
    }

    /** An app can look into a file before it keeps it. The app may lock while the file is written: the look needs no key but that of the file. */
    @Test
    fun theWholeFileCanBeReadBeforeItGetsItsName() = runBlocking {
        listOf(0, 1, 2_400_000).forEach { size ->
            val content = ByteArray(size) { (it % 251).toByte() }
            usable.value = true
            var looks = 0

            val written = writer.write(
                look = { new ->
                    looks++
                    assertEquals(size.toLong(), new.size)
                    val read = ByteArray(size + 10)
                    new.open().use { assertEquals(if (size == 0) -1 else size, it.readAt(0, read, 0, read.size)) }
                    assertArrayEquals(content, read.copyOf(size))
                    assertEquals("It is still a part", listOf("part"), records.store.list()?.map { it.extension })
                    assertTrue("The move of the file keys waits", fileKeys.isLocked)
                },
                content = { output ->
                    usable.value = false
                    output.write(content)
                },
            )

            val file = (written as FileWritten.Kept).file
            assertEquals(1, looks)
            usable.value = true
            assertArrayEquals(content, read(file.id))
            records.save(file)
            assertTrue(records.store.remove(file.id))
        }
    }

    @Test
    fun aLookThatFailsLeavesNothing() {
        val thrown = assertThrows(IllegalStateException::class.java) {
            runBlocking { writer.write(look = { error("It is not needed") }) { it.write(1) } }
        }
        assertEquals("It is not needed", thrown.message)
        assertNothingIsLeft()

        val unreadable = runBlocking { writer.write(look = { throw IOException("The storage fails") }) { it.write(1) } }
        assertSame(FileWritten.NotStored, unreadable)
        assertNothingIsLeft()
    }

    /** What was just written does not come back as it was: the storage fails. */
    @Test
    fun aPartThatIsDamagedCannotBeReadAndIsClosed() {
        val content = ByteArray(2_400_000)
        val written = runBlocking {
            writer.write(
                look = { new ->
                    val part = checkNotNull(records.store.list()).single()
                    part.writeBytes(part.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
                    val open = openFiles(part)
                    val failed = assertThrows(BlobException::class.java) { new.open() }
                    assertEquals("It does not stay open", open, openFiles(part))
                    throw failed
                },
                content = { it.write(content) },
            )
        }
        assertSame(FileWritten.NotStored, written)
        assertNothingIsLeft()
    }

    /** How often this process has [file] open. */
    private fun openFiles(file: File): Int = File("/proc/self/fd").listFiles().orEmpty().count { it.canonicalFile == file.canonicalFile }

    @Test
    fun aFileWhoseCallerGoesOnceItsKeyIsMadeIsFinishedAndKept() = runBlocking {
        val writing = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()

        val caller = async(Dispatchers.IO) {
            writer.write { output ->
                writing.complete(Unit)
                runBlocking { goOn.await() }
                output.write(7)
            }
        }
        writing.await()
        caller.cancel()
        goOn.complete(Unit)
        caller.cancelAndJoin()

        val file = records.held.values.single()
        assertArrayEquals(byteArrayOf(7), read(file.id))
        assertTrue(records.hasNewFiles())
    }
}
