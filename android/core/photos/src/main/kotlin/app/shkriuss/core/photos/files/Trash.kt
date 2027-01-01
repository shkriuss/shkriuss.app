package app.shkriuss.core.photos.files

import android.database.SQLException
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.RecordTimes
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How long what an app of large files moved to its trash still stays there. */
object TrashAge {
    /** How long it stays in all: 30 days, of 24 hours each. */
    const val MILLIS: Long = 30L * 24 * 60 * 60 * 1_000

    private const val DAY = 24L * 60 * 60 * 1_000

    /**
     * "12 days left", or 0 for "Less than a day left". A day that began
     * counts, so an item that was just moved there has 30. One from a clock
     * that was ahead has 30 too.
     */
    fun daysLeft(trashedAt: Long, now: Long): Int {
        val left = (MILLIS - (now - trashedAt)).coerceIn(0, MILLIS)
        return if (left < DAY) 0 else ((left + DAY - 1) / DAY).toInt()
    }
}

/**
 * Erases what was in the trash for 30 days ("The trash", points 3 and 4, in
 * docs/apps/drive/spec.md). A wrong clock must not empty it: after a time
 * that went back and with no last look, nothing is erased by age for a day.
 * After more than a day without a look, only what was old enough at the
 * last one is erased, and nothing else for a day. So one clock that jumps
 * ahead, and is put right within a day, erases nothing more than a day too
 * early, and the trash of an app that is opened rarely still empties itself.
 */
class TrashByAge(
    private val phone: FilesOnPhone,
    private val clock: Clock,
    /** True while files are added or a backup runs: then nothing is erased, and whoever ends that looks again. */
    private val isBusy: () -> Boolean,
    /** Erases, for good, every item that went to the trash at [TrashAge.MILLIS] before the time it gets, or earlier. */
    private val eraseOlder: suspend (time: Long) -> Unit,
) {
    private val turn = Mutex()

    /**
     * One look: at each start, when the app comes to the screen, and each
     * hour while it shows. What the phone or the database refuses is tried
     * again at the next one.
     */
    suspend fun look(): Unit = turn.withLock {
        val now = now()
        val last = phone.trash()
        // Both looks find it old enough. If it can't be erased now, this look does not count, and the next one tries it again.
        if (last != null && now - last.seen > LONGEST_PAUSE_MILLIS && !erase(last.seen)) return
        val times = timesAt(now, last)
        // The phone-only file first: if the app stops in between, the next look erases.
        if (phone.keepTrash(times) && now >= times.from) erase(now)
    }

    /** Erases what was in the trash for 30 days at [time]. False if the app is busy, or the database refused it: then nothing changed. */
    private suspend fun erase(time: Long): Boolean {
        if (isBusy()) return false
        return try {
            eraseOlder(time)
            true
        } catch (_: SQLException) {
            false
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
        const val LONGEST_PAUSE_MILLIS = 24 * HOUR

        /** What the phone-only file holds after a look at [now], when it held [last]. */
        fun timesAt(now: Long, last: TrashTimes?): TrashTimes {
            val isSure = last != null && now >= last.seen && now - last.seen <= LONGEST_PAUSE_MILLIS
            // A wait is never longer than a day.
            val from = if (isSure) last.from.coerceAtMost(now + WAIT_MILLIS) else now + WAIT_MILLIS
            return TrashTimes(seen = now, from = from)
        }
    }
}
