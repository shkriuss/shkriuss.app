package app.shkriuss.feature.sync

import app.shkriuss.core.crypto.DeviceId
import app.shkriuss.core.crypto.NameKeyState
import app.shkriuss.core.data.Clock
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.testing.TestClock
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The actions of Devices and **Close the server** (docs/apps/sync/
 * spec.md, "Devices" and "Settings"), with their writes in order.
 */
class SyncDevicesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock()
    private val keys by lazy { TestKeys(temporary.newFolder()) }
    private val server by lazy { FakeServer(clock) }
    private val preferences = MemoryPreferences()
    private val store = SyncStateStore(preferences)
    private val scheduler = FakeScheduler()
    private val devices by lazy {
        val sync = keys.sync.crypto.sync
        SyncDevices(store, SyncServer(server, sync, clock), sync, scheduler, ProblemWriter(store, sync, scheduler, clock), clock)
    }

    private fun joined(): SyncState {
        val state = joinedState(keys, server, clock)
        store.update { state }
        val sync = keys.sync.crypto.sync
        val own = DeviceId.ofBytes(state.deviceId!!.toBytes())!!
        server.devices += FakeDevice(state.deviceId, ByteArray(65), removed = false, addedAt = 1, sealedName = sync.sealName(own, "Pixel 9 Pro"))
        return state
    }

    @Test
    fun theListOpensTheNamesAndLeavesOutRemovedDevices() {
        joined()
        server.devices += FakeDevice(syncId(8), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60) { 1 })
        server.devices += FakeDevice(syncId(9), ByteArray(65), removed = true, addedAt = 3, sealedName = ByteArray(60) { 2 })
        val rows = (devices.list(UNREADABLE) as DeviceAnswer.Done).value.rows
        assertEquals(2, rows.size)
        val own = rows.single { it.thisPhone }
        assertEquals("Pixel 9 Pro", own.name)
        assertNull("a name this phone cannot read", rows.single { !it.thisPhone }.name)
        assertEquals(setOf(syncId(9).hex), store.now().removed)
        assertEquals(clock.nowMillis, store.now().devicesAt)
    }

    @Test
    fun renameSealsTheNameAndStoresItWithTheRevision() {
        joined()
        assertEquals(DeviceAnswer.Done(Unit), devices.rename("Tablet", store.now()))
        assertEquals("Tablet", store.now().name)
        assertEquals(1, store.now().revision)
        server.unreachable = true
        assertEquals(DeviceAnswer.Unreachable, devices.rename("Phone", store.now()))
        assertEquals("a rename that did not go changes nothing", "Tablet", store.now().name)
    }

    @Test
    fun aRemovedIdIsKeptBeforeTheRequestSoAFailedRemoveIsMadeAgain() {
        joined()
        val lost = FakeDevice(syncId(8), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += lost
        server.unreachable = true
        assertEquals(DeviceAnswer.Unreachable, devices.remove(syncId(8), store.now()))
        assertEquals(setOf(syncId(8).hex), store.now().removing)
        assertTrue("an unconfirmed removal is not a removed device", store.now().removed.isEmpty())
        server.unreachable = false
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertTrue("the next read of the list removes it", lost.removed)
        assertFalse("a removal that may never have arrived is no put-back", store.now().putBack)
        assertEquals(setOf(syncId(8).hex), store.now().removed)
        assertTrue(store.now().removing.isEmpty())
    }

    @Test
    fun aRemoveThatPassesMovesTheIdToTheRemovedOnes() {
        joined()
        server.devices += FakeDevice(syncId(8), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        assertEquals(DeviceAnswer.Done(Unit), devices.remove(syncId(8), store.now()))
        assertEquals(setOf(syncId(8).hex), store.now().removed)
        assertTrue(store.now().removing.isEmpty())
    }

    @Test
    fun aRemovedDeviceThatIsInAgainStillMeansAPutBack() {
        joined()
        val back = FakeDevice(syncId(8), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += back
        assertEquals(DeviceAnswer.Done(Unit), devices.remove(syncId(8), store.now()))
        // The server is put back to a time before the removal.
        back.removed = false
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertTrue(store.now().putBack)
        assertTrue("removed again", back.removed)
    }

    @Test
    fun aListMovesAWaitingRemovalThatItShowsAsRemovedAndSendsOneItDoesNotName() {
        joined()
        server.devices += FakeDevice(syncId(8), ByteArray(65), removed = true, addedAt = 2, sealedName = ByteArray(60))
        store.update { it.copy(removing = setOf(syncId(8).hex, syncId(9).hex)) }
        server.requests.clear()
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertEquals("both are remembered as removed", setOf(syncId(8).hex, syncId(9).hex), store.now().removed)
        assertTrue(store.now().removing.isEmpty())
        assertFalse(store.now().putBack)
        assertEquals("only the one the list does not name is sent", listOf(syncId(9).hex), removalsSent())
    }

    @Test
    fun aRemovalThatTheListDoesNotNameAndThatGetsNoAnswerStaysWaiting() {
        joined()
        store.update { it.copy(removing = setOf(syncId(9).hex)) }
        server.answerNext("/v1/devices/remove", HttpResult.NoAnswer)
        assertEquals(DeviceAnswer.Unreachable, devices.list(UNREADABLE))
        assertEquals(setOf(syncId(9).hex), store.now().removing)
        assertTrue(store.now().removed.isEmpty())
    }

    @Test
    fun aDeviceThatALaterCopyOfTheServerBringsBackIsAPutBack() {
        joined()
        // The Remove got no answer, and the server was put back to before that device joined.
        store.update { it.copy(removing = setOf(syncId(9).hex)) }
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertFalse(store.now().putBack)
        // Later the server is restored to a copy that holds the device.
        val back = FakeDevice(syncId(9), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += back
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertTrue(store.now().putBack)
        assertTrue("removed again", back.removed)
    }

    /** The IDs of the removals sent so far, in order. */
    private fun removalsSent(): List<String> =
        server.requests.zip(server.paths()).filter { it.second == "/v1/devices/remove" }.map { SyncId(it.first.body!!).hex }

    @Test
    fun aWaitingRemovalWhoseAnswerIsLostAgainStaysWaiting() {
        joined()
        val lost = FakeDevice(syncId(8), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += lost
        store.update { it.copy(removing = setOf(syncId(8).hex)) }
        server.answerNext("/v1/devices/remove", HttpResult.NoAnswer)
        assertEquals(DeviceAnswer.Unreachable, devices.list(UNREADABLE))
        assertEquals(setOf(syncId(8).hex), store.now().removing)
        assertFalse(store.now().putBack)
    }

    @Test
    fun aRemoveWithEveryIdThatSyncKeepsConfirmedOrNotIsAFault() {
        joined()
        store.update {
            it.copy(
                removed = (1..SyncState.MOST_REMOVED / 2).map { number -> "%032x".format(number) }.toSet(),
                removing = (SyncState.MOST_REMOVED / 2 + 1..SyncState.MOST_REMOVED).map { number -> "%032x".format(number) }.toSet(),
            )
        }
        assertEquals(DeviceAnswer.Problem, devices.remove(syncId(0x77), store.now()))
        assertTrue(store.now().fault)
    }

    @Test
    fun aPutBackThatTheListFindsStaysAlsoWhenTheAnswerToItsRemovalIsLost() {
        joined()
        val back = FakeDevice(syncId(0x66), ByteArray(65) { 3 }, removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += back
        store.update { it.copy(removed = setOf(back.id.hex)) }
        // The server takes the removal again, and its answer does not come back.
        server.onRequest = { path ->
            if (path == "/v1/devices/remove") {
                server.onRequest = {}
                back.removed = true
                server.revision++
                server.answerNext(path, HttpResult.NoAnswer)
            }
        }
        assertEquals(DeviceAnswer.Unreachable, devices.list(UNREADABLE))
        assertTrue("the put-back is kept", store.now().putBack)

        // The next list finds the device removed, and nothing else would show that the server was put back.
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertTrue(store.now().putBack)
    }

    @Test
    fun aListThatDevicesShowedBeforeAPutBackDoesNotClearItsLine() {
        joined()
        // Devices shows a list it read before the server was put back.
        val shown = (devices.list(UNREADABLE) as DeviceAnswer.Done).value.readAt
        val back = FakeDevice(syncId(0x66), ByteArray(65) { 3 }, removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += back
        store.update { it.copy(removed = setOf(back.id.hex)) }
        // The next list finds the put-back. While its removal is on the way, Devices says its list was shown; the answer is lost.
        server.onRequest = { path ->
            if (path == "/v1/devices/remove") {
                server.onRequest = {}
                devices.putBackSeen(shown)
                back.removed = true
                server.revision++
                server.answerNext(path, HttpResult.NoAnswer)
            }
        }
        assertEquals(DeviceAnswer.Unreachable, devices.list(UNREADABLE))
        assertTrue("a list read before the put-back does not clear its line", store.now().putBack)
    }

    @Test
    fun aListThatFindsOneRemovedDeviceTooManyAfterARemoveMeanwhileIsAFault() {
        joined()
        // Sync keeps one ID fewer than it can. One of them is in again on the server, and one more device is removed there.
        store.update { it.copy(removed = (1 until SyncState.MOST_REMOVED).map { number -> "%032x".format(number) }.toSet()) }
        server.devices += FakeDevice(SyncId.ofHex("%032x".format(1))!!, ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += FakeDevice(syncId(0x77), ByteArray(65), removed = true, addedAt = 2, sealedName = ByteArray(60))
        // Another Remove adds the last ID that Sync keeps while the removal of the list is on its way.
        var acted = false
        server.onRequest = { path ->
            if (path == "/v1/devices/remove" && !acted) {
                acted = true
                store.update { it.copy(removed = it.removed + syncId(0x78).hex) }
            }
        }
        assertEquals(DeviceAnswer.Problem, devices.list(UNREADABLE))
        assertTrue("more removed devices than Sync keeps", store.now().fault)
    }

    @Test
    fun aListThatFindsAWaitingRemovalAfterARemoveMeanwhileIsAFault() {
        joined()
        // As above, but the Remove meanwhile gets no answer: its ID waits, and counts against the limit too.
        store.update { it.copy(removed = (1 until SyncState.MOST_REMOVED).map { number -> "%032x".format(number) }.toSet()) }
        server.devices += FakeDevice(SyncId.ofHex("%032x".format(1))!!, ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += FakeDevice(syncId(0x77), ByteArray(65), removed = true, addedAt = 2, sealedName = ByteArray(60))
        var acted = false
        server.onRequest = { path ->
            if (path == "/v1/devices/remove" && !acted) {
                acted = true
                store.update { it.copy(removing = it.removing + syncId(0x78).hex) }
            }
        }
        assertEquals(DeviceAnswer.Problem, devices.list(UNREADABLE))
        assertTrue("more removed devices than Sync keeps", store.now().fault)
    }

    @Test
    fun aRemoveConfirmedWhileTheListWasOnItsWayIsNoPutBack() {
        joined()
        val gone = FakeDevice(syncId(0x7a), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += gone
        // The server made the list before a Remove reached it, and the Remove's `00` is written before the list comes.
        server.onRequest = { path ->
            if (path == "/v1/devices") {
                server.onRequest = {}
                store.update { it.copy(removed = it.removed + gone.id.hex) }
            }
        }
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertFalse("a list made before the removal is no put-back", store.now().putBack)
        assertTrue(gone.removed)
        assertEquals(setOf(gone.id.hex), store.now().removed)
    }

    @Test
    fun aRemoveWhoseIdNoLongerWaitsWhenItsAnswerComesStaysWithinTheLimit() {
        joined()
        server.devices += FakeDevice(syncId(0x7b), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        store.update { it.copy(removed = (1 until SyncState.MOST_REMOVED).map { number -> "%032x".format(number) }.toSet()) }
        // While the Remove is on its way, its ID stops waiting, and one more device is removed.
        server.onRequest = { path ->
            if (path == "/v1/devices/remove") {
                server.onRequest = {}
                store.update { it.copy(removing = it.removing - syncId(0x7b).hex, removed = it.removed + syncId(0x7c).hex) }
            }
        }
        assertEquals(DeviceAnswer.Done(Unit), devices.remove(syncId(0x7b), store.now()))
        assertEquals(SyncState.MOST_REMOVED, store.now().removed.size + store.now().removing.size)
        assertFalse(syncId(0x7b).hex in store.now().removed)
    }

    @Test
    fun aDeviceRequestThatPassesEndsTheFailedRunsAndTheirWait() {
        joined()
        store.update { it.copy(failedRuns = 3, retryAt = clock.nowMillis + 60_000, certificateDates = true) }
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertEquals(0, store.now().failedRuns)
        assertNull(store.now().retryAt)
        assertFalse(store.now().certificateDates)

        store.update { it.copy(failedRuns = 3, retryAt = clock.nowMillis + 60_000) }
        assertEquals(DeviceAnswer.Done(Unit), devices.rename("Tablet", store.now()))
        assertEquals(0, store.now().failedRuns)
        assertNull(store.now().retryAt)
    }

    @Test
    fun aRevisionThatADeviceActionWroteWhileTheListWasReadStays() {
        joined()
        server.devices += FakeDevice(syncId(0x79), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        store.update { it.copy(removed = setOf(syncId(0x79).hex)) }
        // A Rename passes while the removal of the list is on its way, and keeps a newer revision.
        var acted = false
        server.onRequest = { path ->
            if (path == "/v1/devices/remove" && !acted) {
                acted = true
                store.update { it.copy(revision = 99) }
            }
        }
        assertTrue(devices.list(UNREADABLE) is DeviceAnswer.Done)
        assertEquals("the newer revision stays, so a put-back to the older one is found", 99, store.now().revision)
    }

    @Test
    fun aRemovalThatPassesClearsAFaultEvenWhenALaterOneFails() {
        joined()
        listOf(syncId(8), syncId(9)).forEach { server.devices += FakeDevice(it, ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60)) }
        store.update { it.copy(removed = setOf(syncId(8).hex, syncId(9).hex)) }
        // Another action finds a fault after the list passed, while the first removal is on its way.
        var acted = false
        server.onRequest = { path ->
            if (path == "/v1/devices/remove" && !acted) {
                acted = true
                store.update { it.copy(fault = true) }
            }
        }
        server.answerNext("/v1/devices/remove", null)
        server.answerNext("/v1/devices/remove", HttpResult.NoAnswer)
        assertEquals(DeviceAnswer.Unreachable, devices.list(UNREADABLE))
        assertFalse("the first removal passed after the fault", store.now().fault)
    }

    @Test
    fun aRemoveAfterLeaveMarksNothingForTheNextJoinAndSendsNothing() {
        joined()
        assertEquals(DeviceAnswer.Done(Unit), devices.leave(anyway = true, madeIn = store.now()))
        server.requests.clear()
        assertEquals(DeviceAnswer.Problem, devices.remove(syncId(8), store.now()))
        assertTrue("the next join starts with no removed device", store.now().removed.isEmpty())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun theDeviceCodeComesFromTheServer() {
        joined()
        assertEquals(DeviceAnswer.Done(DeviceCode("ABCD2345", clock.nowMillis + 600_000)), devices.deviceCode(store.now()))
    }

    @Test
    fun aLeaveThatGetsAProblemKeepsTheJoinUnlessTheServerLetGo() {
        val state = joined()
        // The day's requests are used: the server removed nothing, so this phone is still in its list.
        server.refuseNext("/v1/devices/remove", 0x07, 0x02)
        assertEquals(DeviceAnswer.Problem, devices.leave(anyway = false, madeIn = store.now()))
        assertEquals(Stage.JOINED, store.now().stage)
        assertEquals("Apps shows the problem", DayWait.EVERYTHING, store.now().dayWait)
        assertNotNull(keys.sync.crypto.sync.deviceKey(state.deviceAlias!!))
        // The server answers that it removed this phone already: it holds it no longer, and Leave forgets it.
        server.refuseNext("/v1/devices/remove", 0x03)
        assertEquals(DeviceAnswer.Done(Unit), devices.leave(anyway = false, madeIn = store.now()))
        assertEquals(Stage.NOT_JOINED, store.now().stage)
    }

    @Test
    fun leaveSendsAgainARemoveThatDidNotReachTheServerBeforeItLeaves() {
        val state = joined()
        val lost = FakeDevice(syncId(8), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += lost
        server.unreachable = true
        assertEquals(DeviceAnswer.Unreachable, devices.remove(syncId(8), store.now()))
        server.unreachable = false

        assertEquals(DeviceAnswer.Done(Unit), devices.leave(anyway = false, madeIn = store.now()))
        assertTrue("the lost phone is out of the account", lost.removed)
        assertTrue(server.devices.single { it.id == state.deviceId }.removed)
        assertEquals(Stage.NOT_JOINED, store.now().stage)
    }

    @Test
    fun aLeaveWhoseRemovalOfAnotherDeviceFailsAgainKeepsTheJoinAndTheRemoval() {
        val state = joined()
        val lost = FakeDevice(syncId(8), ByteArray(65), removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += lost
        server.unreachable = true
        assertEquals(DeviceAnswer.Unreachable, devices.remove(syncId(8), store.now()))
        server.unreachable = false

        // The list goes, and the removal it sends again gets no answer.
        server.answerNext("/v1/devices/remove", HttpResult.NoAnswer)
        assertEquals(DeviceAnswer.Unreachable, devices.leave(anyway = false, madeIn = store.now()))
        assertEquals(Stage.JOINED, store.now().stage)
        assertTrue("the removal is still kept", syncId(8).hex in store.now().removing)
        assertFalse("this phone did not leave", server.devices.single { it.id == state.deviceId }.removed)
    }

    @Test
    fun leaveRemovesThisPhoneThenForgetsTheServerAndItsKeys() {
        val state = joined()
        assertEquals(DeviceAnswer.Done(Unit), devices.leave(anyway = false, madeIn = store.now()))
        assertTrue(server.devices.single { it.id == state.deviceId }.removed)
        assertEquals(Stage.NOT_JOINED, store.now().stage)
        assertNull(store.now().address)
        assertNull(keys.sync.crypto.sync.deviceKey(state.deviceAlias!!))
        assertEquals(NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
        assertEquals(1, scheduler.cancels)
    }

    @Test
    fun aLeaveWhoseAnswerCameAfterAnotherLeaveAndANewJoinKeepsTheNewJoin() {
        joined()
        val newer = SyncState(stage = Stage.JOINING, address = "https://other.example.org", serverId = syncId(9), joinedAt = clock.nowMillis)
        // While this Leave's request is on its way, a second Leave ends first, and the user starts another join.
        server.onRequest = { path ->
            if (path == "/v1/devices/remove") {
                server.onRequest = {}
                forgetServer(store, keys.sync.crypto.sync, scheduler)
                store.update { newer }
            }
        }
        assertEquals(DeviceAnswer.Done(Unit), devices.leave(anyway = false, madeIn = store.now()))
        assertEquals(newer, store.now())
    }

    @Test
    fun leaveAnywayWhenTheServerCannotBeReached() {
        joined()
        server.unreachable = true
        assertEquals(DeviceAnswer.Unreachable, devices.leave(anyway = false, madeIn = store.now()))
        assertEquals(Stage.JOINED, store.now().stage)
        assertEquals(DeviceAnswer.Done(Unit), devices.leave(anyway = true, madeIn = store.now()))
        assertEquals(Stage.NOT_JOINED, store.now().stage)
    }

    @Test
    fun closeSetsClosingFirstAndStopsForGood() {
        joined()
        assertEquals(DeviceAnswer.Done(Unit), devices.close(store.now()))
        assertEquals(ServerState.CLOSED, server.serverState)
        assertEquals(Stop.CLOSED, store.now().stop)
        assertTrue("the dialog of a close shows until it is read", store.now().closing)
        devices.closeRead()
        assertFalse(store.now().closing)
    }

    @Test
    fun aDeviceRequestThatPassesClearsTheFaultAndTheClock() {
        joined()
        store.update { it.copy(fault = true, clockOff = 7 * 60_000L) }
        assertTrue(devices.deviceCode(store.now()) is DeviceAnswer.Done)
        assertFalse(store.now().fault)
        assertNull(store.now().clockOff)
    }

    @Test
    fun aCloseOnAPhoneThatIsNotJoinedSetsNothingAndSendsNothing() {
        joined()
        store.update { it.copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER) }
        server.requests.clear()
        assertEquals(DeviceAnswer.Problem, devices.close(store.now()))
        assertFalse(store.now().closing)
        assertEquals(emptyList<String>(), server.paths())
    }

    @Test
    fun aListThatPassesClearsTheFaultAndTheClockAlsoWhenARemovalAfterItFails() {
        joined()
        server.devices += FakeDevice(syncId(0x66), ByteArray(65) { 3 }, removed = false, addedAt = 2, sealedName = ByteArray(60))
        store.update { it.copy(fault = true, clockOff = 7 * 60_000L, removed = setOf(syncId(0x66).hex)) }
        server.answerNext("/v1/devices/remove", HttpResult.NoAnswer)
        assertEquals(DeviceAnswer.Unreachable, devices.list("Unknown"))
        assertFalse(store.now().fault)
        assertNull(store.now().clockOff)
    }

    @Test
    fun anActionThatAnswersALowerRevisionKeepsTheHigherOne() {
        joined()
        server.devices += FakeDevice(syncId(0x66), ByteArray(65) { 3 }, removed = false, addedAt = 2, sealedName = ByteArray(60))
        // The server was put back from revision 10 to 5: the next `heads` must still find that.
        store.update { it.copy(revision = 10) }
        server.revision = 5
        assertEquals(DeviceAnswer.Done(Unit), devices.rename("Tablet", store.now()))
        assertEquals(10, store.now().revision)
        assertEquals(DeviceAnswer.Done(Unit), devices.remove(syncId(0x66), store.now()))
        assertEquals(10, store.now().revision)
    }

    @Test
    fun aRemoveWithEveryRemovedIdThatSyncKeepsIsAFault() {
        joined()
        store.update { it.copy(removed = (1..SyncState.MOST_REMOVED).map { number -> "%032x".format(number) }.toSet()) }
        assertEquals(DeviceAnswer.Problem, devices.remove(syncId(0x77), store.now()))
        assertTrue(store.now().fault)
        assertEquals(SyncState.MOST_REMOVED, store.now().removed.size)
    }

    @Test
    fun aCloseThatGotNoAnswerGoesWithItsServerAndOneThatEndedKeepsItsDialog() {
        joined()
        server.unreachable = true
        assertEquals(DeviceAnswer.Unreachable, devices.close(store.now()))
        assertTrue(store.now().closing)
        assertEquals(DeviceAnswer.Done(Unit), devices.leave(anyway = true, madeIn = store.now()))
        assertFalse("no start sends that close to the next server", store.now().closing)

        server.unreachable = false
        joined()
        assertEquals(DeviceAnswer.Done(Unit), devices.close(store.now()))
        forgetServer(store, keys.sync.crypto.sync, scheduler)
        assertTrue("the dialog of a close that ended shows until OK", store.now().closing)
    }

    @Test
    fun theHighestRevisionOfTheRemovalsInAListStaysWhenTheServerIsPutBackBetweenThem() {
        joined()
        server.devices += FakeDevice(syncId(0x66), ByteArray(65) { 3 }, removed = false, addedAt = 2, sealedName = ByteArray(60))
        server.devices += FakeDevice(syncId(0x67), ByteArray(65) { 4 }, removed = false, addedAt = 3, sealedName = ByteArray(60))
        store.update { it.copy(removed = setOf(syncId(0x66).hex, syncId(0x67).hex)) }
        server.revision = 10
        // The server is put back to revision 1 between the two removals.
        var removals = 0
        server.onRequest = { path -> if (path == "/v1/devices/remove" && ++removals == 2) server.revision = 1 }
        assertTrue(devices.list("Unknown") is DeviceAnswer.Done)
        assertEquals(2, removals)
        assertEquals("the next heads finds the put-back", 11L, store.now().revision)
    }

    @Test(timeout = 20_000)
    fun aLeaveWhileACloseIsOnItsWayWaitsForTheClose() {
        joined()
        var leave: Thread? = null
        var leftBeforeTheCloseEnded = false
        server.onRequest = { path ->
            if (path == "/v1/account/delete") {
                leave = thread { devices.leave(anyway = true, madeIn = store.now()) }
                Thread.sleep(300)
                leftBeforeTheCloseEnded = store.now().stage == Stage.NOT_JOINED
            }
        }
        assertEquals(DeviceAnswer.Done(Unit), devices.close(store.now()))
        leave!!.join()
        assertFalse("the Leave waited for the close", leftBeforeTheCloseEnded)
        // The close ended first: the server is closed, and the phone left it with the dialog of the close unread.
        assertEquals(ServerState.CLOSED, server.serverState)
        assertEquals(Stage.NOT_JOINED, store.now().stage)
        assertTrue(store.now().closing)
    }

    @Test(timeout = 20_000)
    fun aCancelWhileACloseIsOnItsWayWaitsForItAndKeepsTheDialogOfACloseThatEnded() {
        joined()
        var cancel: Thread? = null
        var cancelled = false
        var cancelledBeforeTheCloseEnded = false
        server.onRequest = { path ->
            if (path == "/v1/account/delete") {
                cancel = thread { cancelled = devices.cancelClose(store.now()) }
                Thread.sleep(300)
                cancelledBeforeTheCloseEnded = !store.now().closing
            }
        }
        assertEquals(DeviceAnswer.Done(Unit), devices.close(store.now()))
        cancel!!.join()
        assertTrue(cancelled)
        assertFalse("the Cancel waited for the close", cancelledBeforeTheCloseEnded)
        assertEquals(Stop.CLOSED, store.now().stop)
        assertTrue("the close ended: its dialog shows until OK", store.now().closing)
    }

    /** A start read the state while the close waited, and the Cancel came before the start sent it again. */
    @Test
    fun aCancelBetweenTheLookOfAStartAndItsRequestLetsNoCloseGo() {
        joined()
        store.update { it.copy(closing = true) }
        val seenByTheStart = store.now()
        assertTrue(devices.cancelClose(seenByTheStart))
        devices.closeAgain(seenByTheStart)
        assertFalse("/v1/account/delete" in server.paths())
        assertEquals(ServerState.IN_USE, server.serverState)
    }

    @Test
    fun aCancelIsOnlyForTheJoinWhoseCloseShowed() {
        joined()
        server.unreachable = true
        devices.close(store.now())
        val shown = store.now()
        // The phone left and joined again, and a close of the new join waits.
        joined()
        store.update { it.copy(deviceAlias = 2, closing = true) }
        assertTrue(devices.cancelClose(shown))
        assertTrue(store.now().closing)
    }

    @Test
    fun aCloseWhoseAnswerWasLostEndsAtTheNext06() {
        joined()
        server.serverState = ServerState.CLOSED
        assertEquals(DeviceAnswer.Done(Unit), devices.close(store.now()))
        assertEquals(Stop.CLOSED, store.now().stop)
        assertTrue(store.now().closing)
    }

    @Test
    fun anAnswerThatEndsItWritesItsProblem() {
        joined()
        server.refuseNext("/v1/devices", 0x03)
        assertEquals(DeviceAnswer.Problem, devices.list(UNREADABLE))
        assertEquals(Stop.REMOVED, store.now().stop)
        assertEquals("a device action counts no failed run", 0, store.now().failedRuns)
    }

    @Test
    fun aCertificateRefusedForItsDatesIsAServerNotReachedAndCountsNoFailedRun() {
        val state = joined()
        server.answerNext("/v1/devices", HttpResult.CertificateDates)
        assertEquals(DeviceAnswer.Unreachable, devices.list(UNREADABLE))
        assertEquals("nothing is written", state, store.now())
    }

    @Test
    fun aDeviceKeyThatGoesDuringAnActionWhileSyncCannotSaveSaysNotSaved() {
        val state = joined()
        val sync = keys.sync.crypto.sync
        // The request is signed at the clock's time: just then the key is gone and the storage is full.
        val going = Clock {
            sync.deleteDeviceKey(state.deviceAlias!!)
            preferences.failWrites = true
            clock.nowMillis
        }
        val cut = SyncDevices(store, SyncServer(server, sync, going), sync, scheduler, ProblemWriter(store, sync, scheduler, clock), clock)
        assertEquals(DeviceAnswer.NotSaved, cut.list(UNREADABLE))
        assertEquals("nothing was sent", emptyList<String>(), server.paths())

        preferences.failWrites = false
        assertEquals(DeviceAnswer.Problem, devices.list(UNREADABLE))
        assertEquals("the next action writes the stop", Stop.KEYS_GONE, store.now().stop)
    }

    @Test
    fun theRowsAreThisPhoneFirstThenByNameThenWhenAddedThenId() {
        joined()
        val sync = keys.sync.crypto.sync
        fun named(id: Int, name: String?, added: Long) = FakeDevice(
            syncId(id),
            ByteArray(65),
            removed = false,
            addedAt = added,
            sealedName = name?.let { sync.sealName(DeviceId.ofBytes(id(id))!!, it) } ?: ByteArray(60),
        )
        server.devices += listOf(named(0x20, "Tablet", 5), named(0x21, "anna", 9), named(0x22, "Bert", 1), named(0x24, "Bert", 1), named(0x23, "Bert", 0), named(0x25, null, 2))
        val rows = (devices.list(UNREADABLE) as DeviceAnswer.Done).value.rows
        assertTrue(rows.first().thisPhone)
        assertEquals(
            listOf(syncId(0x25), syncId(0x21), syncId(0x23), syncId(0x22), syncId(0x24), syncId(0x20)),
            rows.drop(1).map { it.id },
        )
    }

    @Test
    fun aRenameWhoseAnswerCameAfterALeaveWritesNothing() {
        joined()
        server.onRequest = { path -> if (path == "/v1/devices/name") forgetServer(store, keys.sync.crypto.sync, scheduler) }
        devices.rename("Tablet", store.now())
        assertEquals(SyncState(), store.now())
    }

    private companion object {
        const val UNREADABLE = "A device with a name this phone cannot read"
    }
}
