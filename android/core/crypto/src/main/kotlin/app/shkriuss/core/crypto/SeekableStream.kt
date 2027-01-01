package app.shkriuss.core.crypto

import com.google.crypto.tink.KeysetHandle
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.security.GeneralSecurityException

/**
 * A file stream (kind 2) that is read from any place, with Tink's channel
 * for it, over the same bytes as [Streams] writes ("Reading from the
 * middle" in docs/architecture/large-files.md).
 */
internal object SeekableStream {
    /**
     * Checks the length and the header of [input], and then its last
     * segment, and returns the channel that decrypts it. Only the true last
     * segment of a stream passes as the last one, so a stream that is cut or
     * longer is refused here, before anything of it is given out.
     *
     * One thread at a time may read. Any thread may close it.
     */
    fun decrypting(kind: BlobKind, keyset: KeysetHandle, associatedData: ByteArray, size: Long, input: SeekableByteChannel): SeekableByteChannel {
        val streamingAead = KeysetCodec.streamingAead(keyset)
        val header = ByteBuffer.allocate(Header.SIZE)
        input.position(0)
        do {
            val read = input.read(header)
        } while (read > 0 && header.hasRemaining())
        Header.check(header.array(), header.position(), kind)
        if (input.size() != StreamLength.of(size)) throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        val source = Source(input)
        try {
            return Decrypted(streamingAead.newSeekableDecryptingChannel(source, associatedData), source, size).apply { checkLastSegment() }
        } catch (_: GeneralSecurityException) {
            throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        }
    }

    /**
     * The stream as Tink sees it, starting after our header. It remembers a
     * failure of the underlying storage, as the source in [Streams] does, so
     * that a failed read stays a failed read.
     */
    private class Source(private val input: SeekableByteChannel) : SeekableByteChannel {
        var failure: IOException? = null

        private val length = input.size() - Header.SIZE

        /** Reads until [target] is full or the stream ends: Tink asks for a whole segment at a time. */
        override fun read(target: ByteBuffer): Int = remember {
            var count = 0
            while (target.hasRemaining()) {
                val read = input.read(target)
                if (read <= 0) break
                count += read
            }
            if (count == 0 && target.hasRemaining()) -1 else count
        }

        override fun position(): Long = remember { input.position() } - Header.SIZE

        override fun position(newPosition: Long): SeekableByteChannel = apply { remember { input.position(newPosition + Header.SIZE) } }

        override fun size(): Long = length

        override fun isOpen(): Boolean = input.isOpen

        override fun close() = input.close()

        override fun write(source: ByteBuffer): Int = throw NonWritableChannelException()

        override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()

        private inline fun <T> remember(use: () -> T): T {
            try {
                return use()
            } catch (failed: IOException) {
                failure = failed
                throw failed
            }
        }
    }

    /**
     * Turns every refusal of Tink into the one answer "damaged or changed".
     * One read gives bytes of one segment at most: so what comes before a
     * damaged segment is always given out, and nothing of that segment.
     */
    private class Decrypted(private val decrypting: SeekableByteChannel, private val source: Source, private val size: Long) : SeekableByteChannel {
        private var position = 0L

        /** Tink loads and checks the last segment for a read at the end of the file. */
        fun checkLastSegment() {
            val end = answer { decrypting.position(size).read(ByteBuffer.allocate(1)) }
            if (end != -1) throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
        }

        override fun read(target: ByteBuffer): Int {
            if (!isOpen) throw ClosedChannelException()
            if (!target.hasRemaining()) return 0
            if (position >= size) return -1
            val limit = target.limit()
            val count = minOf(target.remaining().toLong(), StreamLength.endOfSegment(position) - position, size - position)
            target.limit(target.position() + count.toInt())
            try {
                // A whole segment is here or the read failed: Tink gives all of what is asked for, or nothing.
                val read = answer { decrypting.position(position).read(target) }
                if (read <= 0) throw BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
                position += read
                return read
            } finally {
                target.limit(limit)
            }
        }

        override fun position(): Long = position

        override fun position(newPosition: Long): SeekableByteChannel = apply {
            require(newPosition >= 0) { "A position is not negative" }
            position = newPosition
        }

        override fun size(): Long = size

        override fun isOpen(): Boolean = source.isOpen

        override fun close() = source.close()

        override fun write(source: ByteBuffer): Int = throw NonWritableChannelException()

        override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()

        private inline fun <T> answer(read: () -> T): T {
            source.failure = null
            try {
                return read()
            } catch (_: IOException) {
                throw source.failure ?: BlobException(BlobAnswer.DAMAGED_OR_CHANGED)
            }
        }
    }
}
