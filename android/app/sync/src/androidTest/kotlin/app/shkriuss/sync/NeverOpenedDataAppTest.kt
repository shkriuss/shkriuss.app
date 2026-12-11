package app.shkriuss.sync

import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.sync.SyncStatus
import app.shkriuss.core.testing.TestDevice
import app.shkriuss.feature.sync.AndroidCouriers
import app.shkriuss.feature.sync.CourierAnswer
import app.shkriuss.sync.DataApps.WATER
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A data app that Android holds stopped, because it was never opened or
 * because it was force-stopped, as Sync calls it on a real Android
 * (docs/architecture/sync-protocol.md, "What the tests must cover", the
 * courier interface on the emulators, point 2, and "Assumptions", point 1).
 * Robolectric starts no process, so it cannot show this.
 *
 * It runs first in the suite: the job installs Water and opens nothing of
 * it, so Water has never run before this test's first call.
 */
class NeverOpenedDataAppTest {
    private val context = TestDevice.context
    private val packages = context.packageManager
    private val couriers = AndroidCouriers(context)

    @Test
    fun aWaterThatWasNeverOpenedAnswersSyncAndSoDoesOneThatWasForceStopped() {
        val water = DataApps.found(WATER)
        val before = DataApps.androidsLineFor(WATER)
        assertTrue("Android does not hold Water stopped before Sync's first call. Android says: $before", packages.isPackageStopped(WATER))
        assertTrue("Water was opened before this test, so it shows no Water that was never opened. Android says: $before", DataApps.neverOpened(before))

        assertAnswersThatSyncIsOff(couriers.status(water, DataApps.callContext()), "A Water that was never opened")
        assertFalse("Android still holds Water stopped after it answered", packages.isPackageStopped(WATER))

        TestDevice.shell("am force-stop $WATER")
        assertTrue("Android did not stop Water", TestDevice.waitUntil(DataApps.STOP_MILLIS) { packages.isPackageStopped(WATER) })
        assertAnswersThatSyncIsOff(statusOnceWaterAnswers(water), "A Water that was force-stopped")
    }

    /**
     * Water's `status`, asked again for up to [DataApps.ANSWER_MILLIS]
     * while a call gets no answer. Android keeps Sync's connection to
     * Water's provider for a second after a call. A call that still takes
     * that connection right after a force-stop goes to the process that
     * Android is stopping, and gets no answer. Once Android has told Sync
     * that the provider died, a call asks for a new connection, which
     * starts Water (docs/development/emulator-tests.md, "Between two
     * apps").
     */
    private fun statusOnceWaterAnswers(water: CourierApp): CourierAnswer<SyncStatus> {
        var answer: CourierAnswer<SyncStatus> = CourierAnswer.NoAnswer
        TestDevice.waitUntil(DataApps.ANSWER_MILLIS) {
            answer = couriers.status(water, DataApps.callContext())
            answer != CourierAnswer.NoAnswer
        }
        return answer
    }

    /** Water was never set up for sync, so its `status` says that sync is off in it. */
    private fun assertAnswersThatSyncIsOff(answer: CourierAnswer<SyncStatus>, which: String) {
        val status = (answer as? CourierAnswer.Done)?.value
        assertNotNull("$which gave Sync no status: $answer", status)
        assertFalse("$which says that sync is on in it", status!!.isOn)
    }
}
