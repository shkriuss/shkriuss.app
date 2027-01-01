package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.BlobException
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/**
 * A file that is open to be read from any place ([StreamReader.openAtAnyPlace]),
 * decrypted in memory. Several threads may use it: Android's media
 * processes and the process of a PDF ask for bytes on threads of their own.
 */
class OpenPlaces internal constructor(private val channel: SeekableByteChannel, private val onDamage: () -> Unit) : Closeable {
    /** The length of the file in bytes. */
    val size: Long = channel.size()

    /**
     * Reads up to [length] bytes of the file from the place [position] into
     * [target] at [offset], and returns how many it read: -1 from the end of
     * the file on, and fewer than [length] only at its end, or before a
     * place that cannot be read. A read that starts at such a place throws:
     * [BlobException] if it is damaged, and the file is damaged from then
     * on, or the [IOException] of a read of the storage that failed, which
     * another try may pass.
     */
    @Synchronized
    fun readAt(position: Long, target: ByteArray, offset: Int, length: Int): Int {
        val wanted = ByteBuffer.wrap(target, offset, length)
        if (length == 0) return 0
        channel.position(position)
        var count = 0
        while (wanted.hasRemaining()) {
            val read = try {
                channel.read(wanted)
            } catch (failed: IOException) {
                if (failed is BlobException) onDamage()
                if (count == 0) throw failed
                return count
            }
            if (read < 0) return if (count == 0) -1 else count
            count += read
        }
        return count
    }

    override fun close() = channel.close()
}
