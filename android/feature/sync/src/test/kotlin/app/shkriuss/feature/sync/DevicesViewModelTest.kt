package app.shkriuss.feature.sync

import app.shkriuss.core.sync.SyncId
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.Executor
import kotlinx.coroutines.asCoroutineDispatcher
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
 * Devices (docs/apps/sync/spec.md, "Devices"): when the list is read, a
 * device code until it ends, Rename, Remove and Leave, and what each
 * answer of the server does to the screen.
 */
@RunWith(RobolectricTestRunner::class)
class DevicesViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val sync by lazy { ScreenTestSync(temporary.newFolder()) }

    /** How long the code's dialog waited for the end of a code, each time. */
    private val waits = mutableListOf<Long>()
    private val waitEnds = Channel<Unit>(Channel.UNLIMITED)

    private fun model() = DevicesViewModel(sync.services, ScreenTestSync.WORK) { millis ->
        waits += millis
        waitEnds.receive()
    }

    /** This phone and one more device, as the server lists them. */
    private fun twoDevices(): SyncState {
        val state = sync.joined()
        val phone = state.deviceId!!
        val keys = sync.keys.sync.crypto.sync
        val key = keys.deviceKey(state.deviceAlias!!)!!
        sync.server.devices += FakeDevice(phone, key.publicKey, removed = false, addedAt = 1, keys.sealName(key.deviceId, "Pixel 9 Pro"))
        sync.server.devices += FakeDevice(syncId(9), ByteArray(65), removed = false, addedAt = 2, ByteArray(60) { 1 })
        return state
    }

    @Test
    fun theListIsReadWhenTheScreenComesToTheFrontUnlessItIsLessThanAMinuteOld() {
        val state = twoDevices()
        val model = model()
        model.refresh("unreadable")
        sync.idle()
        val rows = model.state.value.rows!!
        assertEquals(listOf(state.deviceId, syncId(9)), rows.map { it.id })
        assertEquals("Pixel 9 Pro", rows[0].name)
        assertNull("a name this phone cannot open", rows[1].name)
        assertEquals(1, sync.server.paths().count { it == "/v1/devices" })

        sync.clock.advanceBy(59_000)
        model.refresh("unreadable")
        sync.idle()
        assertEquals(1, sync.server.paths().count { it == "/v1/devices" })
        sync.clock.advanceBy(1_000)
        model.refresh("unreadable")
        sync.idle()
        assertEquals(2, sync.server.paths().count { it == "/v1/devices" })
    }

    @Test
    fun aFailedReadKeepsTheListThatShows() {
        twoDevices()
        val model = model()
        model.refresh("unreadable")
        sync.idle()
        sync.server.unreachable = true
        sync.clock.advanceBy(60_000)
        model.refresh("unreadable")
        sync.idle()
        assertTrue(model.state.value.readFailed)
        assertEquals(2, model.state.value.rows!!.size)
    }

    @Test
    fun aListReadAfterAPutBackEndsItsLine() {
        twoDevices()
        sync.store.update { it.copy(putBack = true, devicesAt = null) }
        val model = model()
        model.refresh("unreadable")
        sync.idle()
        assertFalse(sync.store.now().putBack)
    }

    @Test
    fun theCodeShowsUntilItsEndThenSaysItEnded() {
        sync.joined()
        val model = model()
        model.showCode()
        sync.idle()
        val shown = model.state.value.code as CodeDialog.Shown
        assertEquals("ABCD2345", shown.code.code)
        assertEquals(listOf(600_000L), waits)
        waitEnds.trySend(Unit)
        sync.idle()
        assertEquals(CodeDialog.Ended, model.state.value.code)

        sync.server.unreachable = true
        model.showCode()
        sync.idle()
        assertEquals(CodeDialog.Failed, model.state.value.code)
        model.closeCode()
        assertNull(model.state.value.code)
    }

    @Test
    fun aCodeRequestThatCancelLeftOnItsWayIsNotSentTwice() {
        sync.joined()
        // The request waits until the test lets it go, as on a slow network.
        val queued = ArrayDeque<Runnable>()
        val network = Executor { queued += it }.asCoroutineDispatcher()
        val model = DevicesViewModel(sync.services, network) { waitEnds.receive() }
        model.showCode()
        model.closeCode()
        model.showCode()
        assertEquals(CodeDialog.Asking, model.state.value.code)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals("one request at a time", 1, sync.server.paths().count { it == "/v1/enrol-code" })
        assertTrue("the dialog shows the last code the server made", model.state.value.code is CodeDialog.Shown)
    }

    @Test
    fun renameChecksTheNameThenKeepsTheDialogUntilTheServerTookIt() {
        sync.joined()
        val model = model()
        model.openRename()
        model.rename("   ")
        assertEquals(RenameLine.ENTER_A_NAME, model.state.value.renameLine)
        model.rename("x".repeat(41))
        assertEquals(RenameLine.TOO_LONG, model.state.value.renameLine)
        sync.server.unreachable = true
        model.rename("Tablet")
        sync.idle()
        assertEquals(RenameLine.UNREACHABLE, model.state.value.renameLine)
        assertTrue(model.state.value.renaming)
        assertEquals("Pixel 9 Pro", sync.store.now().name)
        sync.server.unreachable = false
        model.rename(" Tablet ")
        sync.idle()
        assertFalse(model.state.value.renaming)
        assertEquals("Tablet", sync.store.now().name)
    }

    @Test
    fun removeTakesTheDeviceOffTheList() {
        twoDevices()
        val model = model()
        model.refresh("unreadable")
        sync.idle()
        model.remove(syncId(9))
        sync.idle()
        assertEquals(1, model.state.value.rows!!.size)
        assertTrue(syncId(9).hex in sync.store.now().removed)

        sync.server.unreachable = true
        model.remove(syncId(8))
        sync.idle()
        assertEquals(DevicesMessage.UNREACHABLE, model.state.value.message)
        assertTrue("kept, so the next list removes it", syncId(8).hex in sync.store.now().removed)
        model.messageShown()
        assertNull(model.state.value.message)
    }

    @Test
    fun leaveAsksLeaveAnywayWhenTheServerCannotBeReached() {
        sync.joined()
        val model = model()
        sync.server.unreachable = true
        model.leave(anyway = false)
        sync.idle()
        assertTrue(model.state.value.leaveAnyway)
        assertEquals(Stage.JOINED, sync.store.now().stage)
        model.leave(anyway = true)
        sync.idle()
        assertFalse(model.state.value.leaveAnyway)
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
    }

    @Test
    fun aNewJoinDoesNotShowTheListOfTheServerBefore() {
        twoDevices()
        val model = model()
        model.refresh("unreadable")
        sync.idle()
        sync.store.update { it.copy(deviceId = SyncId(ByteArray(16) { 7 })) }
        sync.idle()
        assertNull(model.state.value.rows)
    }
}
