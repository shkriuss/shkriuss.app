package app.shkriuss.feature.drive

import android.database.SQLException
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.RecordTimes
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How long an item still stays in the trash. */
object TrashAge {
    private const val DAY = 24L * 60 * 60 * 1_000

    /**
     * "12 days left", or 0 for "Less than a day left". A day that began
     * counts, so an item that was just moved there has 30. One from a clock
     * that was ahead has 30 too.
     */
    fun daysLeft(trashedAt: Long, now: Long): Int {
        val left = (DriveLimits.TRASH_MILLIS - (now - trashedAt)).coerceIn(0, DriveLimits.TRASH_MILLIS)
        return if (left < DAY) 0 else ((left + DAY - 1) / DAY).toInt()
    }
}

/**
 * Erases what was in the trash for 30 days (docs/apps/drive/spec.md, "The
 * trash", points 3 and 4). A wrong clock must not empty it: after a time
 * that went back, after more than a week without a look and with no last
 * look, nothing is erased by age for a day. So a clock that jumps ahead,
 * and is put right within a day, erases nothing.
 */
class TrashByAge(
    private val repository: DriveRepository,
    private val phone: DriveOnPhone,
    private val clock: Clock,
    /** True while files are added or a backup runs: then nothing is erased, and whoever ends that looks again. */
    private val isBusy: () -> Boolean = { false },
) {
    private val turn = Mutex()

    /**
     * One look: at each start, when Drive comes to the screen, and each
     * hour while it shows. What the phone or the database refuses is tried
     * again at the next one.
     */
    suspend fun look(): Unit = turn.withLock {
        val now = now()
        val times = timesAt(now, phone.trash())
        // The phone-only file first: if the app stops in between, the next look erases.
        if (!phone.keepTrash(times) || now < times.from || isBusy()) return
        try {
            repository.eraseOlder(now)
        } catch (_: SQLException) {
            // Nothing changed.
        }
    }

    /** Nothing is erased by age for a day: call it before a restore writes, and after it. False if the phone could not store it. */
    suspend fun waitADay(): Boolean = turn.withLock { now().let { phone.keepTrash(TrashTimes(seen = it, from = it + WAIT_MILLIS)) } }

    /** Looks, and again each hour, until it is cancelled. */
    suspend fun lookEachHour(wait: suspend (Long) -> Unit = { delay(it) }) {
        while (true) {
            look()
            wait(HOUR)
        }
    }

    private fun now(): Long = clock.nowMillis().coerceIn(0, RecordTimes.LAST_MILLIS - WAIT_MILLIS)

    private companion object {
        const val HOUR = 60L * 60 * 1_000
        const val WAIT_MILLIS = 24 * HOUR
        const val LONGEST_PAUSE_MILLIS = 7 * 24 * HOUR

        /** What the phone-only file holds after a look at [now], when it held [last]. */
        fun timesAt(now: Long, last: TrashTimes?): TrashTimes {
            val isSure = last != null && now >= last.seen && now - last.seen <= LONGEST_PAUSE_MILLIS
            // A wait is never longer than a day.
            val from = if (isSure) last.from.coerceAtMost(now + WAIT_MILLIS) else now + WAIT_MILLIS
            return TrashTimes(seen = now, from = from)
        }
    }
}
