package app.shkriuss.core.crypto

import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.SeekableByteChannel

/**
 * A stored stream of [length] bytes that a test reads from any place. [give]
 * fills its target, all of it, with the bytes from a place on, or throws as
 * storage that fails. One read gives [mostAtATime] bytes at most, as a
 * storage may.
 */
internal class StoredBytes(
    private val length: Long,
    private val mostAtATime: Int = Int.MAX_VALUE,
    private val give: (place: Long, target: ByteBuffer) -> Unit,
) : SeekableByteChannel {
    private var position = 0L
    private var open = true

    override fun read(target: ByteBuffer): Int {
        if (!open) throw ClosedChannelException()
        if (position >= length) return -1
        val count = minOf(target.remaining().toLong(), length - position, mostAtATime.toLong()).toInt()
        val piece = ByteBuffer.allocate(count)
        give(position, piece)
        check(!piece.hasRemaining()) { "The test gave too little" }
        piece.flip()
        target.put(piece)
        position += count
        return count
    }

    override fun position(): Long = position

    override fun position(newPosition: Long): SeekableByteChannel = apply { position = newPosition }

    override fun size(): Long = length

    override fun isOpen(): Boolean = open

    override fun close() {
        open = false
    }

    override fun write(source: ByteBuffer): Int = error("Nothing writes here")

    override fun truncate(size: Long): SeekableByteChannel = error("Nothing writes here")
}

/** The [count] bytes from [place] on, or those up to the end of the file. */
internal fun SeekableByteChannel.bytesAt(place: Long, count: Int): ByteArray {
    val target = ByteBuffer.allocate(count)
    position(place)
    do {
        val read = read(target)
    } while (read >= 0 && target.hasRemaining())
    return target.array().copyOf(target.position())
}
