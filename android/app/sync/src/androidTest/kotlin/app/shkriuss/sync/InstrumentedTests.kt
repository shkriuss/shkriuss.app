package app.shkriuss.sync

import org.junit.runner.RunWith
import org.junit.runners.Suite

/**
 * Every test of this module that runs on the emulator. The runner in
 * `core/testing` runs this class and nothing else, so a test class that is
 * not listed here would not run. `./gradlew check` fails for such a class
 * (`checkInstrumentedTestSuite`).
 *
 * [NeverOpenedDataAppTest] runs first: it needs a Water that has never
 * run, and the other tests start Water.
 */
@RunWith(Suite::class)
@Suite.SuiteClasses(
    NeverOpenedDataAppTest::class,
    DataAppsOnAndroidTest::class,
)
class InstrumentedTests
