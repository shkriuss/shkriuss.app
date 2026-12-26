package app.shkriuss.core.data

import app.shkriuss.core.testing.TestClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The clock of the screens of every app: it reads the phone's clock again
 * after each wait while a screen watches, and when a screen asks. With no
 * screen it does nothing. All of it runs on the thread of the test, so a
 * test sees at once what follows a step, and that nothing does.
 */
class ScreenClockTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val clock = TestClock(THE_TIME)
    private var reads = 0

    /** How long the next wait is. */
    private var next = 60_000L

    /** Every wait that began, and those that did not end yet. */
    private val waits = mutableListOf<Long>()
    private val open = mutableListOf<CompletableDeferred<Unit>>()

    private val screens = ScreenClock(
        scope,
        read = {
            reads++
            "at ${clock.nowMillis}"
        },
        millisToNext = { next },
        wait = { millis ->
            waits += millis
            val end = CompletableDeferred<Unit>().also(open::add)
            try {
                end.await()
            } finally {
                open -= end
            }
        },
    )

    @After
    fun close() = scope.cancel()

    /** A screen that watches, and what it shows. */
    private fun watch(shown: MutableList<String> = mutableListOf()) = scope.launch { screens.reading.collect(shown::add) }

    @Test
    fun itReadsTheClockWhenItIsMade() {
        assertEquals("at $THE_TIME", screens.reading.value)
        assertEquals(1, reads)
    }

    @Test
    fun withNoScreenItWaitsForNothing() {
        clock.advanceBy(5_000L)

        assertEquals(emptyList<Long>(), waits)
        assertEquals(1, reads)
        assertEquals("what it read last", "at $THE_TIME", screens.reading.value)
    }

    @Test
    fun aScreenThatStartsToWatchSeesTheClockOfThatMoment() {
        clock.advanceBy(5_000L)

        watch()

        assertEquals("at ${THE_TIME + 5_000L}", screens.reading.value)
    }

    @Test
    fun whileAScreenWatchesItReadsTheClockAfterEachWait() {
        val shown = mutableListOf<String>()
        watch(shown)
        assertEquals(listOf(60_000L), waits)

        clock.advanceBy(60_000L)
        next = 30_000L
        open.single().complete(Unit)
        clock.advanceBy(30_000L)
        next = 1_000L
        open.single().complete(Unit)

        assertEquals("the app says before each wait how long it is", listOf(60_000L, 30_000L, 1_000L), waits)
        assertEquals(listOf("at $THE_TIME", "at ${THE_TIME + 60_000L}", "at ${THE_TIME + 90_000L}"), shown)
    }

    @Test
    fun aSecondScreenStartsNoSecondWait() {
        watch()
        val readsOfOne = reads

        val second = watch()

        assertEquals(readsOfOne, reads)
        assertEquals(1, waits.size)
        second.cancel()
        assertEquals("the first screen still watches", 1, open.size)
        assertEquals(1, waits.size)
    }

    @Test
    fun theWaitEndsWithTheLastScreenAndBeginsAgainWithTheNext() {
        val screen = watch()
        assertEquals(1, open.size)

        screen.cancel()

        assertEquals("nobody watches, so nothing waits", 0, open.size)
        val readsBefore = reads
        clock.advanceBy(7_000L)
        assertEquals(readsBefore, reads)

        watch()
        assertEquals("at ${THE_TIME + 7_000L}", screens.reading.value)
        assertEquals(2, waits.size)
    }

    @Test
    fun checkReadsTheClockAtOnceForEveryScreen() {
        val shown = mutableListOf<String>()
        watch(shown)
        clock.advanceBy(1_000L)

        assertEquals("at ${THE_TIME + 1_000L}", screens.check())

        assertEquals("at ${THE_TIME + 1_000L}", shown.last())
        assertEquals("the wait goes on", 1, open.size)
        assertEquals(1, waits.size)
    }

    @Test
    fun checkWorksWithNoScreenToo() {
        clock.advanceBy(1_000L)

        assertEquals("at ${THE_TIME + 1_000L}", screens.check())

        assertEquals("at ${THE_TIME + 1_000L}", screens.reading.value)
        assertEquals(0, waits.size)
    }

    @Test
    fun theNextWholeMinuteIsAtMostAMinuteAndAtLeastASecondAway() {
        val expected = mapOf(
            0L to 60_000L,
            1L to 59_999L,
            30_000L to 30_000L,
            58_999L to 1_001L,
            59_000L to 1_000L,
            // So near that the read could still show the minute before.
            59_001L to 1_000L,
            59_999L to 1_000L,
            60_000L to 60_000L,
            THE_TIME + 45_000L to 15_000L,
            // A clock set before 1970.
            -1L to 1_000L,
            -30_000L to 30_000L,
            -60_000L to 60_000L,
        )
        expected.forEach { (now, millis) -> assertEquals("at $now", millis, TestClock(now).millisToNextMinute()) }
    }

    private companion object {
        /** 2026-01-01T00:00:00Z. */
        const val THE_TIME = 1_767_225_600_000L
    }
}
