package app.shkriuss.feature.photos

import android.media.MediaDataSource
import android.os.CancellationSignal
import app.shkriuss.core.photos.files.OpenPlaces
import java.io.IOException
import java.io.InputStream

/**
 * The bytes of one photo, decrypted in memory, for the readers of Android
 * and of Google's library, which want them in two other forms. Both take a
 * read that fails for the end of the photo, and say nothing. So this keeps
 * what failed ([throwWhatFailed]). Once [stop] is cancelled, it gives no
 * more bytes, so that they end soon.
 */
internal class PhotoBytes(private val places: OpenPlaces, private val stop: CancellationSignal) {
    /** The first read of the storage that failed. The readers ask on threads of their own. */
    @Volatile
    private var failed: IOException? = null

    /** Throws the failure of the storage that a read met, if there was one. */
    fun throwWhatFailed() {
        failed?.let { throw it }
    }

    private fun readAt(position: Long, target: ByteArray, offset: Int, length: Int): Int {
        if (stop.isCanceled) throw IOException("Stopped")
        return try {
            places.readAt(position, target, offset, length)
        } catch (damaged: IOException) {
            failed = failed ?: damaged
            throw damaged
        }
    }

    /** The bytes from the start to the end. */
    fun asStream(): InputStream = object : InputStream() {
        private var position = 0L

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }

        override fun read(target: ByteArray, offset: Int, length: Int): Int =
            readAt(position, target, offset, length).also { if (it > 0) position += it }

        override fun skip(count: Long): Long = count.coerceIn(0, places.size - position).also { position += it }

        /** The reader of HEIC pictures asks it how far it may go. */
        override fun available(): Int = (places.size - position).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** The bytes from any place, for the media service of Android. */
    fun asMedia(): MediaDataSource = object : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int = try {
            this@PhotoBytes.readAt(position, buffer, offset, size)
        } catch (_: IOException) {
            // The service hears only of an end: what failed is kept above.
            -1
        }

        override fun getSize(): Long = places.size

        /** Whoever opened the photo closes it. */
        override fun close() = Unit
    }
}
