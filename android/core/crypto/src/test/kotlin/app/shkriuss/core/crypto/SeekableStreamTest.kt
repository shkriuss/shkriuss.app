package app.shkriuss.core.crypto

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A file read from the middle ("What the tests must cover", items 1 to 3
 * and 5, in docs/architecture/large-files.md): the same bytes as from the
 * start, nothing of a part that is not as it was stored, and a failed read
 * that stays one.
 */
class SeekableStreamTest {
    private val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
    private val otherFileId = "1f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
    private val key = newKey()

    private fun newKey() = FileKey(KeysetCodec.newRandom(KeysetType.STREAMING))

    private fun open(blob: ByteArray, size: Int, key: FileKey = this.key, fileId: String = this.fileId): SeekableByteChannel =
        TestKeys.channelOf(key, fileId, size.toLong(), blob)

    private fun ByteArray.withByteChanged(index: Int): ByteArray = copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }

    @Test
    fun everyPlaceGivesTheBytesThatAReadFromTheStartGives() {
        listOf(0, 1, 16, FIRST - 1, FIRST, FIRST + 1, FIRST + LATER, FIRST + LATER + 1, THREE_SEGMENTS).forEach { size ->
            val plaintext = TestKeys.pattern(size)
            val channel = open(TestKeys.encryptFile(key, fileId, plaintext), size)
            assertEquals(size.toLong(), channel.size())

            val borders = listOf(0, FIRST, FIRST + LATER, size).flatMap { listOf(it - 2, it - 1, it, it + 1) }
            borders.filter { it >= 0 }.forEach { place ->
                listOf(1, 3, 70_000).forEach { count ->
                    val from = minOf(place, size)
                    val expected = plaintext.copyOfRange(from, minOf(from + count, size))
                    assertArrayEquals("$count bytes from $place of $size", expected, channel.bytesAt(place.toLong(), count))
                }
            }
        }
    }

    @Test
    fun placesInAnyOrderGiveTheirBytes() {
        val plaintext = TestKeys.pattern(THREE_SEGMENTS)
        val channel = open(TestKeys.encryptFile(key, fileId, plaintext), THREE_SEGMENTS)
        val random = Random(1)
        repeat(300) {
            val place = random.nextInt(THREE_SEGMENTS)
            val count = random.nextInt(1, if (it % 10 == 0) THREE_SEGMENTS else 5_000)
            assertArrayEquals(
                "$count bytes from $place",
                plaintext.copyOfRange(place, minOf(place + count, THREE_SEGMENTS)),
                channel.bytesAt(place.toLong(), count),
            )
        }
    }

    @Test
    fun aReadGoesOnWhereTheLastOneEndedAndEndsWithTheFile() {
        val plaintext = TestKeys.pattern(FIRST + 10)
        val channel = open(TestKeys.encryptFile(key, fileId, plaintext), plaintext.size)
        channel.position(FIRST - 10L)

        val target = ByteBuffer.allocate(100)
        assertEquals("One read ends with its segment", 10, channel.read(target))
        assertEquals(FIRST.toLong(), channel.position())
        assertEquals(10, channel.read(target))
        assertEquals(-1, channel.read(target))
        assertEquals("The room of the target is as it was", 80, target.remaining())
        assertArrayEquals(plaintext.copyOfRange(FIRST - 10, FIRST + 10), target.array().copyOf(20))
        assertEquals("Nothing asked for, nothing read", 0, channel.read(ByteBuffer.allocate(0)))
        assertThrows(IllegalArgumentException::class.java) { channel.position(-1) }
    }

    /** What the call refuses before it gives out one byte. */
    @Test
    fun aStreamThatIsCutLongerOrNotTheOneOfThisFileDoesNotOpen() {
        val blob = TestKeys.encryptFile(key, fileId, TestKeys.pattern(THREE_SEGMENTS))
        val refused = mapOf(
            "its last byte is gone" to { open(blob.copyOf(blob.size - 1), THREE_SEGMENTS) },
            "its last segment is gone" to { open(blob.copyOf(BLOB_OF_TWO), THREE_SEGMENTS) },
            "its last segment is gone, and its record says so" to { open(blob.copyOf(BLOB_OF_TWO), FIRST + LATER) },
            "its last segment is cut, and its record says so" to { open(blob.copyOf(blob.size - 100), THREE_SEGMENTS - 100) },
            "bytes were added" to { open(blob + ByteArray(16), THREE_SEGMENTS) },
            "bytes were added, and its record says so" to { open(blob + ByteArray(16), THREE_SEGMENTS + 16) },
            "the record says another size" to { open(blob, THREE_SEGMENTS + 1) },
            "a byte of its last segment is changed" to { open(blob.withByteChanged(blob.size - 20), THREE_SEGMENTS) },
            "a byte of its salt is changed" to { open(blob.withByteChanged(10), THREE_SEGMENTS) },
            "it is another file's" to { open(blob, THREE_SEGMENTS, fileId = otherFileId) },
            "the key is another file's" to { open(blob, THREE_SEGMENTS, key = newKey()) },
            "it ends in its header" to { open(blob.copyOf(4), THREE_SEGMENTS) },
            "it ends after its header" to { open(blob.copyOf(5), 0) },
            "a byte of an empty file is changed" to { open(TestKeys.encryptFile(key, fileId, ByteArray(0)).withByteChanged(50), 0) },
        )
        refused.forEach { (what, attempt) -> assertEquals(what, BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { attempt() }) }
    }

    @Test
    fun theHeaderAnswersAsForAReadFromTheStart() {
        val blob = TestKeys.encryptFile(key, fileId, ByteArray(16))
        fun answer(changed: ByteArray) = TestKeys.answerOf { open(changed, 16) }

        assertEquals(BlobAnswer.NOT_ONE_OF_OURS, answer(blob.withByteChanged(0)))
        assertEquals(BlobAnswer.NOT_ONE_OF_OURS, answer(ByteArray(0)))
        assertEquals(BlobAnswer.WRONG_KIND, answer(blob.copyOf().also { it[4] = BlobKind.BACKUP_STREAM.byte }))
        assertEquals(BlobAnswer.MADE_BY_A_NEWER_VERSION, answer(blob.copyOf().also { it[3] = 2 }))
    }

    /** So what comes before a damaged segment is always given out, by a read of its own. */
    @Test
    fun oneReadGivesBytesOfOneSegmentAtMost() {
        val channel = open(TestKeys.encryptFile(key, fileId, TestKeys.pattern(THREE_SEGMENTS)), THREE_SEGMENTS)
        listOf(FIRST, FIRST + LATER).forEach { end ->
            assertEquals("Before $end", 50, channel.position(end - 50L).read(ByteBuffer.allocate(1_000)))
            assertEquals("It goes on there", end.toLong(), channel.position())
        }
    }

    /** The parts of a stream before its last one are checked as they are reached. */
    @Test
    fun aSegmentThatIsNotAsItWasStoredGivesNoByteAndTheOthersStillDo() {
        val plaintext = TestKeys.pattern(THREE_SEGMENTS)
        val blob = TestKeys.encryptFile(key, fileId, plaintext)
        val first = blob.copyOfRange(0, BLOB_OF_ONE)
        val third = blob.copyOfRange(BLOB_OF_TWO, blob.size)
        val secondIsWrong = mapOf(
            "a byte is changed" to blob.withByteChanged(BLOB_OF_ONE + 5_000),
            "its check is changed" to blob.withByteChanged(BLOB_OF_TWO - 1),
            "it is the second of another stream of the file" to
                first + TestKeys.encryptFile(key, fileId, plaintext).copyOfRange(BLOB_OF_ONE, BLOB_OF_TWO) + third,
        )
        secondIsWrong.forEach { (what, changed) ->
            val channel = open(changed, THREE_SEGMENTS)
            assertArrayEquals(what, plaintext.copyOfRange(FIRST - 50, FIRST), channel.bytesAt(FIRST - 50L, 50))

            // From its first byte, from its middle, and again: nothing of it comes out.
            listOf(FIRST, FIRST + 700_000, FIRST + 700_000, FIRST + LATER - 1).forEach { place ->
                val target = ByteBuffer.allocate(1_000)
                assertEquals("$what, from $place", BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { channel.position(place.toLong()).read(target) })
                assertEquals(what, 0, target.position())
                assertArrayEquals(what, ByteArray(1_000), target.array())
                assertEquals("The place stays", place.toLong(), channel.position())
            }
            val after = FIRST + LATER
            assertArrayEquals(what, plaintext.copyOfRange(after, THREE_SEGMENTS), channel.bytesAt(after.toLong(), THREE_SEGMENTS))
            assertArrayEquals(what, plaintext.copyOf(100), channel.bytesAt(0, 100))
        }

        val firstIsWrong = open(blob.withByteChanged(1_000), THREE_SEGMENTS)
        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { firstIsWrong.bytesAt(0, 1) })
        assertArrayEquals(plaintext.copyOfRange(FIRST, FIRST + 9), firstIsWrong.bytesAt(FIRST.toLong(), 9))
    }

    /** Two whole segments in each other's place: only their numbers say so. */
    @Test
    fun segmentsThatAreSwappedGiveNothing() {
        val size = FIRST + 2 * LATER + 5
        val blob = TestKeys.encryptFile(key, fileId, ByteArray(size))
        val third = BLOB_OF_TWO + SEGMENT
        val swapped = blob.copyOf(BLOB_OF_ONE) + blob.copyOfRange(BLOB_OF_TWO, third) + blob.copyOfRange(BLOB_OF_ONE, BLOB_OF_TWO) +
            blob.copyOfRange(third, blob.size)

        val channel = open(swapped, size)

        listOf(FIRST, FIRST + LATER).forEach { place ->
            assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { channel.bytesAt(place.toLong(), 1) })
        }
        assertEquals(5, channel.bytesAt(size - 5L, 9).size)
    }

    /**
     * A file of 4 GB, the most that an app keeps in one: no place in it may
     * be a 32-bit number. Its stream is nowhere: a second, separate build of
     * the format makes each segment as it is asked for.
     */
    @Test
    fun aPlaceBeyondA32BitNumberIsRead() {
        val size = 4_000_000_000L
        val stream = StreamOnDemand(size, fileId)
        val channel = TestKeys.fileKeyOf(stream.key, 1).decryptingChannel(fileId, size, stream.stored)
        assertEquals(size, channel.size())

        listOf(Int.MAX_VALUE - 2L, Int.MAX_VALUE + 1L, 3_333_333_333L, size - 5, 0L).forEach { place ->
            val expected = ByteArray(minOf(5L, size - place).toInt()) { stream.byteAt(place + it) }
            assertArrayEquals("from $place", expected, channel.bytesAt(place, 5))
        }
        assertEquals(0, channel.bytesAt(size, 5).size)
        assertTrue("Only the segments that were asked for are read, and not ${stream.segmentsMade}", stream.segmentsMade <= 8)
    }

    @Test
    fun storageThatGivesAFewBytesAtATimeIsReadToTheEnd() {
        val plaintext = TestKeys.pattern(THREE_SEGMENTS)
        val blob = TestKeys.encryptFile(key, fileId, plaintext)
        val stored = StoredBytes(blob.size.toLong(), mostAtATime = 4_001) { place, target -> target.put(blob, place.toInt(), target.remaining()) }

        val channel = key.decryptingChannel(fileId, THREE_SEGMENTS.toLong(), stored)

        assertArrayEquals(plaintext, channel.bytesAt(0, THREE_SEGMENTS))
    }

    /** "Damaged" would be for good, and the file may be fine: the words for it ask the user to restore a backup. */
    @Test
    fun aFailedReadStaysOneAndMayBeTriedAgain() {
        val plaintext = TestKeys.pattern(THREE_SEGMENTS)
        val blob = TestKeys.encryptFile(key, fileId, plaintext)
        val failure = IOException("The storage failed")
        var failsFrom = Long.MAX_VALUE
        val stored = StoredBytes(blob.size.toLong(), mostAtATime = 100_000) { place, target ->
            if (place >= failsFrom) throw failure
            target.put(blob, place.toInt(), target.remaining())
        }
        fun open() = key.decryptingChannel(fileId, THREE_SEGMENTS.toLong(), stored)

        listOf(0L, 5L, BLOB_OF_TWO + 50L).forEach { place ->
            failsFrom = place
            assertSame("At the opening, from $place", failure, assertThrows(IOException::class.java) { open() })
        }
        failsFrom = Long.MAX_VALUE
        val channel = open()
        // In the middle of a segment, after a part of it came.
        failsFrom = BLOB_OF_ONE + 500_000L
        repeat(2) { assertSame(failure, assertThrows(IOException::class.java) { channel.bytesAt(FIRST + 3L, 10) }) }
        failsFrom = Long.MAX_VALUE
        assertArrayEquals(plaintext.copyOfRange(FIRST + 3, FIRST + 13), channel.bytesAt(FIRST + 3L, 10))

        // A failure that passed does not stand for damage that comes after it.
        blob[BLOB_OF_TWO + 20] = (blob[BLOB_OF_TWO + 20] + 1).toByte()
        assertEquals(BlobAnswer.DAMAGED_OR_CHANGED, TestKeys.answerOf { channel.bytesAt(FIRST + LATER + 1L, 1) })
    }

    @Test
    fun aClosedChannelGivesNothingMoreAndNothingCanBeWritten() {
        val blob = TestKeys.encryptFile(key, fileId, ByteArray(100))
        val stored = StoredBytes(blob.size.toLong()) { place, target -> target.put(blob, place.toInt(), target.remaining()) }
        val channel = key.decryptingChannel(fileId, 100, stored)
        assertThrows(NonWritableChannelException::class.java) { channel.write(ByteBuffer.allocate(1)) }
        assertThrows(NonWritableChannelException::class.java) { channel.truncate(1) }
        assertEquals(1, channel.read(ByteBuffer.allocate(1)))
        assertTrue(channel.isOpen)

        channel.close()

        assertFalse(stored.isOpen)
        assertFalse(channel.isOpen)
        assertThrows("Also of what is in memory", ClosedChannelException::class.java) { channel.read(ByteBuffer.allocate(1)) }
    }

    /** The stream of a file of [size] bytes, whose segments [ReferenceStream] makes as they are read. */
    private class StreamOnDemand(private val size: Long, fileId: String) {
        val key = ByteArray(32) { (it + 1).toByte() }
        private val salt = ByteArray(32) { 7 }
        private val noncePrefix = ByteArray(7) { 9 }
        private val head = Header.of(BlobKind.FILE_STREAM) + 40 + salt + noncePrefix
        private val streamKey = ReferenceStream.streamKey(key, salt, AssociatedData.forId(BlobKind.FILE_STREAM, fileId))
        private var made: Pair<Int, ByteArray>? = null

        var segmentsMade = 0
            private set

        val stored = StoredBytes(StreamLength.of(size)) { place, target ->
            while (target.hasRemaining()) target.put(storedByteAt(place + target.position()))
        }

        fun byteAt(place: Long): Byte = (place % 241).toByte()

        private fun storedByteAt(place: Long): Byte {
            if (place < head.size) return head[place.toInt()]
            // Tink sees the stream from byte 5 on, in segments of 1 MiB, and the first one holds the 40 bytes before it.
            val index = ((place - 5) / SEGMENT).toInt()
            val inSegment = ((place - 5) % SEGMENT).toInt() - if (index == 0) 40 else 0
            return segment(index)[inSegment]
        }

        private fun segment(index: Int): ByteArray {
            made?.let { (number, bytes) -> if (number == index) return bytes }
            val from = if (index == 0) 0L else FIRST + (index - 1L) * LATER
            val to = minOf(size, FIRST + index.toLong() * LATER)
            val plaintext = ByteArray((to - from).toInt()) { byteAt(from + it) }
            segmentsMade++
            return ReferenceStream.segment(streamKey, noncePrefix, index, to == size, plaintext).also { made = index to it }
        }
    }

    private companion object {
        /** The bytes of a file in the first segment of its stream, and in each later one. */
        const val FIRST = 1_048_520
        const val LATER = 1_048_560
        const val SEGMENT = 1_048_576

        /** The length of a blob up to the end of its first and its second segment. */
        const val BLOB_OF_ONE = 5 + SEGMENT
        const val BLOB_OF_TWO = 5 + 2 * SEGMENT

        const val THREE_SEGMENTS = 2_500_000
    }
}
