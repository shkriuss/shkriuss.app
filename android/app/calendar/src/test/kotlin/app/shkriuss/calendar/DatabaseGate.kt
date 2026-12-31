package app.shkriuss.calendar

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext

/**
 * The dispatcher of the test database's work. It is open, and then hands
 * every task to [target], as Room's own dispatcher would. A test closes
 * it to hold every read and write until it opens it again, so that a
 * screen draws before its first read ends: on a phone, a read takes long
 * enough for that. The work of the services can go through a gate too, so
 * that a test knows every job of a start before the first one ends.
 */
class DatabaseGate(private val target: CoroutineDispatcher = Dispatchers.IO) : CoroutineDispatcher() {
    private val lock = Any()
    private var open = true
    private val held = ArrayList<Pair<CoroutineContext, Runnable>>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(lock) {
            if (!open) {
                held += context to block
                return
            }
        }
        target.dispatch(context, block)
    }

    /** Holds every task from now on, until [open]. */
    fun close() = synchronized(lock) { open = false }

    /** Hands on the tasks held since [close], in order, and every later one. */
    fun open() {
        val tasks = synchronized(lock) {
            open = true
            held.toList().also { held.clear() }
        }
        tasks.forEach { (context, block) -> target.dispatch(context, block) }
    }
}
