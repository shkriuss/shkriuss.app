package app.shkriuss.feature.drive

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What Drive answers `core/photos` about its files: their keys, their streams, and the new seals of the file key move (docs/apps/drive/spec.md, "Before the recovery key"). */
@RunWith(RobolectricTestRunner::class)
class DriveFilesTest {
    private val drive = TestDrive()
    private val files = drive.repository.files
    private val otherKey = WRAPPED_KEY.copyOf().also { it[it.lastIndex] = 99 }

    @After
    fun close() = drive.close()

    private fun toTrash(id: String) = runBlocking { checkNotNull(drive.repository.moveToTrash(listOf(id))) }

    private fun erase(id: String) = runBlocking { drive.repository.erase(setOf(id)) }

    private fun keyOf(id: String): ByteArray? = runBlocking { files.wrappedKeyOf(id) }

    @Test
    fun theKeyOfAFileIsThereUntilItIsErased() {
        val adding = drive.newFile()
        assertArrayEquals("Before its record is written", WRAPPED_KEY, keyOf(adding.id))
        val id = drive.file("a.pdf")
        toTrash(id)
        assertArrayEquals("In the trash too", WRAPPED_KEY, keyOf(id))
        erase(id)
        assertNull(keyOf(id))
        assertNull(keyOf(idOf(1)))
    }

    @Test
    fun aBackupHoldsTheFilesOfTheTrashTooAndNoErasedOne() {
        val shown = drive.file("a.pdf", size = 1)
        val trashed = drive.file("b.pdf", size = 2).also(::toTrash)
        drive.file("c.pdf", size = 3).also { toTrash(it) }.also(::erase)
        drive.newFile()
        assertEquals(setOf(shown to 1L, trashed to 2L), runBlocking { files.filesOfABackup() }.map { it.id to it.size }.toSet())
    }

    @Test
    fun theKeysComeInPagesWithThoseOfTheTrash() {
        val ids = List(5) { drive.file("$it.pdf") }.sorted()
        toTrash(ids[1])
        toTrash(ids[3])
        erase(ids[3])
        fun after(id: String) = runBlocking { files.fileKeysAfter(id, limit = 2) }.map { it.id }
        assertEquals(listOf(ids[0], ids[1]), after(""))
        assertEquals(listOf(ids[2], ids[4]), after(ids[1]))
        assertEquals(emptyList<String>(), after(ids[4]))
    }

    /** A new seal is no edit: it changes nothing that a later restore compares. */
    @Test
    fun aNewSealChangesOnlyTheKeyAndTheChangeNumber() {
        val id = drive.file("a.pdf")
        toTrash(id)
        val before = drive.fileRow(id)
        drive.clock.advanceBy(5)
        fun seal(mayGoOn: Boolean = true, isNeeded: Boolean = true) = runBlocking {
            files.sealAgain(id, { mayGoOn }, { isNeeded }) { sealed, key ->
                assertEquals(id, sealed)
                assertArrayEquals(WRAPPED_KEY, key)
                otherKey
            }
        }
        assertFalse(seal(mayGoOn = false))
        assertTrue(seal(isNeeded = false))
        assertEquals(before, drive.fileRow(id))
        assertTrue(seal())
        val after = drive.fileRow(id)
        assertEquals(before.copy(wrappedKey = otherKey, changeNumber = after.changeNumber), after)
        assertTrue(after.changeNumber > before.changeNumber)
    }

    @Test
    fun aWipedFileGetsNoNewSeal() {
        val id = drive.file("a.pdf")
        toTrash(id)
        erase(id)
        val before = drive.fileRow(id)
        assertTrue(runBlocking { files.sealAgain(id, { true }, { true }) { _, _ -> otherKey } })
        assertEquals(before, drive.fileRow(id))
    }

    /** A restore can bring an erased file back right before its stream goes. */
    @Test
    fun theStreamOfAFileThatIsThereStays() {
        val kept = drive.file("kept.pdf")
        val erased = drive.newFile().also { files.recordWritten(it) }.id
        runBlocking { files.removeStreamsOf(listOf(kept, erased)) }
        assertEquals(setOf(kept), drive.streams())
    }

    /** The move ends only once the new seals are on the storage. */
    @Test
    fun theNewSealsAreFlushed() {
        assertTrue(runBlocking { files.flushWrites() })
        drive.isCut = { false }
        assertFalse(runBlocking { files.flushWrites() })
    }
}
