package app.shkriuss.core.photos.files

import android.os.CancellationSignal
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * Lets a reader of Android or of Google's library look into a file, on a
 * thread of its own. A file can be made so that its reader works for hours
 * on a few bytes that it has already, and nothing can end that. Android's
 * media service can also not answer at all. So the wait for the answer ends
 * after [mostMillis], and the thread is left behind.
 */
class ReaderThread(private val mostMillis: Long) {
    private val leftBehind = CopyOnWriteArrayList<Thread>()

    /**
     * True while a reader that was given up still works, with all that it
     * holds in memory. Ask before the next one, if that can be much.
     */
    val isOneLeftBehind: Boolean get() = leftBehind.any { it.isAlive }

    /**
     * The answer of [read], or null if it takes too long or [stop] is
     * cancelled. Then it cancels [givenUp], so that the [FileBytes] of the
     * file give the reader no more. Throws what [read] throws.
     */
    fun <T : Any> ask(stop: CancellationSignal, givenUp: CancellationSignal, read: () -> T?): T? {
        val answer = FutureTask(read)
        val reader = thread(isDaemon = true, name = NAME) { answer.run() }
        // Short waits, each counted as it ends: an app that Android paused in one goes on with the rest of them.
        var waited = 0L
        while (waited < mostMillis && !stop.isCanceled) {
            try {
                return answer.get(WAIT_MILLIS, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                waited += WAIT_MILLIS
            } catch (failed: ExecutionException) {
                throw failed.cause ?: failed
            }
        }
        givenUp.cancel()
        // It works on with what the rest of the phone leaves it, until it is done or the app ends.
        reader.priority = Thread.MIN_PRIORITY
        // What it still answers is kept nowhere: it can be a decrypted picture, and the app can be locked by now.
        // If that comes too late, the reader has just ended, and none is left behind.
        if (answer.cancel(false)) {
            leftBehind.removeIf { !it.isAlive }
            leftBehind += reader
        }
        return null
    }

    companion object {
        /** The name of the thread. */
        const val NAME: String = "file-reader"
        private const val WAIT_MILLIS = 50L
    }
}
