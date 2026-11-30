package app.shkriuss.core.testing

import app.shkriuss.core.data.Clock

/**
 * A [Clock] that a test sets and moves by hand. It moves by itself only
 * if the test sets [stepEachRead].
 */
class TestClock(
    /** The time it starts at, in milliseconds since 1970-01-01T00:00:00Z. */
    var nowMillis: Long = START_MILLIS,
) : Clock {
    /**
     * How far the clock moves after each read, as a real clock moves
     * between two writes: forward, or back with a negative number. 0, the
     * default, keeps it still.
     */
    var stepEachRead: Long = 0

    override fun nowMillis(): Long = nowMillis.also { nowMillis += stepEachRead }

    /** Moves the clock forward, or back with a negative [millis]. */
    fun advanceBy(millis: Long) {
        nowMillis += millis
    }

    /** The default start time. */
    companion object {
        /** 2026-01-01T00:00:00Z. */
        const val START_MILLIS: Long = 1_767_225_600_000L
    }
}
