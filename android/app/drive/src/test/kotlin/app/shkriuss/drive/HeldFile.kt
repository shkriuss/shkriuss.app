package app.shkriuss.drive

import android.os.CancellationSignal
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFile
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch

/**
 * A picked file of [size] zeros, which gives its first [heldAfter] bytes,
 * and the rest once [held] is open, as a storage app on a slow network
 * does. A pipe would be closer to it, but one of Robolectric ends where
 * nothing is written yet.
 */
class HeldFile(
    private val name: String,
    private val size: Int,
    private val heldAfter: Int = size,
    private val held: CountDownLatch = CountDownLatch(0),
    /** The size that the storage app says. A file with fewer bytes comes incomplete. */
    private val says: Int = size,
) : PickedFile {
    override fun facts(stop: CancellationSignal): PickedFacts =
        PickedFacts(name = name, mimeType = TYPES.getValue(name.substringAfterLast('.')), size = says.toLong())

    override fun open(stop: CancellationSignal): InputStream = object : FilterInputStream(ByteArrayInputStream(ByteArray(size))) {
        private var given = 0

        override fun read(): Int = super.read().also { if (it >= 0) given++ }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (given >= heldAfter) held.await()
            val most = if (given < heldAfter) minOf(length, heldAfter - given) else length
            return super.read(buffer, offset, most).also { if (it > 0) given += it }
        }
    }

    private companion object {
        val TYPES = mapOf("jpg" to "image/jpeg", "mp4" to "video/mp4", "txt" to "text/plain")
    }
}
