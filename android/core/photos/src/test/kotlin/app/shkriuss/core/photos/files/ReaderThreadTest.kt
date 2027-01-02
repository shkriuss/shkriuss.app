package app.shkriuss.core.photos.files

import android.os.CancellationSignal
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.measureTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    private var hanging = CompletableFuture<Thread>()
    private val hang: () -> String? = {
        hanging.complete(Thread.currentThread())
        goesOn.await()
        "too late"
    }

    private fun assertLeftBehind(readers: ReaderThread) {
        assertTrue("It gets no more bytes", givenUp.isCanceled)
        val reader = hanging.get(30, TimeUnit.SECONDS)
        assertTrue(reader.isAlive)
        assertTrue(readers.isOneLeftBehind)
        assertEquals(Thread.MIN_PRIORITY, reader.priority)
        assertTrue("It does not keep the app alive", reader.isDaemon)
        goesOn.countDown()
        reader.join(30_000)
        assertFalse(reader.isAlive)
        assertFalse(readers.isOneLeftBehind)
    }

    @Test
    fun anAnswerComesAndSoDoesAFailure() {
        val readers = ReaderThread(mostMillis = 30_000)
        assertEquals("an answer", readers.ask(stop, givenUp) { "an answer" })
        assertNull(readers.ask<String>(stop, givenUp) { null })
        assertEquals("broken", assertThrows(IOException::class.java) { readers.ask<String>(stop, givenUp) { throw IOException("broken") } }.message)
        assertFalse(givenUp.isCanceled)
        assertFalse(readers.isOneLeftBehind)
    }

    @Test
    fun theWaitEndsAfterAWhile() {
        val readers = ReaderThread(mostMillis = 100)
        assertNull(readers.ask(stop, givenUp, hang))
        assertLeftBehind(readers)
    }

    @Test
    fun aStopEndsTheWait() {
        val readers = ReaderThread(mostMillis = 3_600_000)
        val answer = CompletableFuture.supplyAsync { readers.ask(stop, givenUp, hang) == null }
        hanging.get(30, TimeUnit.SECONDS)
        stop.cancel()
        assertTrue(answer.get(30, TimeUnit.SECONDS))
        assertLeftBehind(readers)
    }

    /** Two pictures were closed while they opened: the first one counts also once the second has ended. */
    @Test
    fun eachReaderThatWasGivenUpCountsUntilItEnds() {
        val readers = ReaderThread(mostMillis = 100)
        val ends = List(2) { CountDownLatch(1) }
        val threads = ends.map { end ->
            val reader = CompletableFuture<Thread>()
            assertNull(
                readers.ask<String>(CancellationSignal(), CancellationSignal()) {
                    reader.complete(Thread.currentThread())
                    end.await()
                    null
                },
            )
            reader.get(30, TimeUnit.SECONDS)
        }
        ends[1].countDown()
        threads[1].join(30_000)
        assertTrue(readers.isOneLeftBehind)
        ends[0].countDown()
        threads[0].join(30_000)
        assertFalse(readers.isOneLeftBehind)
    }

    @Test
    fun theWaitForAReaderThatWasGivenUpEndsWithIt() = runBlocking {
        val readers = ReaderThread(mostMillis = 100)
        assertNull(readers.ask(stop, givenUp, hang))
        val wait = async(Dispatchers.Default) { readers.awaitLeftBehind(mostMillis = 3_600_000) }
        delay(300)
        assertFalse(wait.isCompleted)
        goesOn.countDown()
        withTimeout(30_000) { wait.await() }
    }

    /** Else one picture that hangs would bring back what a fast swipe did: a decoder for each photo. */
    @Test
    fun besideAReaderThatHangsTheNextOneIsStillWaitedFor() = runBlocking {
        val readers = ReaderThread(mostMillis = 100)
        assertNull(readers.ask(stop, givenUp, hang))
        readers.awaitLeftBehind(mostMillis = 200)
        assertNull(readers.ask(CancellationSignal(), CancellationSignal(), hang))
        val waited = measureTime { readers.awaitLeftBehind(mostMillis = 200) }.inWholeMilliseconds
        assertTrue("The next one was waited for only $waited ms", waited >= 150)
    }

    /** One can hang for hours. It must not hold up each picture that the user opens after it. */
    @Test
    fun aReaderThatHangsIsWaitedForOnce() = runBlocking {
        val readers = ReaderThread(mostMillis = 100)
        assertNull(readers.ask(stop, givenUp, hang))
        suspend fun waited(mostMillis: Long): Long = measureTime { withTimeout(30_000) { readers.awaitLeftBehind(mostMillis) } }.inWholeMilliseconds
        assertTrue(waited(mostMillis = 1_000) >= 1_000)
        assertTrue("Not again", waited(mostMillis = 1_000) < 1_000)
        assertTrue("The rest of a longer wait", waited(mostMillis = 1_200) >= 200)
        assertLeftBehind(readers)
    }

    /** What a reader answers can be a decrypted picture, and it is given up when the app locks. */
    private val answered = CompletableFuture<WeakReference<ByteArray>>()
    private val answerLate: () -> ByteArray? = {
        hanging.complete(Thread.currentThread())
        goesOn.await()
        ByteArray(1_000).also { answered.complete(WeakReference(it)) }
    }

    private fun assertTheAnswerIsForgotten() {
        val answer = answered.get(30, TimeUnit.SECONDS)
        val end = System.nanoTime() + 30_000_000_000
        while (answer.get() != null && System.nanoTime() < end) {
            System.gc()
            Thread.sleep(10)
        }
        assertNull("It is still in memory", answer.get())
    }

    @Test
    fun anAnswerThatComesTooLateIsForgotten() {
        val readers = ReaderThread(mostMillis = 100)
        assertNull(readers.ask(stop, givenUp, answerLate))
        assertLeftBehind(readers)
        assertTheAnswerIsForgotten()
    }

    /** The last moment: it is given up already, and answers before it is told. */
    @Test
    fun anAnswerThatComesWhileItIsGivenUpIsForgottenToo() {
        val readers = ReaderThread(mostMillis = 100)
        givenUp.setOnCancelListener {
            goesOn.countDown()
            hanging.get(30, TimeUnit.SECONDS).join(30_000)
            // The thread has the answer, so the test must not keep it.
            hanging = CompletableFuture()
        }
        assertNull(readers.ask(stop, givenUp, answerLate))
        assertFalse(readers.isOneLeftBehind)
        assertTheAnswerIsForgotten()
    }
}
