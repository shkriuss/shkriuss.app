package app.shkriuss.feature.reminders

import android.net.Uri
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.writeBackup
import java.time.ZoneId
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Another phone with Reminders, set up with the keys of [crypto], on a
 * database of its own and the same [clock] in [zone]. Its records have
 * other IDs than those of the test's phone. Close it at the end of the
 * test.
 */
internal class AnotherPhone(private val crypto: ShkCrypto, private val clock: TestClock, zone: ZoneId) : AutoCloseable {
    private val database = memoryDatabase()

    /** The reminders of the other phone. */
    val repository = RemindersRepository(
        database,
        clock,
        IdSource.RandomUuid,
        RemindersTime(clock) { zone },
        emptyBook("another-phone"),
        work = Dispatchers.Unconfined,
    )

    /** Adds a reminder as its form does. */
    fun add(title: String, schedule: Schedule): Reminder = checkNotNull(runBlocking { repository.add(title, schedule) })

    /** Writes a backup of everything it has into the document [to]. */
    fun writeBackup(to: Uri) =
        writeBackup(crypto, RemindersServices.APP_NAME, RemindersBackupContent(database, clock, IdSource.RandomUuid), clock, to)

    override fun close() = database.close()
}

/** Runs the work of Reminders at once, on the thread that asks for it. A test can [hold] it back until [goOn]. */
internal class HeldWork : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()

    @Volatile
    private var isHeld = false

    fun hold() {
        isHeld = true
    }

    fun goOn() {
        isHeld = false
        while (true) (waiting.poll() ?: return).run()
    }

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = isHeld

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        waiting += block
    }
}
