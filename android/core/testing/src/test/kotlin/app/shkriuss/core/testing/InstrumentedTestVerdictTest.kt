package app.shkriuss.core.testing

import app.shkriuss.core.testing.InstrumentedTestRunner.Companion.FAILED
import app.shkriuss.core.testing.InstrumentedTestRunner.Companion.PASSED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Result
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunNotifier

/**
 * Shows when the runner on the emulator writes [PASSED] as its last line
 * ([InstrumentedTestRunner.verdictOf], with the passed tests that its
 * [InstrumentedTestRunner.Reporter] counts). JUnit counts a test that
 * `assume…` skipped as run, so a run whose every test is skipped must
 * still fail. A class skipped in `@BeforeClass` must not count against
 * the tests that passed.
 *
 * The skips are real JUnit runs of the samples below, as the runner runs
 * its suite. Gradle runs the samples too: one passes, the others are
 * skipped. A failure is sent through JUnit's own [RunNotifier], so that
 * no sample fails when Gradle runs it.
 */
class InstrumentedTestVerdictTest {
    /** The lines a run wrote, and its verdict. */
    private class Run(val lines: List<String>, val verdict: String) {
        /** Whether a line starts with [outcome] and names [what]. The samples are named with this class before them. */
        fun has(outcome: String, what: String) = lines.any { it.startsWith(outcome) && what in it }
    }

    /** Runs [classes] with JUnit and the runner's own reporter, as the runner does. */
    private fun run(vararg classes: Class<*>): Run {
        val lines = mutableListOf<String>()
        val reporter = InstrumentedTestRunner.Reporter { lines += it }
        val result = JUnitCore().apply { addListener(reporter) }.run(*classes)
        return Run(lines, InstrumentedTestRunner.verdictOf(result, reporter.testsThatPassed))
    }

    /** Sends the events of a test that passes and one that fails, as JUnit would. */
    private fun runWithAFailure(): Run {
        val lines = mutableListOf<String>()
        val reporter = InstrumentedTestRunner.Reporter { lines += it }
        val result = Result()
        val notifier = RunNotifier().apply {
            addListener(result.createListener())
            addListener(reporter)
        }
        val passes = Description.createTestDescription("SampleTest", "passes")
        notifier.fireTestStarted(passes)
        notifier.fireTestFinished(passes)
        val fails = Description.createTestDescription("SampleTest", "fails")
        notifier.fireTestStarted(fails)
        notifier.fireTestFailure(Failure(fails, AssertionError("wrong")))
        notifier.fireTestFinished(fails)
        return Run(lines, InstrumentedTestRunner.verdictOf(result, reporter.testsThatPassed))
    }

    @Test
    fun aTestThatPassesPasses() {
        val run = run(PassingSample::class.java)
        assertEquals(PASSED, run.verdict)
        assertTrue(run.lines.toString(), run.has("OK    ", "PassingSample.passes"))
    }

    @Test
    fun testsThatAreAllSkippedFail() {
        val run = run(EveryTestSkippedSample::class.java)
        assertEquals(FAILED, run.verdict)
        assertTrue(run.lines.toString(), run.has("SKIP  ", "EveryTestSkippedSample.skipped"))
    }

    @Test
    fun aSkippedTestBesideOneThatPassesPasses() {
        assertEquals(PASSED, run(EveryTestSkippedSample::class.java, PassingSample::class.java).verdict)
    }

    @Test
    fun aClassSkippedInBeforeClassBesideATestThatPassesPasses() {
        // JUnit counts the class as one skip and none of its tests as run.
        val run = run(WholeClassSkippedSample::class.java, PassingSample::class.java)
        assertEquals(PASSED, run.verdict)
        assertTrue(run.lines.toString(), run.has("SKIP  ", "WholeClassSkippedSample (every test of the class)"))
    }

    @Test
    fun aClassSkippedInBeforeClassAloneFails() {
        assertEquals(FAILED, run(WholeClassSkippedSample::class.java).verdict)
    }

    @Test
    fun aFailedTestFails() {
        val run = runWithAFailure()
        assertEquals(FAILED, run.verdict)
        assertTrue(run.lines.toString(), run.has("FAIL  ", "SampleTest.fails"))
    }

    @Test
    fun noTestFails() {
        assertEquals(FAILED, run().verdict)
    }

    @Test
    fun testsThatCouldNotStartFail() {
        assertEquals(FAILED, InstrumentedTestRunner.verdictOf(null, testsThatPassed = 3))
    }

    /** A sample with one test that passes. */
    class PassingSample {
        @Test
        fun passes() {
            assertTrue(true)
        }
    }

    /** A sample whose only test skips itself. */
    class EveryTestSkippedSample {
        @Test
        fun skipped() {
            assumeTrue("not here", false)
        }
    }

    /** A sample whose class is skipped in `@BeforeClass`, before its two tests start. */
    class WholeClassSkippedSample {
        @Test
        fun first() {
            assertTrue(true)
        }

        @Test
        fun second() {
            assertTrue(true)
        }

        companion object {
            @BeforeClass
            @JvmStatic
            fun skipTheClass() {
                assumeTrue("not on this Android", false)
            }
        }
    }
}
