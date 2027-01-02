package app.shkriuss.feature.drive

import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.drive.data.DriveDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** **Save a copy**, and the state of each file that shows (docs/apps/drive/spec.md, "Saving a copy" and "Files that cannot be opened"). */
@RunWith(RobolectricTestRunner::class)
class DriveCopiesTest {
    private val database = memoryDatabase()
    private val keys = SoftwareKeysApp(File(context.filesDir, "keys"), DriveServices.APP_NAME)
    private val services = DriveServices(
        context,
        DriveDatabase.file(context),
        database,
        TestClock(),
        TestIdSource(),
        keys.crypto,
        MutableStateFlow(true),
        Dispatchers.IO,
    )
    private val copies = services.copies
    private val states = services.states
    private val message get() = services.snackbars.current
    private val watching = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        services.onScreen(true)
    }

    @After
    fun close() {
        watching.end()
        services.scope.end()
        database.close()
    }

    /** Large enough for several writes. */
    private val content = ByteArray(300_000) { it.toByte() }

    /** Adds a file with [content], and returns its `id`. */
    private fun file(name: String = "a.pdf", content: ByteArray = this.content): String {
        services.adds.add(FilesPicked(listOf(Picked(name, content))), FIRST_LEVEL)
        message.await { it is DriveMessage.FilesAdded }
        services.snackbars.gone(DriveMessage.FilesAdded(1))
        return services.repository.folder(FIRST_LEVEL).now()!!.files.single { it.name == name }.id
    }

    private fun streamOf(id: String): File = services.repository.files.store.stream(id)

    /** The document that the user chose. It takes the first bytes, and the rest once it [goesOn]. */
    private class Document(isHeld: Boolean = false, private val fails: Boolean = false, private val isEmpty: Boolean = true) : CopyTarget {
        val goesOn = CountDownLatch(if (isHeld) 1 else 0)
        val written = ByteArrayOutputStream()

        @Volatile
        var isOpen = false

        /** True once it holds the copy up. */
        @Volatile
        var holds = false

        override fun open(): OutputStream {
            isOpen = true
            return object : OutputStream() {
                override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    if (written.size() > 0) {
                        holds = true
                        check(goesOn.await(60, TimeUnit.SECONDS))
                    }
                    if (fails) throw IOException("The storage app went away")
                    written.write(bytes, offset, length)
                }
            }
        }

        override fun isEmpty(): Boolean = isEmpty
    }

    private fun save(id: String, target: CopyTarget, size: Long = content.size.toLong()) = copies.save(id, size, target)

    private fun said(): CopyResult = (message.await { it is DriveMessage.Copied } as DriveMessage.Copied).result.also {
        assertNull("The dialog is gone", copies.state.value)
        services.snackbars.gone(DriveMessage.Copied(it))
    }

    @Test
    fun aCopyHoldsTheFileAndShowsItsPercent() {
        val id = file()
        val document = Document(isHeld = true)
        save(id, document)
        assertNotNull("The dialog is there at once", copies.state.value)
        val percent = checkNotNull(copies.state.await { it != null && it.percent > 0 }).percent
        assertTrue("$percent", percent in 1..99)
        document.goesOn.countDown()
        assertEquals(CopyResult.SAVED, said())
        assertArrayEquals(content, document.written.toByteArray())
    }

    @Test
    fun anEmptyFileIsCopiedToo() {
        val id = file(content = ByteArray(0))
        val document = Document()
        save(id, document, size = 0)
        assertEquals(CopyResult.SAVED, said())
        assertTrue(document.isOpen)
    }

    @Test
    fun aSecondCopyWhileOneIsSavedDoesNothing() {
        val id = file()
        val first = Document(isHeld = true)
        val second = Document()
        save(id, first)
        save(id, second)
        first.goesOn.countDown()
        assertEquals(CopyResult.SAVED, said())
        stays { !second.isOpen }
    }

    @Test
    fun stopEndsItAtOnceAndSaysWhatMayBeLeft() {
        val id = file()
        val document = Document(isHeld = true)
        save(id, document)
        eventually { document.holds }
        copies.stop()
        assertNull("Also while the storage app does not answer", copies.state.value)
        assertEquals(DriveMessage.CopyStopped, message.value)
        // A second press, and the answer of the storage app, say nothing more.
        copies.stop()
        document.goesOn.countDown()
        stays { message.value == DriveMessage.CopyStopped }
        assertTrue("It did not go on to the end", document.written.size() < content.size)
    }

    /** A storage app that hangs holds up the next copy, which has a Stop of its own. */
    @Test
    fun theNextCopyWaitsForTheStoppedOne() {
        val id = file()
        val first = Document(isHeld = true)
        save(id, first)
        eventually { first.holds }
        copies.stop()
        services.snackbars.gone(DriveMessage.CopyStopped)

        val second = Document()
        save(id, second)
        stays { !second.isOpen && copies.state.value?.percent == 0 }
        copies.stop()
        assertEquals(DriveMessage.CopyStopped, message.value)
        services.snackbars.gone(DriveMessage.CopyStopped)

        val third = Document()
        save(id, third)
        stays { !third.isOpen && copies.state.value?.percent == 0 }
        first.goesOn.countDown()
        assertEquals(CopyResult.SAVED, said())
        assertArrayEquals(content, third.written.toByteArray())
        assertTrue("To open it would cut off what the document held", !second.isOpen)
    }

    @Test
    fun aStorageAppThatFailsSaysSo() {
        save(file(), Document(fails = true))
        assertEquals(CopyResult.FAILED_PART_LEFT, said())
    }

    /** The state that the row of the file [id] shows, and each later one. */
    private fun rowOf(id: String, size: Long = content.size.toLong()): MutableStateFlow<FileStateNow?> = MutableStateFlow<FileStateNow?>(null).also { row ->
        watching.launch { states.of(id, size).collect { row.value = it } }
    }

    /** What a copy saved before the damage was worth something, so a second one may be made, elsewhere. */
    @Test
    fun aFileThatACopyFindsDamagedSaysSoAndKeepsSaveACopy() {
        val id = file()
        val row = rowOf(id)
        row.await { it == FileStateNow(FileState.READY, canCopy = true) }
        val bytes = streamOf(id).readBytes()
        streamOf(id).writeBytes(bytes.also { it[it.lastIndex] = (it.last() + 1).toByte() })
        save(id, Document())
        assertEquals(CopyResult.DAMAGED_PART_LEFT, said())
        row.await { it == FileStateNow(FileState.DAMAGED, canCopy = true) }
    }

    @Test
    fun aFileThatCannotBeOpenedOffersNoCopy() {
        val cut = file("cut.pdf")
        val gone = file("gone.pdf")
        streamOf(cut).writeBytes(ByteArray(10))
        streamOf(gone).delete()
        rowOf(cut).await { it == FileStateNow(FileState.DAMAGED, canCopy = false) }
        rowOf(gone).await { it == FileStateNow(FileState.NOT_ON_PHONE, canCopy = false) }
    }

    /** Sync and a restore bring a stream later, and the keys can come back while Drive is away. */
    @Test
    fun aRowFollowsItsFile() {
        val id = file()
        val stream = streamOf(id)
        val away = File(context.cacheDir, "away")
        check(stream.renameTo(away))
        val row = rowOf(id)
        row.await { it?.state == FileState.NOT_ON_PHONE }
        check(away.renameTo(stream))
        stays { row.value?.state == FileState.NOT_ON_PHONE }
        states.lookAgain()
        row.await { it?.state == FileState.READY }

        check(stream.renameTo(away))
        states.lookAgain()
        row.await { it?.state == FileState.NOT_ON_PHONE }
        check(away.renameTo(stream))
        services.reader.streamMovedIn(id)
        row.await { it?.state == FileState.READY }
    }

    /** The list itself says that the database cannot be read. */
    @Test
    fun aStateThatCannotBeReadIsNoState() {
        val id = file()
        database.sql("ALTER TABLE file RENAME TO file_away")
        val row = rowOf(id)
        stays { row.value == null }
        database.sql("ALTER TABLE file_away RENAME TO file")
        states.lookAgain()
        row.await { it?.state == FileState.READY }
    }

    /** A row that shows before the app lock is open waits, and asks nothing of the keys. */
    @Test
    fun noStateIsKnownWhileDriveIsAway() {
        val id = file()
        services.onScreen(false)
        val seen = CopyOnWriteArrayList<FileStateNow>()
        watching.launch { states.of(id, content.size.toLong()).collect(seen::add) }
        stays { seen.isEmpty() }
        services.onScreen(true)
        assertEquals(FileState.READY, runBlocking { states.of(id, content.size.toLong()).first() }.state)
        eventually { seen.size == 1 }
    }
}
