package app.shkriuss.feature.drive

import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.drive.data.DriveDatabase
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The text of a file (docs/apps/drive/spec.md, "A file"). */
@RunWith(RobolectricTestRunner::class)
class TextFilesTest {
    private val database = memoryDatabase()
    private val keys = SoftwareKeysApp(File(context.filesDir, "keys"), DriveServices.APP_NAME)

    /** How often the stream of a file was opened. */
    private val opened = AtomicInteger()

    /** What a file's stream is read from. */
    private var openStream: (File) -> InputStream = ::FileInputStream
    private val services = DriveServices(
        context,
        DriveDatabase.file(context),
        database,
        TestClock(),
        TestIdSource(),
        keys.crypto,
        MutableStateFlow(true),
        Dispatchers.IO,
        openStream = { file ->
            opened.incrementAndGet()
            openStream(file)
        },
    )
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

    /** Large enough for several reads. Each line says which one it is. */
    private val content = (1..30_000).joinToString("\n") { "Line $it" }.toByteArray()

    /** Adds a file with [content], and returns its `id`. */
    private fun file(content: ByteArray = this.content): String {
        services.adds.add(FilesPicked(listOf(Picked("a.txt", content))), FIRST_LEVEL)
        services.snackbars.current.await { it is DriveMessage.FilesAdded }
        services.snackbars.gone(DriveMessage.FilesAdded(1))
        return services.repository.folder(FIRST_LEVEL).now()!!.files.single().id
    }

    private fun streamOf(id: String): File = services.repository.files.store.stream(id)

    /** Changes the byte [place] of the stream of the file [id]. */
    private fun damage(id: String, place: (length: Int) -> Int = { it / 2 }) {
        val bytes = streamOf(id).readBytes()
        bytes[place(bytes.size)]++
        streamOf(id).writeBytes(bytes)
    }

    /** What the view of the file [id] shows, and each later one. */
    private fun viewOf(id: String, size: Int = content.size): MutableStateFlow<FileText?> = MutableStateFlow<FileText?>(null).also { view ->
        watching.launch { services.texts.of(id, size.toLong()).collect { view.value = it } }
    }

    private fun MutableStateFlow<FileText?>.shown(): FileText.Shown = await { it is FileText.Shown } as FileText.Shown

    private val FileText.Shown.lines: List<String> get() = List(pieces.count) { pieces[it] }

    private fun stateOf(id: String): FileStateNow = runBlocking { services.states.of(id, content.size.toLong()).first() }

    @Test
    fun aTextIsReadAsUtf8() {
        val content = "Grüße\r\nשלום 🙂\n".toByteArray() + 0xFF.toByte() + "end".toByteArray()
        val shown = viewOf(file(content), content.size).shown()
        assertEquals(listOf("Grüße", "שלום 🙂", "\uFFFDend"), shown.lines)
    }

    @Test
    fun anEmptyTextHasNoLines() {
        assertEquals(emptyList<String>(), viewOf(file(ByteArray(0)), 0).shown().lines)
    }

    @Test
    fun aTextOfTheLimitShowsAndALargerOneIsNotRead() {
        val most = DriveLimits.MOST_BYTES_OF_A_TEXT.toInt()
        val content = ByteArray(most) { 'a'.code.toByte() }
        val id = file(content)
        assertEquals(most, viewOf(id, most).shown().lines.sumOf { it.length })
        opened.set(0)
        viewOf(id, most + 1).await { it == FileText.TooLarge }
        assertEquals(0, opened.get())
    }

    /** Nothing shows before its segment was checked, and such a text is one segment. */
    @Test
    fun ofADamagedTextNothingShows() {
        val id = file()
        damage(id)
        opened.set(0)
        val seen = CopyOnWriteArrayList<FileText?>()
        watching.launch { services.texts.of(id, content.size.toLong()).collect(seen::add) }
        eventually { stateOf(id) == FileStateNow(FileState.DAMAGED, canCopy = true) }
        stays { seen.none { it is FileText.Shown } }
        assertEquals("It is read once", 1, opened.get())
    }

    /** The first bytes of a stream are checked when it is opened. */
    @Test
    fun aTextWhoseStreamDoesNotOpenSaysWhy() {
        val id = file()
        val row = MutableStateFlow<FileStateNow?>(null)
        watching.launch { services.states.of(id, content.size.toLong()).collect { row.value = it } }
        row.await { it?.state == FileState.READY }
        damage(id) { 0 }
        viewOf(id)
        row.await { it?.state == FileState.DAMAGED }
    }

    /** A restore brings a whole stream for a damaged one, and one for a file that is not on this phone. */
    @Test
    fun aStreamThatMovesInIsRead() {
        val id = file()
        val whole = streamOf(id).readBytes()
        damage(id)
        val view = MutableStateFlow<FileText?>(null)
        val loads = AtomicInteger()
        watching.launch {
            services.texts.of(id, content.size.toLong()).collect {
                view.value = it
                if (it == null) loads.incrementAndGet()
            }
        }
        // Once while it was read, and once when the view itself was told of the damage. Before that, a whole stream is no news to it.
        eventually { loads.get() == 2 }
        streamOf(id).writeBytes(whole)
        services.reader.streamMovedIn(id)
        view.shown()

        check(streamOf(id).delete())
        services.states.lookAgain()
        view.await { it == null }
        stays { view.value == null }
        streamOf(id).writeBytes(whole)
        services.reader.streamMovedIn(id)
        view.shown()
    }

    /** "Showing a file without writing it out", point 2 in docs/architecture/large-files.md. */
    @Test
    fun theTextIsDroppedWhileDriveIsAwayAndReadAgain() {
        val view = viewOf(file())
        val shown = view.shown()
        services.onScreen(false)
        view.await { it == null }
        eventually { shown.lines.all(String::isEmpty) }
        services.onScreen(true)
        assertEquals("Line 1", view.shown().pieces[0])
    }

    /** "Tests", point 10 in docs/architecture/large-files.md. */
    @Test
    fun nothingOfTheTextIsWrittenToThePhone() {
        viewOf(file()).shown()
        val files = context.dataDir.walk().filter { it.isFile }.toList()
        assertTrue("$files", files.any { it.length() > content.size })
        for (file in files) assertFalse("$file", file.readBytes().toString(Charsets.ISO_8859_1).contains("Line 100"))
    }

    /** A fault of the storage can pass: it is no damage. */
    @Test
    fun aTextThatCannotBeReadSaysSo() {
        val id = file(content)
        openStream = { throw IOException("The storage does not answer") }
        viewOf(id).await { it == FileText.CannotShow }
        openStream = { file ->
            object : FilterInputStream(FileInputStream(file)) {
                private var read = 0

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (read > 100_000) throw IOException("The storage does not answer")
                    return super.read(buffer, offset, length).also { read += it }
                }
            }
        }
        viewOf(id).await { it == FileText.CannotShow }
        assertEquals(FileStateNow(FileState.READY, canCopy = true), stateOf(id))
        openStream = ::FileInputStream
        viewOf(id).shown()
    }
}
