package app.shkriuss.core.testing

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import java.io.PrintWriter
import java.io.StringWriter
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Result
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener

/**
 * Runs a module's instrumented tests on an emulator. It is the project's
 * own runner: Android's `Instrumentation` and JUnit 4, and no test library
 * (ADR 0028).
 *
 * 1. It runs one class: the JUnit suite `InstrumentedTests` in the
 *    module's package. The test APK of the module `a.b` has the package
 *    `a.b.test`, so the suite is `a.b.InstrumentedTests`. A test class
 *    that the suite does not list would not run. The build check
 *    `checkInstrumentedTestSuite` fails for such a class.
 * 2. It writes one line per test, and the stack trace of each failure, to
 *    the output of `am instrument -w` and to the system log.
 * 3. Its last line is [PASSED] only if at least one test ran to its end
 *    without being skipped, and none failed ([verdictOf]). The CI job
 *    reads only the last line that is not empty, and fails when the pass
 *    line stands on any other line too. `am instrument` itself ends
 *    without an error also when a test fails or the process crashes.
 * 4. A class skipped as a whole, by `assume…` in `@BeforeClass` or a
 *    `@ClassRule`, gets one `SKIP` line of its own.
 *
 * Tests reach the device through [TestDevice].
 */
class InstrumentedTestRunner : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    /** Runs on the instrumentation's own thread, so tests may wait. */
    override fun onStart() {
        // Android has finished starting the test APK when its main thread is idle.
        waitForIdleSync()
        TestDevice.attach(this, ::report)
        val reporter = Reporter(::report)
        val result = try {
            val suite = Class.forName(context.packageName.removeSuffix(TEST_PACKAGE_ENDING) + SUITE_ENDING)
            JUnitCore().apply { addListener(reporter) }.run(suite)
        } catch (failed: Throwable) {
            report("The tests could not start.\n${stackTraceOf(failed)}")
            null
        }
        val summary = summaryOf(result, reporter.testsThatPassed)
        finish(Activity.RESULT_OK, Bundle().apply { putString(REPORT_KEY_STREAMRESULT, summary) })
    }

    private fun summaryOf(result: Result?, testsThatPassed: Int): String {
        if (result == null) return FAILED
        val counts = "${result.runCount} tests, ${result.failureCount} failed, " +
            "${result.assumptionFailureCount} skipped by their own condition, ${result.ignoreCount} ignored"
        Log.i(LOG_TAG, counts)
        return "\n$counts\n${verdictOf(result, testsThatPassed)}"
    }

    /** One piece of text for the output of `am instrument -w`, and for the system log. */
    private fun report(text: String) {
        text.lineSequence().forEach { Log.i(LOG_TAG, it) }
        sendStatus(0, Bundle().apply { putString(REPORT_KEY_STREAMRESULT, text + "\n") })
    }

    /** Turns JUnit's events into one line per test, and counts the tests that passed. */
    internal class Reporter(private val report: (String) -> Unit) : RunListener() {
        private var outcome = OK
        private var startedAt = 0L

        /** The tests that ran to their end with no failure and no skip. */
        var testsThatPassed = 0
            private set

        override fun testStarted(description: Description) {
            outcome = OK
            startedAt = System.nanoTime()
            report("START ${nameOf(description)}")
        }

        override fun testFailure(failure: Failure) {
            outcome = "FAIL "
            report(stackTraceOf(failure.exception))
        }

        override fun testAssumptionFailure(failure: Failure) {
            outcome = "SKIP "
            report("      ${failure.message}")
            // A skip in @BeforeClass or a @ClassRule skips the whole class.
            // JUnit then sends no start and no end for its tests.
            if (failure.description.methodName == null) {
                report("SKIP  ${failure.description.className.substringAfterLast('.')} (every test of the class)")
            }
        }

        override fun testFinished(description: Description) {
            if (outcome == OK) testsThatPassed++
            val seconds = (System.nanoTime() - startedAt) / NANOS_PER_SECOND
            report("$outcome ${nameOf(description)} ($seconds s)")
        }

        override fun testIgnored(description: Description) {
            report("IGNORED ${nameOf(description)}")
        }

        private fun nameOf(description: Description): String =
            "${description.className.substringAfterLast('.')}.${description.methodName}"

        private companion object {
            const val OK = "OK   "
            const val NANOS_PER_SECOND = 1_000_000_000L
        }
    }

    companion object {
        /**
         * The last line of the output when at least one test ran to its
         * end without being skipped, and none failed.
         */
        const val PASSED = "INSTRUMENTED_TESTS_PASSED"

        /** The last line of the output in every other case. */
        const val FAILED = "INSTRUMENTED_TESTS_FAILED"

        private const val LOG_TAG = "InstrumentedTests"
        private const val TEST_PACKAGE_ENDING = ".test"
        private const val SUITE_ENDING = ".InstrumentedTests"

        /**
         * The last line of the output: [PASSED] if at least one test
         * passed ([testsThatPassed], counted by [Reporter]) and none
         * failed, [FAILED] otherwise, also when the tests could not start
         * ([result] null). JUnit counts a test that `assume…` skipped as
         * run, so its own counts cannot tell: a module whose every test is
         * skipped would pass, and a class skipped in `@BeforeClass` is
         * counted as a skip but not as run.
         */
        internal fun verdictOf(result: Result?, testsThatPassed: Int): String =
            if (result != null && testsThatPassed > 0 && result.wasSuccessful()) PASSED else FAILED

        private fun stackTraceOf(failed: Throwable): String =
            StringWriter().also { failed.printStackTrace(PrintWriter(it)) }.toString().trimEnd()
    }
}
