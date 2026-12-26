package app.shkriuss.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The length of an encrypted file ("Kind 2: file stream" in
 * crypto-design.md). An app takes a stored stream of another length for a
 * file that is not on the phone, so the rule must give the length that
 * Tink writes, to the byte.
 */
class StreamLengthTest {
    private val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"

    @Test
    fun theLengthsOfTheExamplesInCryptoDesign() {
        assertEquals(61L, StreamLength.of(0))
        assertEquals(77L, StreamLength.of(16))
        assertEquals(1_048_581L, StreamLength.of(1_048_520))
        assertEquals(1_048_598L, StreamLength.of(1_048_521))
        assertEquals(2_500_093L, StreamLength.of(2_500_000))
    }

    @Test
    fun aFullSegmentTakesNoFurtherOne() {
        // The first segment holds 1,048,520 bytes, and each later one 1,048,560.
        assertEquals(2_097_157L, StreamLength.of(2_097_080))
        assertEquals(2_097_174L, StreamLength.of(2_097_081))
    }

    @Test
    fun theLengthOfAFileLongerThanA32BitNumber() {
        assertEquals(5_000_076_349L, StreamLength.of(5_000_000_000))
    }

    @Test
    fun theStreamsThatAreWrittenHaveThisLength() {
        val key = FileKey(KeysetCodec.newRandom(KeysetType.STREAMING))
        listOf(0, 1, 700, 1_048_519, 1_048_520, 1_048_521, 2_097_080, 2_097_081).forEach { size ->
            val stream = TestKeys.encryptFile(key, fileId, ByteArray(size))
            assertEquals("a file of $size bytes", stream.size.toLong(), StreamLength.of(size.toLong()))
        }
    }
}
