package app.shkriuss.water

import app.shkriuss.core.security.SyncAppCheck
import app.shkriuss.core.security.syncAppCheck
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppCalls
import app.shkriuss.core.testing.TestDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Water and the Sync app, each from its own APK, on a real Android
 * (docs/architecture/sync-protocol.md, "What the tests must cover", the
 * courier interface on the emulators). The tests run inside Water, so
 * Android gives each call Water's own package and certificate. The job
 * "Emulator" installs Sync signed like Water (docs/development/
 * emulator-tests.md, "Between two apps").
 *
 * Robolectric fakes the calling package, the certificates and the start
 * of another app's process. Here Android does each of them.
 */
class SyncAppOnAndroidTest {
    private val context = TestDevice.context
    private val packages = context.packageManager
    private val calls = SyncAppCalls(context)

    @Test
    fun waterFindsSyncSignedLikeItAndSyncTakesItsCalls() {
        assertEquals(SyncAppCheck.PASSED, syncAppCheck(context))
        assertTrue("Sync did not take the poke", calls.poke())
        assertAnswersThatItHasNotJoined(calls.state(), "Sync")
    }

    @Test
    fun aSyncThatWasForceStoppedAnswersWater() {
        TestDevice.shell("am force-stop $SYNC")
        assertTrue("Android did not stop Sync", TestDevice.waitUntil(STOP_MILLIS) { packages.isPackageStopped(SYNC) })
        assertAnswersThatItHasNotJoined(calls.state(), "A Sync that was force-stopped")
        assertFalse("Android still holds Sync stopped after it answered", packages.isPackageStopped(SYNC))
    }

    /** Sync was never joined to a server on the emulator, so its `state` says so. */
    private fun assertAnswersThatItHasNotJoined(answer: SyncAppAnswer, which: String) {
        assertTrue("$which gave Water no state: $answer", answer is SyncAppAnswer.Answered)
        assertFalse("$which says that it has joined a server", (answer as SyncAppAnswer.Answered).state.joined)
    }

    private companion object {
        const val SYNC = "app.shkriuss.sync"

        /** How long Android may take to note that an app was stopped. */
        const val STOP_MILLIS = 10_000L
    }
}
