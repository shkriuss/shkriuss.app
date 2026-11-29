package app.shkriuss.core.sync

import android.os.Bundle
import android.os.ParcelFileDescriptor
import app.shkriuss.core.testing.TestDevice
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The courier interface on a real Android, which Robolectric cannot show
 * (docs/architecture/sync-protocol.md, "What the tests must cover", the
 * courier interface on the emulators):
 *
 * - the ends of pipes pass in a call's arguments and in its answer between
 *   two processes, larger than a pipe holds, and the side that gave an end
 *   closes its copy without cutting what the other side reads or writes;
 * - closing a pipe ends a read or a write that blocks on it, as the Sync
 *   app's watch of a data app's pipe needs;
 * - the courier provider of a data app gives no answer to a caller that is
 *   not the Sync app: here, the app itself.
 */
class CourierOnAndroidTest {
    private val context = TestDevice.context
    private val pipes = "${context.packageName}.pipes"

    private fun call(method: String, extras: Bundle = Bundle()): Bundle = context.contentResolver.call(pipes, method, null, extras)!!

    @Test
    fun aReadEndInAnAnswerCarriesMoreThanAPipeHoldsFromAnotherProcess() {
        val size = 600_000
        val end = call(PipesProvider.GIVE, Bundle().apply { putInt(PipesProvider.SIZE, size) })
            .getParcelable(Courier.DESCRIPTOR, ParcelFileDescriptor::class.java)!!
        // Longer than the other side waits before it closes its copy: the end given here stays open.
        Thread.sleep((GivenEnds.DELAY_SECONDS + 2) * 1_000)
        val bytes = ParcelFileDescriptor.AutoCloseInputStream(end).use { it.readBytes() }
        assertArrayEquals(PipesProvider.bytesOf(size), bytes)
    }

    @Test
    fun aReadEndInTheArgumentsCarriesAPageToAnotherProcess() {
        val page = PipesProvider.bytesOf(PipesProvider.MOST)
        val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe().let { it[0] to it[1] }
        thread { ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { it.write(page) } }
        val answer = try {
            call(PipesProvider.TAKE, Bundle().apply { putParcelable(Courier.PAGE, readEnd) })
        } finally {
            readEnd.close()
        }
        assertEquals(page.size, answer.getInt(PipesProvider.SIZE))
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(page), answer.getByteArray(PipesProvider.HASH))
    }

    @Test
    fun aWriteEndInAnAnswerTakesAStreamIntoAnotherProcess() {
        val size = 1_000_000
        val end = call(PipesProvider.DRAIN).getParcelable(Courier.DESCRIPTOR, ParcelFileDescriptor::class.java)!!
        ParcelFileDescriptor.AutoCloseOutputStream(end).use { it.write(PipesProvider.bytesOf(size)) }
        assertEquals(size.toLong(), call(PipesProvider.DRAINED).getLong(PipesProvider.SIZE))
    }

    @Test
    fun closingAPipeEndsAReadThatBlocksOnIt() {
        val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe().let { it[0] to it[1] }
        val ended = AtomicReference<String>()
        val reader = thread {
            ended.set(
                try {
                    "read ${ParcelFileDescriptor.AutoCloseInputStream(readEnd).read()}"
                } catch (_: IOException) {
                    "failed"
                },
            )
        }
        Thread.sleep(BLOCK_MILLIS)
        assertTrue("the read blocks while nothing is written", reader.isAlive)
        readEnd.close()
        reader.join(WAIT_MILLIS)
        assertFalse("closing the pipe ended the read", reader.isAlive)
        assertTrue(ended.get(), ended.get() == "failed" || ended.get() == "read -1")
        writeEnd.close()
    }

    @Test
    fun closingAPipeEndsAWriteThatBlocksOnIt() {
        val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe().let { it[0] to it[1] }
        val writer = thread {
            try {
                // Far more than a pipe holds, with nobody reading.
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).write(ByteArray(4_000_000))
            } catch (_: IOException) {
                // Ended by the close.
            }
        }
        Thread.sleep(BLOCK_MILLIS)
        assertTrue("the write blocks while nobody reads", writer.isAlive)
        writeEnd.close()
        writer.join(WAIT_MILLIS)
        assertFalse("closing the pipe ended the write", writer.isAlive)
        readEnd.close()
    }

    @Test
    fun theCourierProviderGivesNoAnswerToACallerThatIsNotTheSyncApp() {
        val extras = Bundle().apply { putInt(Courier.VERSION_KEY, Courier.VERSION) }
        assertNull(context.contentResolver.call(Courier.authority(context.packageName), Courier.STATUS, null, extras))
        // The app class is a CourierHost: past the gate, the provider would have asked it for its answers.
        assertFalse("the gate let the caller through", CourierTestApp.reached)
    }

    private companion object {
        const val BLOCK_MILLIS = 1_000L
        const val WAIT_MILLIS = 10_000L
    }
}
