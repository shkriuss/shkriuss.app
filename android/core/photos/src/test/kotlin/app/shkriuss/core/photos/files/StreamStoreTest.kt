package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.StreamLength
import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The folder of the encrypted files of an app (docs/apps/meals/spec.md, "On this phone only"). */
class StreamStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val store by lazy { StreamStore(File(folder, "photos")) }

    @Test
    fun aStreamIsWrittenAsAPartAndRenamedWhenItIsFinished() {
        val writer = store.startPart("file-1")
        writer.output.write(byteArrayOf(1, 2, 3))
        assertTrue(store.part("file-1").isFile)
        assertFalse(store.has("file-1"))

        writer.finish()

        assertFalse(store.part("file-1").exists())
        assertArrayEquals(byteArrayOf(1, 2, 3), store.stream("file-1").readBytes())
        assertEquals(1L, store.changeCount)
    }

    @Test
    fun anAbandonedPartLeavesNothing() {
        val writer = store.startPart("file-1")
        writer.output.write(byteArrayOf(1, 2, 3))

        writer.abandon()

        assertFalse(store.part("file-1").exists())
        assertFalse(store.has("file-1"))
    }

    @Test
    fun aStreamIsWholeOnlyAtTheLengthOfItsSize() {
        store.folder.mkdirs()
        store.stream("file-1").writeBytes(ByteArray(StreamLength.of(2_400).toInt()))

        assertTrue(store.isWhole("file-1", 2_400))
        assertFalse(store.isWhole("file-1", 2_401))
        assertFalse(store.isWhole("file-2", 2_400))
    }

    @Test
    fun aSweepRemovesEveryStreamAndPartItIsNotToKeep() {
        store.folder.mkdirs()
        listOf("kept", "kept.part", "gone", "gone.part").forEach { File(store.folder, it).writeBytes(byteArrayOf(1)) }

        assertTrue(store.removeAllBut(checkNotNull(store.list()), setOf("kept")))

        assertEquals(setOf("kept", "kept.part"), store.folder.list()!!.toSet())
        assertEquals("What an app counted of the folder is out of date", 2L, store.changeCount)
    }

    /** The app says it, and the next start tries again. */
    @Test
    fun aSweepThatCannotRemoveAStreamSaysSoAndRemovesTheOthers() {
        // No delete removes a folder that holds something.
        File(store.stream("stuck"), "inside").apply { parentFile!!.mkdirs() }.writeBytes(byteArrayOf(1))
        listOf("a", "z").forEach { store.stream(it).writeBytes(byteArrayOf(1)) }

        assertFalse(store.removeAllBut(checkNotNull(store.list()).sortedBy { it.name }, keep = emptySet()))

        assertEquals(listOf("stuck"), store.folder.list()!!.toList())
        assertFalse(store.remove("stuck"))
    }

    /** An app that took it for empty would write a backup without its files. */
    @Test
    fun aFolderThatCannotBeReadIsNotAnEmptyOne() {
        store.folder.writeBytes(byteArrayOf(1))

        assertNull(store.list())
    }

    @Test
    fun aFolderThatIsNotThereYetListsNothing() {
        assertEquals(emptyList<File>(), store.list())
    }

    @Test
    fun removingAStreamThatIsNotThereIsDone() {
        assertTrue(store.remove("file-1"))
        assertEquals(0L, store.changeCount)

        store.folder.mkdirs()
        store.stream("file-1").writeBytes(byteArrayOf(1))
        assertTrue(store.remove("file-1"))
        assertFalse(store.has("file-1"))
        assertEquals(1L, store.changeCount)
    }

    @Test
    fun aStreamMovedInReplacesTheOldOne() {
        store.folder.mkdirs()
        store.stream("file-1").writeBytes(byteArrayOf(1))
        val restored = File(folder, "restored").apply { writeBytes(byteArrayOf(2, 2)) }

        store.moveIn("file-1") { target -> assertTrue(restored.renameTo(target)) }

        assertArrayEquals(byteArrayOf(2, 2), store.stream("file-1").readBytes())
        assertEquals(1L, store.changeCount)
    }

    @Test
    fun aFetchedStreamMovesInAndSaysWhenItReplacedTheOldOne() {
        store.folder.mkdirs()
        store.stream("file-1").writeBytes(byteArrayOf(1))
        val fetched = File(folder, "fetched").apply { writeBytes(byteArrayOf(2, 2)) }
        val atTheRename = mutableListOf<Int>()

        store.moveFetchedIn("file-1", fetched) { atTheRename += store.stream("file-1").readBytes().size }

        assertEquals("The new stream is there then", listOf(2), atTheRename)
        assertFalse(fetched.exists())
        assertEquals(1L, store.changeCount)
    }

    @Test
    fun aFetchedStreamThatCannotMoveInIsDeletedAndTheOldOneStays() {
        store.folder.mkdirs()
        // A folder in the place of the stream: no rename replaces it.
        File(store.stream("file-1"), "kept").apply { parentFile!!.mkdirs() }.writeBytes(byteArrayOf(1))
        val fetched = File(folder, "fetched").apply { writeBytes(byteArrayOf(2, 2)) }
        var renamed = false

        assertThrows(IOException::class.java) { store.moveFetchedIn("file-1", fetched) { renamed = true } }

        assertFalse(renamed)
        assertFalse(fetched.exists())
        assertTrue(File(store.stream("file-1"), "kept").isFile)
    }

    @Test
    fun aStreamIsCertainlyNotHereOnlyIfTheStorageSaysSo() {
        store.folder.mkdirs()
        store.stream("file-1").writeBytes(ByteArray(StreamLength.of(2_400).toInt()))

        assertTrue(store.mayBeWhole("file-1", 2_400))
        assertFalse("It has another length", store.mayBeWhole("file-1", 2_401))
        assertFalse("There is no such stream", store.mayBeWhole("file-2", 2_400))
        assertFalse("A folder is no stream", store.apply { stream("file-3").mkdirs() }.mayBeWhole("file-3", 2_400))
        // A name that is too long for the storage: the look fails, and says nothing of the file.
        val unread = "x".repeat(5_000)
        assertTrue(store.mayBeWhole(unread, 2_400))
        assertFalse(store.isWhole(unread, 2_400))
    }
}
