package app.shkriuss.core.testing

import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * The storage of one phone as an app reads the encrypted streams of its
 * files from it, with faults that a test asks for by the file's `id`, the
 * name of its stream. Each fault says how many reads of the stream meet
 * it, [ALWAYS] for one that lasts. An app that takes a function to open a
 * stream gets [open].
 */
class FaultyStorage {
    /** The streams whose read fails after its first bytes, as on a bad place of the storage. */
    val failing = ConcurrentHashMap<String, Int>()

    /** The streams of which a read gives one wrong byte, without an error. The stored stream stays as it is. */
    val wrong = ConcurrentHashMap<String, Int>()

    /** The `id` of each stream that was opened, in order. */
    val opened = CopyOnWriteArrayList<String>()

    /** How many streams are open now. */
    val open = AtomicInteger()

    /** Runs before each read of a stream, with its `id`. A test sets it. */
    @Volatile
    var onRead: (fileId: String) -> Unit = {}

    /** Opens [stream] as the app does, with the faults of its file. */
    fun open(stream: File): InputStream {
        val fails = failing.meetsNow(stream.name)
        val isWrong = wrong.meetsNow(stream.name)
        val input = FileInputStream(stream)
        opened += stream.name
        open.incrementAndGet()
        return object : FilterInputStream(input) {
            private var at = 0L

            override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                onRead(stream.name)
                if (fails && at >= FAULT_AT) throw IOException("The storage cannot read this place")
                // Up to the fault first, so that the next read begins at it.
                val most = if (at < FAULT_AT) minOf(length.toLong(), FAULT_AT - at).toInt() else length
                val read = super.read(buffer, offset, most)
                if (read > 0 && isWrong && at == FAULT_AT) buffer[offset] = (buffer[offset].toInt() xor 1).toByte()
                if (read > 0) at += read
                return read
            }

            override fun close() {
                open.decrementAndGet()
                super.close()
            }
        }
    }

    /** True if a read of the stream [fileId] meets this fault now. One time less is left then. */
    private fun ConcurrentHashMap<String, Int>.meetsNow(fileId: String): Boolean {
        val times = this[fileId] ?: return false
        if (times != ALWAYS) if (times <= 1) remove(fileId) else this[fileId] = times - 1
        return true
    }

    companion object {
        /** A fault that every read meets. */
        const val ALWAYS = -1

        /** The byte of the stream that a fault is at. */
        private const val FAULT_AT = 100L
    }
}
