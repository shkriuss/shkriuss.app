package app.shkriuss.core.sync

import android.content.Context
import android.os.Bundle
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.testing.FakeSyncApp
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The parts of sync that a data app builds once ([SyncParts]), here on Lists, which has files. */
@RunWith(RobolectricTestRunner::class)
class SyncPartsTest : SyncTest() {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val syncApp = FakeSyncApp()
    private val good = ByteArray(5_000) { (it * 7).toByte() }
    private val damaged = good.copyOf().also { it[3] = (it[3] + 1).toByte() }

    /** The work that an app runs as long as it lives. */
    private val appWork = Job()
    private val scope = CoroutineScope(Dispatchers.Unconfined + appWork)

    @After
    fun endTheApp() = runBlocking { appWork.cancelAndJoin() }

    private fun partsOf(device: TestDevice, content: SyncContent = device.content): SyncParts =
        SyncParts(context, device.database, content, device.records, syncApp, scope, Dispatchers.Unconfined, clock) { ZoneId.of("Asia/Tbilisi") }

    /** What the Sync app reads in the app's answer to `status`. */
    private fun status(parts: SyncParts, device: TestDevice): SyncStatus? {
        val call = device.call()
        val extras = Bundle().apply {
            putInt(Courier.VERSION_KEY, call.version)
            putByteArray(Courier.SERVER_ID, call.serverId.toBytes())
            putByteArray(Courier.EPOCH, call.epoch.toBytes())
            putByteArray(Courier.DEVICE_ID, call.deviceId.toBytes())
            putInt(Courier.KEY_ID, call.serverKeyId.value)
        }
        return parts.courier.answer(Courier.STATUS, extras, fromThisProcess = true)?.getByteArray(Courier.BYTES)?.let(StatusLayout::read)
    }

    private suspend fun listed(parts: SyncParts, device: TestDevice): List<ListedStream> =
        StreamListLayout.read(ByteArrayOutputStream().also { parts.client.streams(device.call(), it) }.toByteArray()).orEmpty()

    /** A tablet with a file that is on the server too. Returns it and the file's ID. */
    private suspend fun tabletWithAFile(): Pair<TestDevice, String> {
        val phone = device("phone")
        val tablet = device("tablet")
        val id = phone.addFile("photo.jpg", good).record.id
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        return tablet to id
    }

    /** The stream of the file [id] was damaged since, as the Sync app found when it read it for [client]. */
    private suspend fun damage(tablet: TestDevice, id: String, client: SyncClient) {
        tablet.content.streamFile(id).writeBytes(damaged)
        client.streamSent(tablet.call(), id, Hex.parse(TestDevice.sha256(good))!!, fits = false)
    }

    private suspend fun tabletWithADamagedFile(): Pair<TestDevice, String> = tabletWithAFile().also { (tablet, id) -> damage(tablet, id, tablet.client) }

    /** Waits behind the steps of a look that has begun: one call of sync runs at a time, in the order they came. */
    private suspend fun SyncParts.letALookEnd() = repeat(10) { client.isOn() }

    /** Waits for a poke, which a thread of its own may bring. The limit is only for a fault. */
    private suspend fun eventually(condition: () -> Boolean) = withTimeout(30_000) { while (!condition()) delay(5) }

    @Test
    fun theSwitchOfSettingsIsTheOneTheAnswersToTheSyncAppFollow() = runBlocking {
        val device = device("phone", on = false)
        val parts = partsOf(device)
        assertEquals("sync is off", false, status(parts, device)?.isOn)

        assertTrue(parts.section.setOn(true))
        assertEquals("turned on: a poke", 1, syncApp.pokes.get())
        assertTrue(parts.client.isOn())
        assertEquals(true, status(parts, device)?.isOn)
        assertFalse("its own record keys are the ones it syncs with", parts.client.look().otherKey)
        assertEquals("in the app's time zone", LocalDateTime.of(1970, 1, 1, 4, 0), parts.section.local(0))
        assertEquals("on the app's clock", parts.section.local(clock.nowMillis).toLocalDate(), parts.section.today())
    }

    @Test
    fun aStreamIsFetchedInTheFolderOfSyncInTheNoBackupFolderAndMovesInFromThere() = runBlocking {
        val phone = device("phone")
        val tablet = device("tablet")
        val id = phone.addFile("photo.jpg", good).record.id
        phone.runUntilQuiet()
        tablet.fetchAll()
        val parts = partsOf(tablet)
        assertEquals(StreamWork.FETCH, listed(parts, tablet).single().work)

        // The name is in the docs and on every phone: a fetch that an older version began goes on where it ends.
        val part = File(context.noBackupFilesDir, "shk-sync-fetch/$id")
        assertEquals(part.parentFile, SyncParts.fetchFolder(context))
        checkNotNull(parts.client.writeStream(tablet.call(), id, 0)).use { it.write(good, 0, 2_000) }
        assertArrayEquals(good.copyOf(2_000), part.readBytes())
        checkNotNull(parts.client.writeStream(tablet.call(), id, 2_000)).use { it.write(good, 2_000, 3_000) }
        assertEquals(StreamFinish.STORED, parts.client.finishStream(tablet.call(), id))
        assertFalse(part.exists())
        assertEquals(TestDevice.sha256(good), tablet.storedStreams()[id])
    }

    @Test
    fun onlyAnAppThatStoresFilesSaysThatTheyWaitForWiFi() = runBlocking {
        val phone = device("phone")
        phone.addFile("photo.jpg", good)
        syncApp.answer = SyncAppAnswer.Answered(SyncAppState(joined = true, goodAt = 1, stop = SyncStop.NONE, value = 0, filesWaitForUnmetered = true))

        val parts = partsOf(phone)
        parts.client.export(phone.call(), ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
        assertTrue(parts.client.status(phone.call()).hasStreamsToMove)
        assertEquals(SyncLine.FilesWaitForWiFi, parts.section.now()?.line)

        // The same phone, if Lists said that it stores none.
        val without = partsOf(phone, object : SyncContent by phone.content { override val files: SyncFiles = NoSyncFiles })
        without.client.status(phone.call())
        assertEquals(SyncLine.HasChanges, without.section.now()?.line)
    }

    @Test
    fun aStreamThatDoesNotFitIsReadOnlyWhileTheFileKeysMayBeUsedAndThenSyncIsPoked() = runBlocking {
        val (tablet, id) = tabletWithADamagedFile()
        val parts = partsOf(tablet)
        val usable = MutableStateFlow(false)
        val read = mutableListOf<String>()
        scope.launch { parts.keepLookingAtStreams(usable) { read += it; false } }
        parts.letALookEnd()
        assertEquals("locked", emptyList<String>(), read)

        usable.value = true
        eventually { syncApp.pokes.get() == 1 }
        assertEquals("only what two reads find damaged is", listOf(id, id), read)
        assertEquals(StreamWork.FETCH, listed(parts, tablet).single().work)

        usable.value = false
        usable.value = true
        parts.client.setOn(true)
        parts.letALookEnd()
        assertEquals("nothing more waits for a look", listOf(id, id), read)
        assertEquals("nothing to do: no poke", 1, syncApp.pokes.get())
    }

    @Test
    fun whatSyncAsksWhileTheFileKeysAreLockedAgainWaitsUntilTheyMayBeUsed() = runBlocking {
        val (tablet, id) = tabletWithAFile()
        val parts = partsOf(tablet)
        val usable = MutableStateFlow(true)
        val read = mutableListOf<String>()
        scope.launch { parts.keepLookingAtStreams(usable) { read += it; false } }
        parts.letALookEnd()

        usable.value = false
        damage(tablet, id, parts.client)
        parts.letALookEnd()
        assertEquals("locked again", emptyList<String>(), read)

        usable.value = true
        eventually { syncApp.pokes.get() == 1 }
        assertEquals(listOf(id, id), read)
    }

    @Test
    fun aLookIsTakenEachTimeSyncAsksAndOneThatTheDatabaseRefusedIsTriedAgain() = runBlocking {
        val (tablet, id) = tabletWithADamagedFile()
        val parts = partsOf(tablet)
        val read = mutableListOf<String>()
        tablet.database.useWriterConnection { it.executeSQL("ALTER TABLE sync_state RENAME TO sync_state_away") }
        scope.launch { parts.keepLookingAtStreams(MutableStateFlow(true)) { read += it; false } }
        assertTrue("it waits for the look before it, and fails too", runCatching { parts.client.isOn() }.isFailure)
        assertEquals("the database refused it", emptyList<String>(), read)
        tablet.database.useWriterConnection { it.executeSQL("ALTER TABLE sync_state_away RENAME TO sync_state") }

        // Turned on again: sync asks for a look.
        parts.client.setOn(true)
        eventually { syncApp.pokes.get() == 1 }
        assertEquals(listOf(id, id), read)
    }

    @Test
    fun afterARestoreSyncLooksAtWhatCameAndIsPoked() = runBlocking {
        val phone = device("phone")
        val parts = partsOf(phone)
        val id = phone.addFile("photo.jpg", good).record.id
        phone.sendAll(comparison = false)
        assertEquals("its record is on the server, its stream not yet", StreamWork.SEND, listed(parts, phone).single().work)
        parts.client.restoreBrings(setOf(id))
        assertEquals("it counts as one that does not fit", emptyList<ListedStream>(), listed(parts, phone))

        // The app need not read it, which it could not do while it is locked.
        parts.afterRestore()
        eventually { syncApp.pokes.get() == 1 }
        assertEquals("it fits: it goes to the server", StreamWork.SEND, listed(parts, phone).single().work)
    }

    @Test
    fun aRestoreWhoseLookTheDatabaseRefusesIsPokedAllTheSame() = runBlocking {
        val (tablet, _) = tabletWithADamagedFile()
        val parts = partsOf(tablet)
        tablet.database.useWriterConnection { it.executeSQL("ALTER TABLE sync_stream RENAME TO sync_stream_away") }
        parts.afterRestore()
        eventually { syncApp.pokes.get() == 1 }
    }
}
