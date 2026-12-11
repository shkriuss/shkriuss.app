package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.sync.SyncId
import kotlinx.coroutines.awaitCancellation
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
    fun aProblemAnswerToACodeRequestClosesTheDialog() {
        sync.joined()
        val model = model()
        // `03`: this phone was removed. Apps shows the problem.
        sync.server.refuseNext("/v1/enrol-code", 0x03)
        model.showCode()
        sync.idle()
        assertNull(model.state.value.code)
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
    fun aCodeEndsWhenTheServerEndsItOnAPhoneWhoseClockIsOff() {
        sync.joined()
        // The phone's clock is 4 minutes behind the server's, then 4 minutes ahead: both within the margin.
        for (offset in listOf(4 * 60_000L, -4 * 60_000L)) {
            sync.server.clockOffset = offset
            waits.clear()
            val model = model()
            model.showCode()
            sync.idle()
            val shown = model.state.value.code as CodeDialog.Shown
            assertEquals("ten minutes on the phone's clock, from when the request left", sync.clock.nowMillis + 600_000, shown.code.endsAt)
            assertEquals(listOf(600_000L), waits)
            model.closeCode()
        }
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
    fun aCodeAskedForAnEarlierServerIsNotShownForTheNext() {
        val joined = sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.showCode()
        model.closeCode()
        // A Leave and a new join while that request is on its way: the screen sees another device, then this one.
        sync.store.update { it.copy(deviceId = SyncId(ByteArray(16) { 7 })) }
        sync.idle()
        sync.store.update { joined }
        sync.idle()
        model.showCode()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals("a request of its own", 2, sync.server.paths().count { it == "/v1/enrol-code" })
    }

    @Test
    fun aListReadForAnEarlierJoinIsNotShown() {
        val joined = twoDevices()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.refresh("unreadable")
        // A Leave and a new join while the list is read.
        sync.store.update { it.copy(deviceId = SyncId(ByteArray(16) { 7 })) }
        sync.idle()
        sync.store.update { joined }
        sync.idle()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertNull("the earlier join's list is dropped", model.state.value.rows)
        model.refresh("unreadable")
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals("and the next front reads again", 2, sync.server.paths().count { it == "/v1/devices" })
    }

    @Test
    fun aReadAskedForWhileAnEarlierJoinsReadGoesRunsAfterIt() {
        val joined = twoDevices()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.refresh("unreadable")
        sync.store.update { it.copy(deviceId = SyncId(ByteArray(16) { 7 })) }
        sync.idle()
        sync.store.update { joined }
        sync.idle()
        // Devices comes to the front for the new join while the earlier read is still on its way.
        model.refresh("unreadable")
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(2, sync.server.paths().count { it == "/v1/devices" })
        assertEquals("the new join's list, not a loading screen", 2, model.state.value.rows!!.size)
    }

    @Test
    fun deviceActionsGoOnlyInTheJoinTheyWerePressedIn() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        // Each press waits for the work thread. Before it runs, the phone left and joined again, as another device.
        model.remove(syncId(9))
        sync.joined()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        model.openRename("Pixel 9 Pro")
        model.rename("Tablet")
        sync.joined()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        model.leave(anyway = false)
        val joinedAgain = sync.joined()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(sync.server.paths().none { it == "/v1/devices/remove" || it == "/v1/devices/name" })
        assertTrue(sync.store.now().removed.isEmpty())
        assertEquals("the new join is not forgotten", joinedAgain, sync.store.now())
    }

    @Test
    fun aCodeRequestGoesOnlyInTheJoinItWasPressedIn() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.showCode()
        // Before the request goes, the phone left and joined again, as another device: it would void the new join's code.
        sync.joined()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(sync.server.paths().none { it == "/v1/enrol-code" })
    }

    @Test
    fun aReadAskedForWhileAFailingOneGoesRunsAfterIt() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        sync.server.answerNext("/v1/devices", HttpResult.NoAnswer)
        model.refresh("?")
        // Devices comes to the front again while that read goes, and the read gets no answer.
        model.refresh("?")
        while (true) {
            sync.idle()
            if (queued.isEmpty()) break
            queued.removeFirst().run()
        }
        assertEquals(2, sync.server.paths().count { it == "/v1/devices" })
        assertFalse(model.state.value.readFailed)
        assertEquals(2, model.state.value.rows!!.size)
    }

    @Test
    fun aRenameAnsweredAfterANewJoinLeavesTheNewList() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.openRename("Pixel 9 Pro")
        model.rename("Tablet")
        // While the rename's answer is on its way, the phone joins again, and Devices reads the new join's list.
        sync.server.onRequest = { path ->
            if (path == "/v1/devices/name") {
                sync.server.onRequest = {}
                val again = sync.joined()
                val keys = sync.keys.sync.crypto.sync
                val key = keys.deviceKey(again.deviceAlias!!)!!
                sync.server.devices += FakeDevice(again.deviceId!!, key.publicKey, removed = false, addedAt = 3, keys.sealName(key.deviceId, "Pixel 9 Pro"))
                sync.idle()
                model.refresh("?")
                queued.removeFirst().run()
                sync.idle()
            }
        }
        while (true) {
            sync.idle()
            if (queued.isEmpty()) break
            queued.removeFirst().run()
        }
        val rows = model.state.value.rows!!
        assertEquals("Pixel 9 Pro", rows.single { it.thisPhone }.name)
    }

    /** A model of Devices in a store that the test clears, as when the user leaves the screen, on the work thread [work]. */
    private fun modelIn(store: ViewModelStore, work: kotlinx.coroutines.CoroutineDispatcher): DevicesViewModel {
        val factory = viewModelFactory { initializer { DevicesViewModel(sync.services, work) { awaitCancellation() } } }
        return ViewModelProvider(store, factory)[DevicesViewModel::class.java]
    }

    @Test
    fun aConfirmedRemoveGoesAlsoWhenTheScreenIsLeftAtOnce() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val store = ViewModelStore()
        val model = modelIn(store, Executor { queued += it }.asCoroutineDispatcher())
        sync.idle()
        model.remove(syncId(9))
        // The user leaves Devices before the work thread runs the removal: the screen's models are cleared.
        store.clear()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(syncId(9).hex in sync.store.now().removed)
        assertTrue(sync.server.paths().contains("/v1/devices/remove"))
    }

    @Test
    fun aConfirmedLeaveGoesAlsoWhenTheScreenIsLeftAtOnce() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val store = ViewModelStore()
        val model = modelIn(store, Executor { queued += it }.asCoroutineDispatcher())
        sync.idle()
        model.leave(anyway = false)
        store.clear()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(sync.server.paths().contains("/v1/devices/remove"))
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
    }

    @Test
    fun aLeaveWaitsForARemovalConfirmedBeforeIt() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.remove(syncId(9))
        model.leave(anyway = false)
        // The Leave gets the work thread first: the removal confirmed before it is still on its way.
        queued.removeLast().run()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        val removals = sync.server.requests.filter { it.url.endsWith("/v1/devices/remove") }.map { SyncId(it.body!!) }
        assertEquals("the other device first, then this phone", syncId(9), removals.first())
        assertTrue(sync.server.devices.single { it.id == syncId(9) }.removed)
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
    }

    @Test
    fun aLeaveOnANewScreenWaitsForARemovalConfirmedBeforeIt() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val work = Executor { queued += it }.asCoroutineDispatcher()
        // The user confirms Remove, leaves Sync at once, opens it again and confirms Leave.
        val first = ViewModelStore()
        modelIn(first, work).remove(syncId(9))
        first.clear()
        modelIn(ViewModelStore(), work).leave(anyway = false)
        // The Leave gets the work thread first: the removal confirmed before it is still on its way.
        queued.removeLast().run()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        val removals = sync.server.requests.filter { it.url.endsWith("/v1/devices/remove") }.map { SyncId(it.body!!) }
        assertEquals("the other device first, then this phone", syncId(9), removals.first())
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
    }

    @Test
    fun aListReadBeforeARenameEndedIsReadAgain() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        fun runAll() {
            while (true) {
                sync.idle()
                if (queued.isEmpty()) break
                queued.removeFirst().run()
            }
        }
        model.refresh("?")
        runAll()
        // A minute later Devices reads the list again. The server answers with the list as it is then, and the
        // answer is on its way while a rename sent after it ends.
        sync.clock.advanceBy(60_000)
        model.refresh("?")
        model.openRename("Pixel 9 Pro")
        model.rename("Tablet")
        sync.server.onRequest = { path ->
            if (path == "/v1/devices") {
                sync.server.onRequest = {}
                sync.server.answerNext("/v1/devices", sync.server.send(sync.server.requests.last()))
                queued.removeFirst().run()
                sync.idle()
                assertEquals("Tablet", model.state.value.rows!!.single { it.thisPhone }.name)
            }
        }
        runAll()
        assertEquals("the rename is not undone", "Tablet", model.state.value.rows!!.single { it.thisPhone }.name)
    }

    @Test
    fun removeTwiceRemovesOnce() {
        twoDevices()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.remove(syncId(9))
        model.remove(syncId(9))
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(1, sync.server.paths().count { it == "/v1/devices/remove" })
    }

    @Test
    fun renameChecksTheNameThenKeepsTheDialogUntilTheServerTookIt() {
        sync.joined()
        val model = model()
        model.openRename("Pixel 9 Pro")
        assertEquals("the field starts with the name", "Pixel 9 Pro", model.state.value.renameText)
        model.rename("   ")
        assertEquals(RenameLine.ENTER_A_NAME, model.state.value.renameLine)
        model.rename("x".repeat(41))
        assertEquals(RenameLine.TOO_LONG, model.state.value.renameLine)
        model.rename("Tab\nlet")
        assertEquals("a line break is not a name", RenameLine.ENTER_A_NAME, model.state.value.renameLine)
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
    fun renameTakesNoTypingWhileSaveGoes() {
        sync.joined()
        // The request waits until the test lets it go, as on a slow network.
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.openRename("Pixel 9 Pro")
        model.setRenameText("Tablet")
        model.rename(model.state.value.renameText)
        model.setRenameText("Laptop")
        assertEquals("the field shows the name sent", "Tablet", model.state.value.renameText)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertFalse(model.state.value.renaming)
        assertEquals("Tablet", sync.store.now().name)
    }

    @Test
    fun renameStaysOpenWhileSaveGoes() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = DevicesViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { waitEnds.receive() }
        model.openRename("Pixel 9 Pro")
        model.rename("Tablet")
        // Cancel or Back while devices/name is on its way: the dialog shows how it ends.
        model.closeRename()
        assertTrue(model.state.value.renaming)
        sync.server.unreachable = true
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue("the line of a failed rename shows", model.state.value.renaming)
        assertEquals(RenameLine.UNREACHABLE, model.state.value.renameLine)
        model.closeRename()
        assertFalse(model.state.value.renaming)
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
        assertTrue("kept, so the next list removes it", syncId(8).hex in sync.store.now().removing)
        model.messageShown(DevicesMessage.NOT_SAVED)
        assertEquals("a newer message stays", DevicesMessage.UNREACHABLE, model.state.value.message)
        model.messageShown(DevicesMessage.UNREACHABLE)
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
    fun leaveAnywaySaysWhenARemovalOfAnotherDeviceWaits() {
        twoDevices()
        val model = model()
        sync.server.unreachable = true
        model.leave(anyway = false)
        sync.idle()
        assertFalse("no removal waits", model.state.value.removalsWait)
        model.stayJoined()
        model.remove(syncId(9))
        sync.idle()
        model.leave(anyway = false)
        sync.idle()
        assertTrue(model.state.value.leaveAnyway)
        assertTrue("the removal of device 9 was not confirmed", model.state.value.removalsWait)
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
