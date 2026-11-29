package app.shkriuss.core.sync

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Bundle
import app.shkriuss.core.security.SyncAppCheck
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowContentProvider

/** An app class that hands the provider the answers a test gives it. */
class TestCourierHost : Application(), CourierHost {
    override lateinit var courier: CourierAnswers
}

/**
 * The courier provider of every data app (docs/architecture/sync-protocol.md,
 * "No permission of our own"): only the Sync app of the same build kind,
 * signed with exactly this app's certificate, gets an answer. And a data
 * app's own calls to the Sync app: only one that passes is called, and
 * only an answer that keeps its layout counts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestCourierHost::class)
class CourierProviderTest : SyncTest() {
    private val app = RuntimeEnvironment.getApplication()
    private val packages = shadowOf(app.packageManager)
    private val suiteCertificate = byteArrayOf(1, 2, 3, 4, 5)
    private val otherCertificate = byteArrayOf(9, 8, 7)

    private fun signing(certificate: ByteArray) = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature(certificate))) }

    private fun install(packageName: String, certificate: ByteArray) {
        packages.installPackage(
            PackageInfo().apply {
                this.packageName = packageName
                applicationInfo = ApplicationInfo().apply { this.packageName = packageName }
                signingInfo = signing(certificate)
            },
        )
    }

    @Before
    fun signThisAppWithTheSuiteKey() {
        packages.getInternalMutablePackageInfo(app.packageName).signingInfo = signing(suiteCertificate)
    }

    private fun extras(device: TestDevice) = Bundle().apply {
        val call = device.call()
        putInt(Courier.VERSION_KEY, Courier.VERSION)
        putByteArray(Courier.SERVER_ID, call.serverId.toBytes())
        putByteArray(Courier.EPOCH, call.epoch.toBytes())
        putByteArray(Courier.DEVICE_ID, call.deviceId.toBytes())
        putInt(Courier.KEY_ID, call.serverKeyId.value)
    }

    @Test
    fun theProviderAnswersOnlyTheSyncAppSignedWithThisCertificate() = runBlocking<Unit> {
        val phone = device("phone")
        (app as TestCourierHost).courier = CourierAnswers(phone.client)
        install("app.shkriuss.sync", suiteCertificate)
        install("app.shkriuss.sync.preview", suiteCertificate)
        install("app.shkriuss.water", suiteCertificate)
        install("app.shkriuss.thief", otherCertificate)
        val provider = Robolectric.setupContentProvider(CourierProvider::class.java, "${app.packageName}.courier")
        val shadow = Shadow.extract<ShadowContentProvider>(provider)

        assertNull("Android named no caller", provider.call(Courier.STATUS, null, extras(phone)))
        shadow.setCallingPackage("app.shkriuss.sync")
        assertNotNull(provider.call(Courier.STATUS, null, extras(phone))?.getByteArray(Courier.BYTES))
        assertNull("another call", provider.call(Courier.STATE, null, extras(phone)))
        listOf("app.shkriuss.sync.preview", "app.shkriuss.water", "app.shkriuss.thief", "app.shkriuss.missing", app.packageName).forEach {
            shadow.setCallingPackage(it)
            assertNull(it, provider.call(Courier.STATUS, null, extras(phone)))
        }
        packages.getInternalMutablePackageInfo("app.shkriuss.sync").signingInfo = signing(otherCertificate)
        shadow.setCallingPackage("app.shkriuss.sync")
        assertNull("Sync on another key", provider.call(Courier.STATUS, null, extras(phone)))
    }

    /** A Sync app that answers with [answer], and the calls it got. */
    private class FakeSync(private val answer: (String) -> Bundle?) : CourierCaller {
        val calls = mutableListOf<Triple<String, String, Int>>()

        override fun call(packageName: String, method: String, extras: Bundle): Bundle? {
            calls += Triple(packageName, method, extras.getInt(Courier.VERSION_KEY))
            return answer(method)
        }
    }

    private val joined = SyncAppState(joined = true, goodAt = 1_000, stop = SyncStop.NONE, value = 0, filesWaitForUnmetered = false)

    @Test
    fun aDataAppCallsOnlyASyncAppThatPassesAndReadsOnlyAnAnswerThatKeepsItsLayout() {
        val fine = FakeSync { Bundle().apply { putByteArray(Courier.BYTES, joined.toBytes()) } }
        var check = SyncAppCheck.NOT_INSTALLED
        val calls = SyncAppCalls(app, fine) { check }
        assertEquals(SyncAppAnswer.NotInstalled, calls.state())
        assertFalse(calls.poke())
        check = SyncAppCheck.SIGNED_OTHERWISE
        assertEquals(SyncAppAnswer.UpdateBoth, calls.state())
        assertFalse(calls.poke())
        assertEquals("nothing called", emptyList<Triple<String, String, Int>>(), fine.calls)

        check = SyncAppCheck.PASSED
        val state = (calls.state() as SyncAppAnswer.Answered).state
        assertTrue(state.joined)
        assertEquals(1_000L, state.goodAt)
        assertTrue(calls.poke())
        assertEquals(listOf(Triple("app.shkriuss.sync", Courier.STATE, 1), Triple("app.shkriuss.sync", Courier.POKE, 1)), fine.calls)

        listOf(
            SyncAppAnswer.NoAnswer to FakeSync { null },
            SyncAppAnswer.UpdateBoth to FakeSync { Bundle().apply { putString(Courier.REFUSAL, Refusal.UPDATE.name) } },
            SyncAppAnswer.NoAnswer to FakeSync { Bundle().apply { putByteArray(Courier.BYTES, joined.toBytes().copyOf(28)) } },
            SyncAppAnswer.NoAnswer to FakeSync { Bundle().apply { putString(Courier.BYTES, "joined") } },
        ).forEach { (expected, sync) -> assertEquals(expected, SyncAppCalls(app, sync) { SyncAppCheck.PASSED }.state()) }
        assertFalse("no answer to a poke", SyncAppCalls(app, FakeSync { null }) { SyncAppCheck.PASSED }.poke())
    }
}
