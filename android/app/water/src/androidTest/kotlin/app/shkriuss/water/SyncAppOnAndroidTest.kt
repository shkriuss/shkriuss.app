package app.shkriuss.water

import android.os.Handler
import android.os.Looper
import app.shkriuss.core.security.SyncAppCheck
import app.shkriuss.core.security.syncAppCheck
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppCalls
import app.shkriuss.core.testing.TestDevice
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
        assertAnswersThatItHasNotJoined(stateOnceSyncAnswers(), "A Sync that was force-stopped")
        assertFalse("Android still holds Sync stopped after it answered", packages.isPackageStopped(SYNC))
    }

    /**
     * The call that [stateOnceSyncAnswers] rides out, made to happen: while
     * Water's main thread stands still, Android cannot tell Water that
     * Sync's provider died, so the call after the force-stop must take the
     * connection of the call before it.
     */
    @Test
    fun aCallOverTheOldConnectionToAStoppedSyncGetsNoAnswerAndALaterCallIsAnswered() {
        val overTheOldConnection = whileTheMainThreadStandsStill {
            assertAnswersThatItHasNotJoined(stateOnceSyncAnswers(), "Sync")
            TestDevice.shell("am force-stop $SYNC")
            calls.state()
        }
        assertEquals("What a call over Water's old connection gave, right after Android stopped Sync", SyncAppAnswer.NoAnswer, overTheOldConnection)
        assertAnswersThatItHasNotJoined(stateOnceSyncAnswers(), "A Sync that was force-stopped, after the call that got no answer")
        assertFalse("Android still holds Sync stopped after it answered", packages.isPackageStopped(SYNC))
    }

    /** Sync was never joined to a server on the emulator, so its `state` says so. */
    private fun assertAnswersThatItHasNotJoined(answer: SyncAppAnswer, which: String) {
        assertTrue("$which gave Water no state: $answer", answer is SyncAppAnswer.Answered)
        assertFalse("$which says that it has joined a server", (answer as SyncAppAnswer.Answered).state.joined)
    }

    /**
     * Sync's `state`, asked again for up to [ANSWER_MILLIS] while a call
     * gets no answer. Android keeps Water's connection to Sync's provider
     * for a second after a call. A call that still takes that connection
     * right after a force-stop goes to the process that Android is
     * stopping, and gets no answer. Once Android has told Water that the
     * provider died, a call asks for a new connection, which starts Sync
     * (docs/development/emulator-tests.md, "Between two apps").
     */
    private fun stateOnceSyncAnswers(): SyncAppAnswer {
        var answer: SyncAppAnswer = SyncAppAnswer.NoAnswer
        TestDevice.waitUntil(ANSWER_MILLIS) {
            answer = calls.state()
            answer != SyncAppAnswer.NoAnswer
        }
        return answer
    }

    /**
     * Runs [block] on the test's thread while Water's main thread does
     * nothing else, and gives what [block] gives. What Android sends to
     * the main thread meanwhile waits until [block] has ended.
     */
    private fun <T> whileTheMainThreadStandsStill(block: () -> T): T {
        val standsStill = CountDownLatch(1)
        val blockEnded = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            standsStill.countDown()
            blockEnded.await(MAIN_THREAD_MILLIS, TimeUnit.MILLISECONDS)
        }
        try {
            assertTrue("Water's main thread did not take the test's task", standsStill.await(MAIN_THREAD_MILLIS, TimeUnit.MILLISECONDS))
            return block()
        } finally {
            blockEnded.countDown()
        }
    }

    private companion object {
        const val SYNC = "app.shkriuss.sync"

        /** How long Android may take to note that an app was stopped. */
        const val STOP_MILLIS = 10_000L

        /** How long Sync may take to answer after a call that got no answer. */
        const val ANSWER_MILLIS = 5_000L

        /** The longest that a test holds Water's main thread. */
        const val MAIN_THREAD_MILLIS = 30_000L
    }
}
