package app.shkriuss.core.sync

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestClock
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
 * Sync in a data app's Settings (docs/apps/water/spec.md, "On and off",
 * "The line" and "Pokes"): the line is the first that applies, in the
 * spec's order; turning sync on pokes the Sync app; a poke goes only while
 * sync is on.
 */
@RunWith(RobolectricTestRunner::class)
class DataAppSyncTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock(1_700_000_000_000)
    private val app = FakeSyncApp()
    private val apps = mutableListOf<SectionApp>()

    @After
    fun close() = apps.forEach(SectionApp::close)

    /** A call of the Sync app that names [serverKey] as the server's current key. */
    private fun call(serverKey: KeyId): CourierCall {
        val random = Random(3)
        return CourierCall(1, SyncId(random.nextBytes(16)), SyncId(random.nextBytes(16)), SyncId(random.nextBytes(16)), serverKey)
    }

    /** The app with keys from a recovery key, or with none when [keys] is false. */
    private fun sync(keys: Boolean = true, hasFiles: Boolean = false): Pair<DataAppSync, SectionApp> {
        val lists = SectionApp(temporary.newFolder(), clock, keys).also { apps += it }
        return DataAppSync(lists.client, app, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, clock, hasFiles = hasFiles) to lists
    }

    private fun state(stop: SyncStop = SyncStop.NONE, goodAt: Long = 0, value: Long = 0, filesWait: Boolean = false) =
        SyncAppAnswer.Answered(SyncAppState(stop != SyncStop.NOT_JOINED, goodAt, stop, value, filesWaitForUnmetered = filesWait))

    private fun lineOf(sync: DataAppSync, answer: SyncAppAnswer): SyncLine? {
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
        val (sync, lists) = sync()
        sync.setOn(true)
        val synced = state(goodAt = 1_699_999_000_000)
        // The first call of the Sync app starts a comparison of everything.
        lists.client.status(call(lists.keyId))
        assertEquals(SyncLine.Comparing, lineOf(sync, synced))
        assertEquals("a problem of Sync comes first", SyncLine.Full, lineOf(sync, state(SyncStop.FULL)))
    }

    @Test
    fun filesThatWaitForWiFiComeAfterAProblemOfSyncAndBeforeAComparison() = runBlocking {
        val (sync, lists) = sync(hasFiles = true)
        sync.setOn(true)
        val synced = state(goodAt = 1_699_999_000_000, filesWait = true)
        assertEquals("before any answer to the Sync app, nothing is known of the streams", SyncLine.NotSynced, lineOf(sync, state(filesWait = true)))
        // The first call of the Sync app starts a comparison of everything. A file added then is an ordinary change, whose
        // stream an export lists to send.
        lists.client.status(call(lists.keyId))
        lists.addFile(ByteArray(100))
        lists.client.export(call(lists.keyId), ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
        assertTrue(lists.client.status(call(lists.keyId)).hasStreamsToMove)
        assertEquals(SyncLine.FilesWaitForWiFi, lineOf(sync, synced))
        assertEquals("a problem of Sync comes first", SyncLine.CannotReach, lineOf(sync, state(SyncStop.CANNOT_REACH, filesWait = true)))
        assertEquals("not joined comes first", SyncLine.NotJoined, lineOf(sync, state(SyncStop.NOT_JOINED, filesWait = true)))
    }

    @Test
    fun anAppWithFilesButNoStreamToMoveSaysWhenItSynced() = runBlocking {
        val (sync, lists) = sync(hasFiles = true)
        sync.setOn(true)
        // The first call starts a comparison of everything, and the app has no stream to move.
        assertFalse(lists.client.status(call(lists.keyId)).hasStreamsToMove)
        assertEquals(SyncLine.Comparing, lineOf(sync, state(goodAt = 1_699_999_000_000, filesWait = true)))
    }

    @Test
    fun anAppWithoutFilesNeverSaysThatFilesWaitThoughSyncSendsTheByteToEveryApp() = runBlocking {
        val (sync, _) = sync()
        sync.setOn(true)
        assertEquals(SyncLine.Synced(1_699_999_000_000), lineOf(sync, state(goodAt = 1_699_999_000_000, filesWait = true)))
    }

    @Test
    fun aRecordNotSentYetHasChangesToSend() = runBlocking {
        val (sync, lists) = sync()
        sync.setOn(true)
        lists.items.create { fields, number -> ItemEntity(fields, number, "Milk", pinned = false) }
        assertEquals(SyncLine.HasChanges, lineOf(sync, state(goodAt = 1_699_999_000_000)))
    }

    @Test
    fun anAppThatStoppedSendingSaysWhyBeforeAnyProblemOfSync() = runBlocking {
        val (sync, lists) = sync()
        sync.setOn(true)
        // What the import of a newer record, or the server's refusal of the app's key, stores in its sync state.
        lists.database.useWriterConnection { it.executeSQL("UPDATE sync_state SET stopped = 1") }
        assertEquals(SyncLine.UpdateApp, lineOf(sync, state(SyncStop.FULL)))
        lists.database.useWriterConnection { it.executeSQL("UPDATE sync_state SET stopped = 2") }
        assertEquals(SyncLine.EnterNewKey, lineOf(sync, state(SyncStop.FULL)))
        assertEquals("not joined comes first", SyncLine.NotJoined, lineOf(sync, state(SyncStop.NOT_JOINED)))
    }

    @Test
    fun aServerOnAnotherRecoveryKeyIsNamedAndNotTakenForASync() = runBlocking {
        val (sync, lists) = sync()
        sync.setOn(true)
        val synced = state(goodAt = 1_699_999_000_000)
        assertEquals("before any call of the Sync app, nothing is known of the server's key", SyncLine.NotSynced, lineOf(sync, state()))

        // The app made its own recovery key, and the server syncs with the words of another phone: no call names the app's key.
        lists.client.status(call(KeyId(lists.keyId.value + 1)))
        assertEquals(SyncLine.OtherKey, lineOf(sync, synced))
        assertEquals("it comes before a problem of Sync", SyncLine.OtherKey, lineOf(sync, state(SyncStop.FULL)))
        assertEquals("not joined comes first", SyncLine.NotJoined, lineOf(sync, state(SyncStop.NOT_JOINED)))

        // A call that names the app's key: the app syncs with it from now on.
        lists.client.status(call(lists.keyId))
        assertEquals(SyncLine.Comparing, lineOf(sync, synced))
    }

    @Test
    fun anAppWithoutKeysItCanUseSaysSoOnceSyncAnswers() = runBlocking {
        val (sync, _) = sync(keys = false)
        sync.setOn(true)
        assertEquals(SyncLine.SyncNotRunning, lineOf(sync, SyncAppAnswer.NoAnswer))
        assertEquals(SyncLine.KeysNotNow, lineOf(sync, state(SyncStop.NOT_JOINED)))
    }

    @Test
    fun turningSyncOnPokesAndAPokeGoesOnlyWhileSyncIsOn() = runBlocking {
        val (sync, lists) = sync()
        sync.poke().join()
        assertEquals("off: no poke", 0, app.pokes.get())
        sync.setOn(true)
        assertTrue(lists.client.isOn())
        assertEquals("turned on: one poke", 1, app.pokes.get())
        sync.poke().join()
        assertEquals(2, app.pokes.get())
        sync.setOn(false)
        assertFalse(lists.client.isOn())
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

    @Test
    fun theLinesTimesAreOnThePhonesClockAndZone() {
        val zone = java.time.ZoneId.of("Asia/Tbilisi")
        val lists = SectionApp(temporary.newFolder(), clock).also { apps += it }
        val sync = DataAppSync(lists.client, app, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, clock, zone = { zone })
        // 1_700_000_000_000 is 2023-11-14 22:13:20 UTC, and already the 15th in Tbilisi.
        assertEquals(java.time.LocalDate.of(2023, 11, 15), sync.today())
        assertEquals(java.time.LocalDateTime.of(2023, 11, 15, 2, 13, 20), sync.local(1_700_000_000_000))
    }
}
