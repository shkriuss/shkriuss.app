package app.shkriuss.core.sync

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What fits beside the files of an app and the fetches under way ([StreamRoom]), here with room for 100 bytes. */
class StreamRoomTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val fetchFolder by lazy { File(temporary.root, "fetch") }
    private val kept = mutableListOf<KeptFile>()
    private val here = mutableSetOf<String>()
    private var records = 0L
    private var streams = 0L
    private var withoutARecord = 0L
    private var counts = 0

    private val room by lazy {
        StreamRoom(
            mostBytes = 100,
            fetchFolder = fetchFolder,
            recordsState = { records },
            streamsState = { streams },
            keptFiles = { counts++; kept.toList() },
            isHere = { id, size -> id in here && kept.any { it.id == id && it.size == size } },
            bytesWithoutARecord = { withoutARecord },
        )
    }

    /** The record of a file came or was written. */
    private fun record(id: String, size: Long) {
        kept += KeptFile(id, size)
        records++
    }

    /** The stream of a file was written or moved in. */
    private fun stream(id: String) {
        here += id
        streams++
    }

    private fun has(id: String, size: Long): Boolean = runBlocking { room.has(id, size) }

    @Test
    fun aFileFitsUpToTheVeryLastByteOfTheRoom() {
        record("a", 60)
        stream("a")
        assertTrue(has("b", 40))
        assertFalse(has("b", 41))
        assertFalse("one larger than the whole room never fits", has("c", 101))
    }

    @Test
    fun aFileWhoseStreamIsNotHereTakesNoRoom() {
        record("a", 60)
        assertTrue(has("b", 100))
    }

    @Test
    fun aFetchCountsItsWholeFileFromItsFirstByte() {
        record("a", 60)
        fetchFolder.mkdirs()
        File(fetchFolder, "a").writeBytes(ByteArray(1))
        assertFalse(has("b", 41))
        assertTrue(has("b", 40))
    }

    @Test
    fun aFileThatIsHereOrOnItsWayIsNotCountedTwice() {
        record("a", 60)
        record("b", 40)
        stream("a")
        fetchFolder.mkdirs()
        File(fetchFolder, "b").createNewFile()
        assertTrue("here, and fetched again", has("a", 60))
        assertTrue("its fetch goes on", has("b", 40))
        assertFalse("another one", has("c", 1))
    }

    @Test
    fun bytesWithoutARecordCountFromTheMomentTheyAreThere() {
        record("a", 60)
        stream("a")
        assertTrue(has("b", 40))
        withoutARecord = 1
        assertFalse(has("b", 40))
        withoutARecord = 0
        assertTrue(has("b", 40))
    }

    @Test
    fun theFilesAreCountedOnceForEachStateOfTheRecordsTheStreamsAndTheFetches() {
        record("a", 60)
        repeat(3) { assertTrue(has("b", 100)) }
        assertEquals(1, counts)

        stream("a")
        repeat(3) { assertFalse("the stream is here", has("b", 41)) }
        assertEquals(2, counts)

        record("c", 30)
        repeat(3) { assertTrue(has("b", 40)) }
        assertEquals(3, counts)

        fetchFolder.mkdirs()
        File(fetchFolder, "c").createNewFile()
        repeat(3) { assertFalse("its fetch has begun", has("b", 40)) }
        assertEquals(4, counts)

        File(fetchFolder, "c").delete()
        assertTrue("its bytes went", has("b", 40))
        assertEquals(5, counts)
    }
}
