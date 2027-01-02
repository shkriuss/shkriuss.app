package app.shkriuss.feature.drive

import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.Adding
import app.shkriuss.core.photos.files.FileAdds
import app.shkriuss.core.photos.files.FileTypes
import app.shkriuss.core.photos.files.FilesOnPhone
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.photos.files.NotAdded
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.feature.drive.data.FileHead
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What Drive answers about the files that are added, with real keys
 * (docs/apps/drive/spec.md, "Adding files"). The user may delete the
 * originals once Drive says that they were added. The line of adding
 * itself, **Stop** and the stop of an app are tested in `core/photos`.
 */
@RunWith(RobolectricTestRunner::class)
class DriveAddsTest {
    private val drive = TestDrive()
    private val files = drive.repository.files
    private val keys = SoftwareKeysApp(File(context.filesDir, "keys"), DriveServices.APP_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isUsable = MutableStateFlow(true)
    private val told = CopyOnWriteArrayList<Int>()
    private val adds = FileAdds(
        DriveAdds(drive.repository, noName = { "File" }, typeOfEnding = { ending -> "text/plain".takeIf { ending == "txt" } }),
        PickedFileWriter(files, keys.crypto.files, isUsable, Mutex(), Dispatchers.IO, mostBytes = 1_000, keepFree = 0),
        FilesOnPhone(context.getSharedPreferences(DriveOnPhone.FILE, 0)),
        isUsable,
        scope,
        Dispatchers.IO,
        allAdded = { added, _ -> told += added },
        ended = {},
        wait = {},
    )

    @After
    fun close() {
        scope.end()
        drive.close()
    }

    /** Adds [picked] to the folder [folderId], and returns the line once that ended. */
    private fun add(vararg picked: Picked, folderId: String = FIRST_LEVEL): Adding? {
        adds.add(FilesPicked(picked.toList()), folderId)
        eventually({ "${adds.state.value}" }) { !adds.isBusy }
        return adds.state.value
    }

    private fun shownFiles(folderId: String = FIRST_LEVEL): List<FileHead> = checkNotNull(drive.repository.folder(folderId).now()).files

    @Test
    fun theFilesComeIntoTheOpenFolderInTheirOrder() {
        val trips = drive.folder("Trips")
        drive.clock.stepEachRead = 1
        assertNull(add(Picked("b.pdf", byteArrayOf(1, 2, 3)), Picked("a.pdf"), Picked("B.PDF"), folderId = trips))
        eventually { told == listOf(3) }

        val added = shownFiles(trips).sortedBy { it.createdAt }
        assertEquals(listOf("b.pdf", "a.pdf", "B (2).PDF"), added.map { it.name })
        val reader = StreamReader(files, keys.crypto, isUsable, Dispatchers.IO)
        assertArrayEquals(byteArrayOf(1, 2, 3), runBlocking { reader.open(added.first().id).use { it.readBytes() } })
        assertEquals("Flushed before Drive says so", 1, drive.cuts)
        assertFalse(files.hasNewFiles())
    }

    @Test
    fun whatThePickerSaysBecomesTheRecord() {
        fun recordOf(facts: PickedFacts): List<Any?> {
            val before = shownFiles().map { it.id }
            assertNull(add(Picked(facts)))
            return shownFiles().single { it.id !in before }.let { listOf(it.name, it.mimeType, it.size, it.modifiedAt) }
        }
        assertEquals(listOf("a_b.txt", "image/png", 5L, 1_234L), recordOf(PickedFacts(" a/b.txt", "Image/PNG", 5, 1_234)))
        assertEquals(listOf("c.txt", "text/plain", 5L, null), recordOf(PickedFacts("c.txt", "application/octet-stream", null, 0)))
        assertEquals(listOf("File", FileTypes.ANY, 5L, null), recordOf(PickedFacts(modifiedAt = RecordTimes.LAST_MILLIS + 1)))
    }

    @Test
    fun aFileThatTheDatabaseRefusesLeavesNothing() {
        drive.database.refuseWrites("file")
        assertEquals(listOf(NotAdded("a.pdf", AddProblem.NOT_STORED)), add(Picked("a.pdf"))?.notAdded)
        assertFalse(files.hasNewFiles())
        assertEquals(emptySet<String>(), drive.streams())
    }

    /** Sync can fill Drive in that moment. */
    @Test
    fun aFileThatIsOneTooManyOnceItIsWrittenIsNotAdded() {
        drive.file("first.pdf")
        val picked = Picked(PickedFacts("a.pdf"), open = {
            drive.database.sql(COPIES_OF_THE_FIRST_FILE.format(DriveLimits.MOST_FILES - 1))
            ByteArrayInputStream(ByteArray(5))
        })
        assertEquals(listOf(NotAdded("a.pdf", AddProblem.TOO_MANY)), add(picked)?.notAdded)
        assertFalse(files.hasNewFiles())
        assertEquals("Only the stream of the first one", 1, drive.streams().size)
    }

    /** The user must keep the originals then. */
    @Test
    fun aDatabaseThatCannotBeFlushedIsSaid() {
        drive.isCut = { false }
        assertEquals(Adding(asked = 1, added = 1, isNotConfirmed = true), add(Picked("a.pdf")))
        assertEquals(emptyList<Int>(), told)
        assertEquals(listOf("a.pdf"), drive.names())
    }

    @Test
    fun withTooManyFilesNoneIsRead() {
        drive.file("a.pdf")
        fillDrive()
        val line = add(Picked(PickedFacts("more.pdf"), open = { error("It was read") }))
        assertEquals(listOf(NotAdded("more.pdf", AddProblem.TOO_MANY)), line?.notAdded)
    }

    private fun fillDrive() = drive.database.sql(
        "INSERT INTO file (id, createdAt, updatedAt, deletedAt, changeNumber, folderId, name, mimeType, size, modifiedAt, trashedAt, wrappedKey) " +
            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 49999) " +
            "SELECT 'x' || i, createdAt, updatedAt, deletedAt, 1000000 + i, folderId, name, mimeType, size, modifiedAt, trashedAt, wrappedKey FROM n, file",
    )
}
