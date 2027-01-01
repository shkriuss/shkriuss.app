package app.shkriuss.core.photos.files

import android.os.CancellationSignal
import android.os.OperationCanceledException
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

/**
 * Asks the storage app behind one picked file, on a thread of its own.
 * That app can take minutes, as when it fetches the file first or its
 * network is gone, and it need not listen to [stop]. Android has no way to
 * end every such wait. So a stop ends the wait for the answer, and leaves
 * the thread behind: it closes the file as soon as the answer comes.
 */
internal class ProviderThread(private val stop: CancellationSignal) : Closeable {
    private val questions = Executors.newSingleThreadExecutor { Thread(it, NAME).apply { isDaemon = true } }

    @Volatile
    private var file: InputStream? = null

    /** Opens [picked]. [close] closes it, also if it opens only after the stop. */
    fun open(picked: PickedFile): InputStream = ask { picked.open(stop).also { file = it } }

    /**
     * The answer to [question]. Throws what the question throws, or an
     * [OperationCanceledException] as soon as [stop] is cancelled: what the
     * question does after that reaches nobody.
     */
    fun <T> ask(question: () -> T): T {
        val answer = FutureTask(question)
        stop.setOnCancelListener { answer.cancel(false) }
        try {
            questions.execute(answer)
            return answer.get()
        } catch (_: CancellationException) {
            throw OperationCanceledException()
        } catch (failed: ExecutionException) {
            throw failed.cause ?: failed
        } finally {
            stop.setOnCancelListener(null)
        }
    }

    /** Closes the file and ends the thread. It waits for neither: a storage app can also keep the one waiting that closes its file. */
    override fun close() {
        questions.execute { closeQuietly(file) }
        questions.shutdown()
        // A read of a pipe that still waits ends when another thread closes the pipe.
        if (stop.isCanceled) thread(isDaemon = true, name = NAME) { closeQuietly(file) }
    }

    private fun closeQuietly(file: InputStream?) {
        try {
            file?.close()
        } catch (_: IOException) {
            // It was only read: every byte that was asked for came, or the file is refused.
        } catch (_: RuntimeException) {
            // As above, from a provider that fails in its own way.
        }
    }

    internal companion object {
        const val NAME = "picked-file"
    }
}
