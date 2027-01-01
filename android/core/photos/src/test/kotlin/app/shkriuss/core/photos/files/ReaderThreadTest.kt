package app.shkriuss.core.photos.files

import android.os.CancellationSignal
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A file can be made to keep its reader busy for hours, and the app must not wait for that. */
@RunWith(RobolectricTestRunner::class)
class ReaderThreadTest {
    private val stop = CancellationSignal()
    private val givenUp = CancellationSignal()
    private val goesOn = CountDownLatch(1)

    /** A reader that hangs, and what becomes of its thread. */
    private val hanging = CompletableFuture<Thread>()
    private val hang: () -> String? = {
        hanging.complete(Thread.currentThread())
        goesOn.await()
        "too late"
    }

    private fun assertLeftBehind() {
        assertTrue("It gets no more bytes", givenUp.isCanceled)
        val reader = hanging.get(30, TimeUnit.SECONDS)
        assertTrue(reader.isAlive)
        assertEquals(Thread.MIN_PRIORITY, reader.priority)
        assertTrue("It does not keep the app alive", reader.isDaemon)
        goesOn.countDown()
        reader.join(30_000)
        assertFalse(reader.isAlive)
    }

    @Test
    fun anAnswerComesAndSoDoesAFailure() {
        val readers = ReaderThread(mostMillis = 30_000)
        assertEquals("an answer", readers.ask(stop, givenUp) { "an answer" })
        assertNull(readers.ask<String>(stop, givenUp) { null })
        assertEquals("broken", assertThrows(IOException::class.java) { readers.ask<String>(stop, givenUp) { throw IOException("broken") } }.message)
        assertFalse(givenUp.isCanceled)
    }

    @Test
    fun theWaitEndsAfterAWhile() {
        assertNull(ReaderThread(mostMillis = 100).ask(stop, givenUp, hang))
        assertLeftBehind()
    }

    @Test
    fun aStopEndsTheWait() {
        val answer = CompletableFuture.supplyAsync { ReaderThread(mostMillis = 3_600_000).ask(stop, givenUp, hang) == null }
        hanging.get(30, TimeUnit.SECONDS)
        stop.cancel()
        assertTrue(answer.get(30, TimeUnit.SECONDS))
        assertLeftBehind()
    }
}
