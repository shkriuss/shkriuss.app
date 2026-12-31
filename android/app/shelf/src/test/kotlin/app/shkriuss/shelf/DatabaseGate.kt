package app.shkriuss.shelf

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext

/**
 * The dispatcher of the test database's work, and another one of the
 * services' work. It is open, and then hands every task to [target], as
 * Room's own dispatcher would. A test closes it to hold every read and
 * write until it opens it again: on a phone, a write can take long enough
 * to do something else meanwhile. It counts the tasks it handed on that
 * have not ended, so that a screenshot can wait until every read is in
 * and every photo is decoded ([isIdle]).
 */
class DatabaseGate(private val target: CoroutineDispatcher = Dispatchers.IO) : CoroutineDispatcher() {
    private val lock = Any()
    private var open = true
    private val held = ArrayList<Pair<CoroutineContext, Runnable>>()
    private val running = AtomicInteger(0)

    /** True while no task that was handed on runs or waits to run. A task held while closed does not count. */
    val isIdle: Boolean
        get() = running.get() == 0

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(lock) {
            if (!open) {
                held += context to block
                return
            }
        }
        handOn(context, block)
    }

    /** Holds every task from now on, until [open]. */
    fun close() = synchronized(lock) { open = false }

    /** Hands on the tasks held since [close], in order, and every later one. */
    fun open() {
        val tasks = synchronized(lock) {
            open = true
            held.toList().also { held.clear() }
        }
        tasks.forEach { (context, block) -> handOn(context, block) }
    }

    private fun handOn(context: CoroutineContext, block: Runnable) {
        running.incrementAndGet()
        try {
            target.dispatch(context) {
                try {
                    block.run()
                } finally {
                    running.decrementAndGet()
                }
            }
        } catch (failure: Throwable) {
            running.decrementAndGet()
            throw failure
        }
    }
}
