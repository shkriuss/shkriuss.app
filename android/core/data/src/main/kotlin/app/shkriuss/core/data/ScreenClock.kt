package app.shkriuss.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The phone's clock for the screens of an app: one source that every
 * ViewModel observes, so that no two screens disagree about which day is
 * today.
 *
 * While someone observes [reading], it reads the clock again after each
 * wait, and when a screen comes to the front ([check]). Android tells no
 * screen that the clock or the time zone was changed, so a change shows
 * after the wait at the latest. No app waits longer than a minute. With no
 * observer it waits for nothing.
 *
 * [scope] lives as long as the app. The app gives the rest: [read] reads
 * the clock, as the value that its screens need, and [millisToNext] says
 * how many milliseconds after a read the next one is, for most apps
 * [millisToNextMinute]. [wait] waits that long. Tests pass their own.
 */
class ScreenClock<T>(
    scope: CoroutineScope,
    private val read: () -> T,
    private val millisToNext: () -> Long,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
) {
    private val current = MutableStateFlow(read())

    /** What the clock showed when it was read last. */
    val reading: StateFlow<T> = current.asStateFlow()

    init {
        scope.launch {
            current.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { observed ->
                while (observed) {
                    check()
                    wait(millisToNext())
                }
            }
        }
    }

    /** Reads the clock now, for [reading] too, and returns what it shows. The screens call it each time they come to the front. */
    fun check(): T = read().also { current.value = it }
}

/** How long until the next whole minute of this clock, in milliseconds, at least one second. */
fun Clock.millisToNextMinute(): Long =
    (MILLIS_PER_MINUTE - Math.floorMod(nowMillis(), MILLIS_PER_MINUTE)).coerceAtLeast(MIN_WAIT_MILLIS)

private const val MILLIS_PER_MINUTE = 60_000L
private const val MIN_WAIT_MILLIS = 1_000L
