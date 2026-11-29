package app.shkriuss.feature.water

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.water.data.WaterDatabase
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Sync in Water's Settings (docs/apps/water/spec.md, "On and off", "The
 * line" and "Pokes"): the line is the first that applies, in the spec's
 * order; turning sync on pokes the Sync app; a poke goes only while sync
 * is on.
 */
@RunWith(RobolectricTestRunner::class)
class WaterSyncTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock(1_700_000_000_000)
    private val database: WaterDatabase = memoryDatabase()
    private val app = FakeSyncApp()

    @After
    fun close() = database.close()

    /** The current key ID of the Water that [sync] made last, as the server names it when both use the same recovery key. */
    private var waterKey = KeyId(0)

    /** A call of the Sync app that names [serverKey] as the server's current key. */
    private fun call(serverKey: KeyId): CourierCall {
        val random = Random(3)
        return CourierCall(1, SyncId(random.nextBytes(16)), SyncId(random.nextBytes(16)), SyncId(random.nextBytes(16)), serverKey)
    }

    /** Water with keys from a recovery key, or with none when [keys] is false. */
    private fun sync(keys: Boolean = true): Pair<WaterSync, SyncClient> {
        val crypto = SoftwareKeysApp(temporary.newFolder(), WaterServices.APP_NAME).crypto
        if (keys) {
            crypto.setup.storeDerivedKeys(SoftwareKeysApp(temporary.newFolder(), WaterServices.APP_NAME).crypto.setup.createRecoveryKey())
            waterKey = crypto.records.keyIds().current
        }
        val client = SyncClient(database, WaterSyncContent(database, clock, TestIdSource()) {}, SyncKeys.ofSealer(crypto.records), clock, temporary.newFolder())
        return WaterSync(client, app, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined) to client
    }

    private fun state(stop: SyncStop = SyncStop.NONE, goodAt: Long = 0, value: Long = 0) =
        SyncAppAnswer.Answered(SyncAppState(stop != SyncStop.NOT_JOINED, goodAt, stop, value, filesWaitForUnmetered = false))

    private fun lineOf(sync: WaterSync, answer: SyncAppAnswer): SyncLine? {
        app.answer = answer
        return runBlocking { sync.now() }?.line
    }

    @Test
    fun theLineIsTheFirstThatAppliesInTheSpecsOrder() = runBlocking {
        val (sync, _) = sync()
        assertNull("no line while sync is off", lineOf(sync, state()))
        assertTrue(sync.setOn(true))

        assertEquals(SyncLine.InstallSync, lineOf(sync, SyncAppAnswer.NotInstalled))
        assertEquals(SyncLine.UpdateBoth, lineOf(sync, SyncAppAnswer.UpdateBoth))
        assertEquals(SyncLine.SyncNotRunning, lineOf(sync, SyncAppAnswer.NoAnswer))
        assertEquals(SyncLine.NotJoined, lineOf(sync, state(SyncStop.NOT_JOINED)))
        assertEquals(SyncLine.UpdateSyncApp, lineOf(sync, state(SyncStop.UPDATE_SYNC)))
        assertEquals(SyncLine.UpdateServer, lineOf(sync, state(SyncStop.UPDATE_THE_SERVER)))
        assertEquals(SyncLine.ClockOff(420_000), lineOf(sync, state(SyncStop.CLOCK, value = 420_000)))
        assertEquals(SyncLine.Fault, lineOf(sync, state(SyncStop.FAULT)))
        assertEquals(SyncLine.DayLimit(1_700_006_400_000), lineOf(sync, state(SyncStop.DAY_LIMIT, value = 1_700_006_400_000)))
        assertEquals(SyncLine.Full, lineOf(sync, state(SyncStop.FULL)))
        assertEquals(SyncLine.CannotReach, lineOf(sync, state(SyncStop.CANNOT_REACH)))
        assertEquals(SyncLine.NotSynced, lineOf(sync, state()))
        assertEquals(SyncLine.Synced(1_699_999_000_000), lineOf(sync, state(goodAt = 1_699_999_000_000)))
    }

    @Test
    fun aChangeToSendAndAComparisonComeBeforeTheLastSync() = runBlocking {
        val (sync, client) = sync()
        sync.setOn(true)
        val synced = state(goodAt = 1_699_999_000_000)
        // The first call of the Sync app starts a comparison of everything.
        client.status(call(waterKey))
        assertEquals(SyncLine.Comparing, lineOf(sync, synced))
        assertEquals("a problem of Sync comes first", SyncLine.Full, lineOf(sync, state(SyncStop.FULL)))
    }

    @Test
    fun aDrinkNotSentYetHasChangesToSend() = runBlocking {
        val (sync, _) = sync()
        sync.setOn(true)
        WaterRepository(database, clock, TestIdSource()).addDrink(THE_DAY, 600, 250)
        assertEquals(SyncLine.HasChanges, lineOf(sync, state(goodAt = 1_699_999_000_000)))
    }

    @Test
    fun waterThatStoppedSendingSaysWhyBeforeAnyProblemOfSync() = runBlocking {
        val (sync, _) = sync()
        sync.setOn(true)
        // What the import of a newer record, or the server's refusal of Water's key, stores in Water's sync state.
        database.useWriterConnection { it.executeSQL("UPDATE sync_state SET stopped = 1") }
        assertEquals(SyncLine.UpdateWater, lineOf(sync, state(SyncStop.FULL)))
        database.useWriterConnection { it.executeSQL("UPDATE sync_state SET stopped = 2") }
        assertEquals(SyncLine.EnterNewKey, lineOf(sync, state(SyncStop.FULL)))
        assertEquals("not joined comes first", SyncLine.NotJoined, lineOf(sync, state(SyncStop.NOT_JOINED)))
    }

    @Test
    fun aServerOnAnotherRecoveryKeyIsNamedAndNotTakenForASync() = runBlocking {
        val (sync, client) = sync()
        sync.setOn(true)
        val synced = state(goodAt = 1_699_999_000_000)
        assertEquals("before any call of the Sync app, nothing is known of the server's key", SyncLine.NotSynced, lineOf(sync, state()))

        // Water made its own recovery key, and the server syncs with the words of another phone: no call names Water's key.
        client.status(call(KeyId(waterKey.value + 1)))
        assertEquals(SyncLine.OtherKey, lineOf(sync, synced))
        assertEquals("it comes before a problem of Sync", SyncLine.OtherKey, lineOf(sync, state(SyncStop.FULL)))
        assertEquals("not joined comes first", SyncLine.NotJoined, lineOf(sync, state(SyncStop.NOT_JOINED)))

        // A call that names Water's key: Water syncs with it from now on.
        client.status(call(waterKey))
        assertEquals(SyncLine.Comparing, lineOf(sync, synced))
    }

    @Test
    fun waterWithoutKeysItCanUseSaysSoOnceSyncAnswers() = runBlocking {
        val (sync, _) = sync(keys = false)
        sync.setOn(true)
        assertEquals(SyncLine.SyncNotRunning, lineOf(sync, SyncAppAnswer.NoAnswer))
        assertEquals(SyncLine.KeysNotNow, lineOf(sync, state(SyncStop.NOT_JOINED)))
    }

    @Test
    fun turningSyncOnPokesAndAPokeGoesOnlyWhileSyncIsOn() = runBlocking {
        val (sync, client) = sync()
        sync.poke().join()
        assertEquals("off: no poke", 0, app.pokes.get())
        sync.setOn(true)
        assertTrue(client.isOn())
        assertEquals("turned on: one poke", 1, app.pokes.get())
        sync.poke().join()
        assertEquals(2, app.pokes.get())
        sync.setOn(false)
        assertFalse(client.isOn())
        sync.poke().join()
        assertEquals("off again: no poke, and turning off pokes nothing", 2, app.pokes.get())
    }

    @Test
    fun openSyncShowsAndOpensOnlyWhileTheSyncAppPasses() = runBlocking {
        val (sync, _) = sync()
        assertFalse(sync.now()!!.canOpenSync)
        assertNull(sync.openSyncIntent())
        app.passes = true
        assertTrue(sync.now()!!.canOpenSync)
        assertEquals(app.opens, sync.openSyncIntent())
    }
}
