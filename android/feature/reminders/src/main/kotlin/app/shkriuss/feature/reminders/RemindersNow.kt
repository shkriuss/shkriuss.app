package app.shkriuss.feature.reminders

import app.shkriuss.core.data.ScreenClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * The phone's clock for the screens of Reminders: one source that every
 * ViewModel observes, so that no two screens disagree about what is
 * upcoming, what is past and which day is today.
 *
 * While a ViewModel observes [reading], it reads the clock again:
 *
 * 1. at each whole minute, so a reminder whose time comes says "Now",
 *    and "Today" is the new day from midnight on;
 * 2. when the screen comes to the front ([check]).
 *
 * Android tells no screen that the clock or the time zone was changed, so
 * a change shows within one minute. With no observer it waits for
 * nothing. [scope] lives as long as the app. [wait] waits that many
 * milliseconds. Tests pass their own.
 */
class RemindersNow(
    time: RemindersTime,
    scope: CoroutineScope,
    wait: suspend (millis: Long) -> Unit = { delay(it) },
) {
    private val clock = ScreenClock(scope, time::reading, time::millisToNextMinute, wait)

    /** What the clock showed when it was read last. */
    val reading: StateFlow<ClockReading> = clock.reading

    /** Reads the clock now. The screen calls it each time it comes to the front. */
    fun check() {
        clock.check()
    }
}
