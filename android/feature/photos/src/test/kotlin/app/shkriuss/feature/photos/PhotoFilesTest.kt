package app.shkriuss.feature.photos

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

/** What Photos answers `core/photos` about its photos: their keys, their streams, and the new seals of the file key move. */
@RunWith(RobolectricTestRunner::class)
class PhotoFilesTest {
    private val photos = TestPhotos()
    private val files = photos.repository.files
    private val otherKey = WRAPPED_KEY.copyOf().also { it[it.lastIndex] = 99 }

    @After
    fun close() = photos.close()

    private fun keyOf(id: String): ByteArray? = runBlocking { files.wrappedKeyOf(id) }

    private fun trashAndErase(id: String) {
        photos.trash(id)
        photos.erase(id)
    }

    @Test
    fun theKeyOfAPhotoIsThereUntilItIsErased() {
        assertArrayEquals("Before its record is written", WRAPPED_KEY, keyOf(photos.newFile().id))
        val id = photos.photo()
        photos.trash(id)
        assertArrayEquals("In the trash too", WRAPPED_KEY, keyOf(id))
        photos.erase(id)
        assertNull(keyOf(id))
        assertNull(keyOf(idOf(1)))
    }

    @Test
    fun aBackupHoldsThePhotosOfTheTrashTooAndNoErasedOne() {
        val shown = photos.photo(size = 1)
        val trashed = photos.photo(size = 2).also { photos.trash(it) }
        photos.photo(size = 3).also(::trashAndErase)
        photos.newFile()
        assertEquals(setOf(shown to 1L, trashed to 2L), runBlocking { files.filesOfABackup() }.map { it.id to it.size }.toSet())
    }

    @Test
    fun theKeysComeInPagesWithThoseOfTheTrash() {
        val ids = List(5) { photos.photo() }.sorted()
        photos.trash(ids[1])
        trashAndErase(ids[3])
        fun after(id: String) = runBlocking { files.fileKeysAfter(id, limit = 2) }.map { it.id }
        assertEquals(listOf(ids[0], ids[1]), after(""))
        assertEquals(listOf(ids[2], ids[4]), after(ids[1]))
        assertEquals(emptyList<String>(), after(ids[4]))
    }

    /** A new seal is no edit: it changes nothing that a later restore compares. */
    @Test
    fun aNewSealChangesOnlyTheKeyAndTheChangeNumber() {
        val id = photos.photo()
        photos.trash(id)
        val before = photos.row(id)
        photos.clock.advanceBy(5)
        fun seal(mayGoOn: Boolean = true, isNeeded: Boolean = true) = runBlocking {
            files.sealAgain(id, { mayGoOn }, { isNeeded }) { sealed, key ->
                assertEquals(id, sealed)
                assertArrayEquals(WRAPPED_KEY, key)
                otherKey
            }
        }
        assertFalse(seal(mayGoOn = false))
        assertTrue(seal(isNeeded = false))
        assertEquals(before, photos.row(id))
        assertTrue(seal())
        val after = photos.row(id)
        assertEquals(before.copy(wrappedKey = otherKey, changeNumber = after.changeNumber), after)
        assertTrue(after.changeNumber > before.changeNumber)
    }

    @Test
    fun aWipedPhotoGetsNoNewSeal() {
        val id = photos.photo().also(::trashAndErase)
        val before = photos.row(id)
        assertTrue(runBlocking { files.sealAgain(id, { true }, { true }) { _, _ -> otherKey } })
        assertEquals(before, photos.row(id))
    }

    /** A restore can bring an erased photo back right before its stream goes. */
    @Test
    fun theStreamOfAPhotoThatIsThereStays() {
        val kept = photos.photo()
        val trashed = photos.photo().also { photos.trash(it) }
        val erased = photos.newFile().also { files.recordWritten(it) }.id
        runBlocking { files.removeStreamsOf(listOf(kept, trashed, erased)) }
        assertEquals(setOf(kept, trashed), photos.streams())
    }

    /** The move ends only once the new seals are on the storage. */
    @Test
    fun theNewSealsAreFlushed() {
        assertTrue(runBlocking { files.flushWrites() })
        photos.isCut = { false }
        assertFalse(runBlocking { files.flushWrites() })
    }
}
