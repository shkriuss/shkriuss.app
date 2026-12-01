package app.shkriuss.core.testing

import app.shkriuss.core.testing.InstrumentedTestRunner.Companion.FAILED
import app.shkriuss.core.testing.InstrumentedTestRunner.Companion.PASSED
import org.junit.Assert.assertEquals
import org.junit.AssumptionViolatedException
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.Result
import org.junit.runner.notification.Failure

/**
 * Shows when the runner on the emulator writes [PASSED] as its last line
 * ([InstrumentedTestRunner.verdictOf]). JUnit counts a test that
 * `assume…` skipped as run, so a module whose every test is skipped must
 * still fail.
 *
 * The results are counted by JUnit's own [Result], fed the events a run
 * would send.
 */
class InstrumentedTestVerdictTest {
    /** A JUnit result of tests that [passed], were [skipped] by their own condition, and [failed]. */
    private fun resultOf(passed: Int = 0, skipped: Int = 0, failed: Int = 0): Result {
        val result = Result()
        val listener = result.createListener()
        var number = 0
        fun run(during: (Description) -> Unit) {
            val test = Description.createTestDescription("SampleTest", "test${number++}")
            listener.testStarted(test)
            during(test)
            listener.testFinished(test)
        }
        repeat(passed) { run {} }
        repeat(skipped) { run { listener.testAssumptionFailure(Failure(it, AssumptionViolatedException("not here"))) } }
        repeat(failed) { run { listener.testFailure(Failure(it, AssertionError("wrong"))) } }
        return result
    }

    @Test
    fun testsThatPassPass() {
        assertEquals(PASSED, InstrumentedTestRunner.verdictOf(resultOf(passed = 3)))
    }

    @Test
    fun oneSkippedTestBesideOthersThatPassPasses() {
        assertEquals(PASSED, InstrumentedTestRunner.verdictOf(resultOf(passed = 2, skipped = 1)))
    }

    @Test
    fun testsThatAreAllSkippedFail() {
        val result = resultOf(skipped = 3)
        // JUnit counts them as run and the run as successful.
        assertEquals(3, result.runCount)
        assertEquals(true, result.wasSuccessful())
        assertEquals(FAILED, InstrumentedTestRunner.verdictOf(result))
    }

    @Test
    fun oneFailedTestFails() {
        assertEquals(FAILED, InstrumentedTestRunner.verdictOf(resultOf(passed = 5, failed = 1)))
        assertEquals(FAILED, InstrumentedTestRunner.verdictOf(resultOf(skipped = 1, failed = 1)))
    }

    @Test
    fun noTestFails() {
        assertEquals(FAILED, InstrumentedTestRunner.verdictOf(resultOf()))
    }

    @Test
    fun testsThatCouldNotStartFail() {
        assertEquals(FAILED, InstrumentedTestRunner.verdictOf(null))
    }
}
