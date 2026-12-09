package app.shkriuss.sync

import android.content.pm.PackageManager
import app.shkriuss.core.security.courierApps
import app.shkriuss.core.security.courierPeer
import app.shkriuss.core.sync.Courier
import app.shkriuss.core.sync.ResolverCaller
import app.shkriuss.core.testing.TestDevice
import app.shkriuss.feature.sync.AndroidCouriers
import app.shkriuss.feature.sync.CourierAnswer
import app.shkriuss.sync.DataApps.REMINDERS
import app.shkriuss.sync.DataApps.WATER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Sync and two data apps, each from its own APK, on a real Android
 * (docs/architecture/sync-protocol.md, "What the tests must cover", the
 * courier interface on the emulators, point 1). The tests run inside Sync,
 * so Android gives each call Sync's own package and certificate. Water is
 * signed like Sync. Reminders is signed with a key that the job made for
 * its run alone, as an app on another signing key would be.
 *
 * Robolectric fakes the calling package, the certificates and Android's
 * lookup of a provider. Here every check reads them from Android.
 */
class DataAppsOnAndroidTest {
    private val context = TestDevice.context

    @Test
    fun syncFindsWaterSignedLikeItAndRemindersSignedOtherwise() {
        val apps = courierApps(context)
        val passed = apps.passed.map { it.packageName }
        val signedOtherwise = apps.signedOtherwise.map { it.packageName }
        assertTrue("Water did not pass: $passed", WATER in passed)
        assertFalse("Water was found signed otherwise", WATER in signedOtherwise)
        assertTrue("Reminders was not found signed otherwise: $signedOtherwise", REMINDERS in signedOtherwise)
        assertFalse("Reminders passed", REMINDERS in passed)
    }

    @Test
    fun theCheckOfSyncsOwnProviderTakesWaterAndRefusesReminders() {
        assertEquals("water", courierPeer(context, WATER)?.value)
        assertNull(courierPeer(context, REMINDERS))
    }

    @Test
    fun remindersGivesSyncNoAnswerWhereWaterAnswersTheSameCall() {
        val water = DataApps.found(WATER)
        val reminders = DataApps.found(REMINDERS)
        // Its provider is there, and Sync sees it: a call that gets nothing was refused by Reminders' own check.
        assertTrue("Sync does not see the courier provider of Reminders", declaresItsCourier(REMINDERS))

        // Past Sync's own check, as if Sync had not made it: only the data app's own check of Sync is left.
        val unchecked = AndroidCouriers(context, passesNow = { true })
        val call = DataApps.callContext()
        assertTrue("Water gave Sync no answer", unchecked.status(water, call) is CourierAnswer.Done)
        assertEquals(CourierAnswer.NoAnswer, unchecked.status(reminders, call))
        // With its own check, Sync does not call Reminders at all. Each call runs in a thread of its own.
        val called = CopyOnWriteArrayList<String>()
        val resolver = ResolverCaller(context)
        val checked = AndroidCouriers(context, caller = { packageName, method, extras ->
            called += packageName
            resolver.call(packageName, method, extras)
        })
        assertEquals(CourierAnswer.NoAnswer, checked.status(reminders, call))
        assertFalse("Sync called Reminders: $called", REMINDERS in called)
    }

    private fun declaresItsCourier(packageName: String): Boolean {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_PROVIDERS.toLong())
        return context.packageManager.getPackageInfo(packageName, flags).providers.orEmpty().any { it.authority == Courier.authority(packageName) }
    }
}
