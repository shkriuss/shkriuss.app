package app.shkriuss.feature.sync

import android.os.Bundle
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.NameKeyState
import app.shkriuss.core.data.Clock
import app.shkriuss.core.sync.Courier
import app.shkriuss.core.sync.Refusal
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.TestClock
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.concurrent.thread

/**
 * What Sync does at each start, what its own courier provider answers, and
 * the problems in their order (docs/apps/sync/spec.md, "Stopped between
 * two writes", "Problems"; docs/architecture/sync-protocol.md, "What the
 * Sync app answers").
 */
@RunWith(RobolectricTestRunner::class)
class SyncServicesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock()
    private val keys by lazy { TestKeys(temporary.newFolder()) }
    private val server by lazy { FakeServer(clock) }
    private val store = SyncStateStore(MemoryPreferences())
    private val scheduler = FakeScheduler()
    private var metered = false
    private val services by lazy {
        val sync = keys.sync.crypto.sync
        SyncServices(store, sync, SyncServer(server, sync, clock), FakeCouriers(), scheduler, { metered }, clock, "Pixel 9 Pro")
    }
    private val water = AppName.of("water")

    private fun call(method: String, version: Int = Courier.VERSION) = services.answer(water, method, Bundle().apply { putInt(Courier.VERSION_KEY, version) })

    @Test
    fun aCancelOfTheJoinGoesOnceAndIsForgottenBeforeItsAnswerComes() {
        store.update { joinedState(keys, server, clock) }
        val queued = ArrayDeque<Runnable>()
        val work = Executor { queued += it }.asCoroutineDispatcher()
        val first = services.cancelJoin("sync.example.workers.dev", work)
        assertTrue("a second press gets the cancel that goes", services.cancelJoin("", work) === first)
        assertTrue("a screen made since finds it", services.joinCancel() === first)
        var atTheAnswer: JoinCancel? = first
        first.done.invokeOnCompletion { atTheAnswer = services.joinCancel() }
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertTrue(runBlocking { first.done.await() })
        assertNull("forgotten before the answer comes", atTheAnswer)
        assertEquals("one cancel", 1, scheduler.cancels)
        assertEquals(Stage.NOT_JOINED, store.now().stage)

        // Also when the cancel runs at once, on the thread that asks for it.
        val atOnce = services.cancelJoin("", Dispatchers.Unconfined)
        assertTrue(atOnce.done.isCompleted)
        assertNull(services.joinCancel())
    }

    @Test
    fun theJobOfTheStartEndsOnlyOnceEveryWaiterWasTold() {
        // A waiter on a thread that is slow to take the news, as a screen's main thread can be.
        val told = AtomicBoolean(false)
        val slow = Executor { news ->
            Thread.sleep(SLOW_MILLIS)
            told.set(true)
            news.run()
        }.asCoroutineDispatcher()
        CoroutineScope(slow).launch(start = CoroutineStart.UNDISPATCHED) { services.awaitStart() }
        runBlocking { services.start().join() }
        assertTrue(told.get())
    }

    @Test
    fun aJoinedPhoneAsksForItsPeriodicWorkAtEachStart() {
        store.update { joinedState(keys, server, clock) }
        services.startChecks()
        assertEquals(1, scheduler.periodic)
        assertEquals(Stage.JOINED, store.now().stage)
    }

    @Test
    fun aCloseThatGotNoAnswerIsSentAgainAtStartUntilTheServerAnswers() {
        // Sync stopped after `closing` was written, before `account/delete` left.
        store.update { joinedState(keys, server, clock).copy(closing = true) }
        server.unreachable = true
        services.startChecks()
        assertEquals(listOf("/v1/account/delete"), server.paths())
        assertEquals("sync goes on until an answer comes", Stage.JOINED, store.now().stage)
        assertTrue(store.now().closing)
        assertEquals(1, scheduler.periodic)

        server.unreachable = false
        server.requests.clear()
        services.startChecks()
        assertEquals(listOf("/v1/account/delete"), server.paths())
        assertEquals(ServerState.CLOSED, server.serverState)
        assertEquals(Stop.CLOSED, store.now().stop)
        assertTrue("the dialog of a close shows until OK", store.now().closing)
        assertEquals("no periodic work for a closed server", 1, scheduler.periodic)
    }

    @Test
    fun thePeriodicWorkIsAskedForOnlyWhileThePhoneIsStillJoinedAsTheStartReadIt() {
        store.update { joinedState(keys, server, clock) }
        val read = store.now()
        // A Leave after the start read the state, and before it asked for the periodic work.
        forgetServer(store, keys.sync.crypto.sync, scheduler)
        services.schedulePeriodicWhileJoinedAs(read)
        assertEquals(0, scheduler.periodic)
        store.update { read }
        services.schedulePeriodicWhileJoinedAs(read)
        assertEquals(1, scheduler.periodic)
    }

    @Test
    fun aStartCancelsTheJobsOfAPhoneThatIsNotJoinedAndKeepsThoseOfAJoinedOne() {
        // A cancel that Android refused, after a Leave, is tried again at the next start.
        services.startChecks()
        assertEquals(1, scheduler.cancels)
        store.update { joinedState(keys, server, clock) }
        services.startChecks()
        assertEquals("a joined phone keeps its jobs", 1, scheduler.cancels)
    }

    @Test
    fun aJoinedPhoneThatLostItsKeysStops() {
        store.update { joinedState(keys, server, clock) }
        keys.sync.crypto.sync.deleteNameKey()
        services.startChecks()
        assertEquals(Stop.KEYS_GONE, store.now().stop)
        assertEquals(0, scheduler.periodic)
    }

    @Test
    fun deviceKeysThatNoStateNamesGoAtStart() {
        val sync = keys.sync.crypto.sync
        val left = sync.newDeviceKeyNumber()
        sync.makeDeviceKey(left)
        store.update { joinedState(keys, server, clock) }
        services.startChecks()
        assertNull(sync.deviceKey(left))
        assertTrue(sync.deviceKey(store.now().deviceAlias!!) != null)
    }

    @Test
    fun aRemovedPhoneWhoseKeyStayedLosesItAtTheNextStart() {
        // The deletion after the `03` failed: the state still names the key.
        val state = joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.REMOVED)
        store.update { state }
        services.startChecks()
        assertNull(keys.sync.crypto.sync.deviceKey(state.deviceAlias!!))
        assertEquals(Stop.REMOVED, store.now().stop)
    }

    @Test
    fun aPhoneStoppedForAVersionKeepsItsKey() {
        val state = joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER)
        store.update { state }
        server.highest = 0
        services.startChecks()
        assertTrue(keys.sync.crypto.sync.deviceKey(state.deviceAlias!!) != null)
    }

    @Test
    fun lostKeysFoundBeforeALeaveStopNothing() {
        val sync = keys.sync.crypto.sync
        val joined = joinedState(keys, server, clock)
        store.update { joined }
        // The check at start read the joined state; the user left before it wrote.
        forgetServer(store, sync, scheduler)
        val problems = ProblemWriter(store, sync, scheduler, clock)
        assertFalse(problems.stop(Stop.KEYS_GONE, onlyIf = { it.isSameDeviceAs(joined) }))
        assertEquals(Stage.NOT_JOINED, store.now().stage)
        store.update { joined }
        assertTrue("the same device still stops", problems.stop(Stop.KEYS_GONE, onlyIf = { it.isSameDeviceAs(joined) }))
        assertEquals(Stop.KEYS_GONE, store.now().stop)
    }

    @Test
    fun aPhoneThatHasNotJoinedKeepsNoKey() {
        val state = joinedState(keys, server, clock)
        services.startChecks()
        assertNull(keys.sync.crypto.sync.deviceKey(state.deviceAlias!!))
        assertEquals(NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
    }

    /** Services of a start whose state file is there and cannot be read. What the file holds stays in [preferences]. */
    private fun startWithAnUnreadableFile(preferences: MemoryPreferences): Pair<SyncStateStore, SyncServices> {
        preferences.unreadable = true
        val unread = SyncStateStore(preferences) { true }
        preferences.unreadable = false
        return unread to servicesOf(unread)
    }

    private fun servicesOf(store: SyncStateStore): SyncServices {
        val sync = keys.sync.crypto.sync
        return SyncServices(store, sync, SyncServer(server, sync, clock), FakeCouriers(), scheduler, { false }, clock, "Pixel 9 Pro")
    }

    @Test
    fun aStartThatCannotReadTheStateFileKeepsTheKeysAndTheJobsAndTheNextStartGoesOn() {
        val preferences = MemoryPreferences()
        val joined = joinedState(keys, server, clock)
        SyncStateStore(preferences).update { joined }

        val (unread, services) = startWithAnUnreadableFile(preferences)
        services.startChecks()
        assertEquals("the join steps open", Stage.NOT_JOINED, unread.now().stage)
        assertEquals(0, scheduler.cancels)
        assertTrue(keys.sync.crypto.sync.deviceKey(joined.deviceAlias!!) != null)
        // Back from step 2 to step 1, with no address entered.
        runBlocking { services.cancelJoin("", Dispatchers.Unconfined).done.await() }
        assertEquals("there is no join to cancel", 0, scheduler.cancels)
        assertEquals(NameKeyState.STORED, keys.sync.crypto.sync.nameKeyState())

        val next = SyncStateStore(preferences) { true }
        servicesOf(next).startChecks()
        assertEquals(joined, next.now())
        assertEquals("sync goes on", 1, scheduler.periodic)
        assertEquals(0, scheduler.cancels)
    }

    @Test
    fun aJoinStartedAtAStartThatCouldNotReadTheStateFileTakesThePlaceOfTheOldOne() {
        val preferences = MemoryPreferences()
        val old = joinedState(keys, server, clock)
        SyncStateStore(preferences).update { old }

        val (unread, services) = startWithAnUnreadableFile(preferences)
        services.startChecks()
        // Its first write replaces the file, and with it the old join.
        preferences.values.clear()
        assertEquals(AddressStep.Ready(hasAccount = true), services.join.enterAddress(server.address))
        assertEquals("no name key of the old join is left", NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
        assertTrue(services.join.joinRequest() is KeyStep.Request)
        val new = unread.now().deviceAlias!!
        assertTrue("a key of its own", new != old.deviceAlias)

        servicesOf(SyncStateStore(preferences) { true }).startChecks()
        assertNull("the next start reads the file, and deletes the old key", keys.sync.crypto.sync.deviceKey(old.deviceAlias!!))
        assertTrue(keys.sync.crypto.sync.deviceKey(new) != null)
    }

    @Test
    fun aJoinLeftForADayIsCancelled() {
        store.update { it.copy(stage = Stage.JOINING, joinedAt = clock.nowMillis, address = server.address, deleteSetupCode = listOf(server.address)) }
        clock.advanceBy(SyncJoin.JOIN_LIFE_MILLIS - 1)
        services.startChecks()
        assertEquals(Stage.JOINING, store.now().stage)
        clock.advanceBy(1)
        services.startChecks()
        assertEquals(SyncState(deleteSetupCode = listOf(server.address)), store.now())
    }

    @Test
    fun aPhoneStoppedForAVersionReadsInfoAgainAndGoesOnWhenItNamesVersion1() {
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER) }
        server.highest = 0
        services.startChecks()
        assertEquals(Stop.UPDATE_SERVER, store.now().stop)
        server.highest = 1
        services.startChecks()
        assertEquals(Stage.JOINED, store.now().stage)
        assertEquals(1, scheduler.periodic)
    }

    @Test
    fun aStopThatOnlyAJoinEndsDeletesTheNameKeyAndAVersionStopKeepsIt() {
        val sync = keys.sync.crypto.sync
        val problems = ProblemWriter(store, sync, scheduler, clock)
        listOf(Stop.NOT_A_DEVICE, Stop.REMOVED, Stop.CLOSED, Stop.KEYS_GONE).forEach { stop ->
            store.update { joinedState(keys, server, clock) }
            assertTrue(problems.stop(stop))
            assertEquals("$stop", NameKeyState.MISSING, sync.nameKeyState())
        }
        listOf(Stop.UPDATE_SYNC, Stop.UPDATE_SERVER).forEach { stop ->
            store.update { joinedState(keys, server, clock) }
            assertTrue(problems.stop(stop))
            assertEquals("$stop", NameKeyState.STORED, sync.nameKeyState())
        }
    }

    @Test
    fun aVersionCheckThatFindsTheServerClosedDeletesTheNameKey() {
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER) }
        server.serverState = ServerState.CLOSED
        services.startChecks()
        assertEquals(Stop.CLOSED, store.now().stop)
        assertEquals(NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
    }

    @Test
    fun aStartDeletesANameKeyThatAStoppedPhoneNoLongerNeeds() {
        // The deletion at the stop failed, so the name key is still there.
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.CLOSED) }
        services.startChecks()
        assertEquals(NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())

        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SYNC) }
        server.lowest = 2
        server.highest = 2
        services.startChecks()
        assertEquals(Stop.UPDATE_SYNC, store.now().stop)
        assertEquals("a version stop keeps it", NameKeyState.STORED, keys.sync.crypto.sync.nameKeyState())
    }

    @Test
    fun aNameKeyOfAnEarlierServerGoesAtTheStartOfANewJoin() {
        // The name key of the server before, whose deletion failed when another server was chosen.
        joinedState(keys, server, clock)
        store.update { SyncState(stage = Stage.JOINING, joinedAt = clock.nowMillis, address = "https://other.example.workers.dev", serverId = syncId(5)) }
        services.startChecks()
        assertEquals(NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
        assertEquals("the join goes on", Stage.JOINING, store.now().stage)
    }

    @Test
    fun aJoinMadeWhileTheStartCancelsADayOldOneStays() {
        var hook: () -> Unit = {}
        val hooked = object : Clock {
            override fun nowMillis(): Long {
                val once = hook
                hook = {}
                once()
                return clock.nowMillis
            }
        }
        val sync = keys.sync.crypto.sync
        val starting = SyncServices(store, sync, SyncServer(server, sync, hooked), FakeCouriers(), scheduler, { metered }, hooked, "Pixel 9 Pro")
        store.update { SyncState(stage = Stage.JOINING, joinedAt = clock.nowMillis - SyncJoin.JOIN_LIFE_MILLIS, address = server.address, serverId = server.serverId) }
        val fresh = SyncState(stage = Stage.JOINING, joinedAt = clock.nowMillis, address = "https://other.example.workers.dev", serverId = syncId(5))
        // The user starts a new join while the start looks at the day-old one.
        hook = { store.update { fresh } }
        starting.startChecks()
        assertEquals(fresh, store.now())
    }

    @Test
    fun aPhoneStoppedForAVersionWhoseDeviceKeyIsGoneStopsForItsKeysAtStart() {
        for (stop in listOf(Stop.UPDATE_SYNC, Stop.UPDATE_SERVER)) {
            val joined = joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = stop)
            store.update { joined }
            keys.sync.crypto.sync.deleteDeviceKey(joined.deviceAlias!!)
            server.requests.clear()
            services.startChecks()
            assertEquals(Stop.KEYS_GONE, store.now().stop)
            assertTrue("no info is asked for keys that are gone", server.requests.isEmpty())
        }
    }

    @Test
    fun aVersionCheckThatPassesClearsTheFaultAndTheClock() {
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER, fault = true, clockOff = 7 * 60_000L) }
        services.startChecks()
        assertEquals(Stage.JOINED, store.now().stage)
        assertFalse(store.now().fault)
        assertNull(store.now().clockOff)
    }

    @Test
    fun aVersionCheckWhoseServerClockIsOffKeepsTheClock() {
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER, fault = true, clockOff = 7 * 60_000L) }
        server.clockOffset = 7 * 60_000L
        services.startChecks()
        assertEquals(Stage.JOINED, store.now().stage)
        assertFalse(store.now().fault)
        assertEquals("info is not signed: its clock alone does not end the line", 7 * 60_000L, store.now().clockOff)
    }

    @Test
    fun aPokeMarksTheAppAndAsksForARunSoon() {
        store.update { joinedState(keys, server, clock) }
        assertEquals(0, call(Courier.POKE)!!.size())
        assertTrue(store.now().app("water").poked)
        assertEquals(listOf(false), scheduler.soon)
    }

    @Test
    fun anAppWhoseNameIsTooLongForAnAppNameGetsNothing() {
        store.update { joinedState(keys, server, clock) }
        val long = AppName.of("a".repeat(33))
        val version = Bundle().apply { putInt(Courier.VERSION_KEY, Courier.VERSION) }
        assertNull(services.answer(long, Courier.POKE, version))
        assertNull(services.answer(long, Courier.STATE, version))
        assertFalse("nothing is kept for it", "a".repeat(33) in store.now().apps)
        assertEquals(emptyList<Boolean>(), scheduler.soon)
    }

    @Test
    fun aPokeBeforeTheJoinAsksForNothing() {
        call(Courier.POKE)
        assertFalse(store.now().app("water").poked)
        assertEquals(emptyList<Boolean>(), scheduler.soon)
    }

    @Test
    fun theStateSaysWhereThisPhoneStandsForTheAppThatAsks() {
        var state = SyncAppState.read(call(Courier.STATE)!!.getByteArray(Courier.BYTES)!!)!!
        assertFalse(state.joined)
        assertEquals(SyncStop.NOT_JOINED, state.stop)

        store.update { joinedState(keys, server, clock).withApp("water") { it.copy(goodAt = 77) } }
        metered = true
        state = SyncAppState.read(call(Courier.STATE)!!.getByteArray(Courier.BYTES)!!)!!
        assertTrue(state.joined)
        assertEquals(77, state.goodAt)
        assertEquals(SyncStop.NONE, state.stop)
        assertTrue("files wait for an unmetered network", state.filesWaitForUnmetered)

        store.update { it.copy(dayWait = DayWait.EVERYTHING, dayWaitUntil = SyncRun.nextUtcMidnight(clock.nowMillis)) }
        state = SyncAppState.read(call(Courier.STATE)!!.getByteArray(Courier.BYTES)!!)!!
        assertEquals(SyncStop.DAY_LIMIT, state.stop)
        assertEquals(SyncRun.nextUtcMidnight(clock.nowMillis), state.value)
    }

    @Test
    fun aDataAppIsToldThatTheServerCannotBeReachedAlsoWhenItsCertificateIsRefusedForItsDates() {
        store.update { joinedState(keys, server, clock).copy(failedRuns = 3, certificateDates = true) }
        val state = SyncAppState.read(call(Courier.STATE)!!.getByteArray(Courier.BYTES)!!)!!
        assertTrue(state.joined)
        assertEquals(SyncStop.CANNOT_REACH, state.stop)
        assertEquals("no offset of the clock, which nobody knows", 0, state.value)
    }

    @Test
    fun aCallOfAnotherVersionIsRefusedAndAnyOtherCallGetsNothing() {
        assertEquals(Refusal.UPDATE.name, call(Courier.STATE, version = 2)!!.getString(Courier.REFUSAL))
        assertNull(call(Courier.EXPORT))
        assertNull(services.answer(water, Courier.STATE, null)?.getByteArray(Courier.BYTES))
    }

    @Test
    fun theProblemsComeInTheirOrder() {
        val joined = joinedState(keys, server, clock)
        val now = clock.nowMillis
        assertNull(problemOf(joined, now))
        assertEquals(SyncProblem.PUT_BACK, problemOf(joined.copy(putBack = true), now))
        assertEquals(SyncProblem.CANNOT_REACH, problemOf(joined.copy(putBack = true, failedRuns = 3), now))
        assertEquals(SyncProblem.CERTIFICATE_DATES, problemOf(joined.copy(putBack = true, failedRuns = 3, certificateDates = true), now))
        assertEquals("the server's own word on the clock comes first", SyncProblem.CLOCK, problemOf(joined.copy(failedRuns = 3, certificateDates = true, clockOff = 1), now))
        assertEquals(SyncProblem.FULL, problemOf(joined.copy(failedRuns = 3, full = true), now))
        val day = joined.copy(full = true, dayWait = DayWait.EVERYTHING, dayWaitUntil = SyncRun.nextUtcMidnight(now))
        assertEquals(SyncProblem.DAY_LIMIT, problemOf(day, now))
        assertEquals(SyncProblem.FAULT, problemOf(day.copy(fault = true), now))
        assertEquals(SyncProblem.CLOCK, problemOf(day.copy(fault = true, clockOff = 1), now))
        assertEquals(SyncProblem.UPDATE_SYNC, problemOf(joined.copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SYNC), now))
        assertEquals(SyncProblem.CLOSED, problemOf(joined.copy(stage = Stage.STOPPED, stop = Stop.CLOSED), now))
        assertNull("a join has no problem", problemOf(SyncState(stage = Stage.JOINING), now))
    }

    @Test
    fun tryAgainAsksForARunThatSkipsTheWait() {
        store.update { joinedState(keys, server, clock) }
        assertTrue(services.tryAgain())
        assertEquals(listOf(true), scheduler.soon)
        scheduler.refuse = true
        assertFalse("Could not start a run", services.syncNow())
    }

    @Test
    fun theVersionCheckOfTryAgainLeavesAJoinStartedSince() {
        val queued = ArrayDeque<Runnable>()
        val sync = keys.sync.crypto.sync
        val held = SyncServices(
            store, sync, SyncServer(server, sync, clock), FakeCouriers(), scheduler, { metered }, clock, "Pixel 9 Pro",
            work = Executor { queued += it }.asCoroutineDispatcher(),
        )
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER) }
        assertTrue(held.tryAgain())
        // Before the check runs, the user chose Join another server, and step 2 started a new join.
        forgetServer(store, sync, scheduler)
        store.update {
            it.copy(stage = Stage.JOINING, joinedAt = clock.nowMillis, address = server.address, serverId = server.serverId, infoAt = clock.nowMillis)
        }
        val joining = store.now()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals("the new join is kept", joining, store.now())
        assertTrue(server.paths().none { it == "/v1/info" })
    }

    @Test
    fun tryAgainWhileTheKeystoreCannotBeUsedKeepsTheProblem() {
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER) }
        keys.sync.keystoreFails = true
        assertNull("nothing closes Sync", uncaughtIn { services.tryAgain() })
        assertEquals(Stop.UPDATE_SERVER, store.now().stop)

        keys.sync.keystoreFails = false
        assertNull(uncaughtIn { services.tryAgain() })
        assertEquals("Try again once more goes on", Stage.JOINED, store.now().stage)
    }

    @Test
    fun aNameKeyThatCannotBeDeletedNowEndsNoLeaveNoStopAndNoStart() {
        val sync = keys.sync.crypto.sync
        store.update { joinedState(keys, server, clock) }
        keys.sync.keysetChangeFails = true
        assertTrue(forgetServer(store, sync, scheduler))
        assertEquals(Stage.NOT_JOINED, store.now().stage)

        keys.sync.keysetChangeFails = false
        store.update { joinedState(keys, server, clock) }
        keys.sync.keysetChangeFails = true
        assertTrue(ProblemWriter(store, sync, scheduler, clock).stop(Stop.CLOSED))
        assertEquals(Stop.CLOSED, store.now().stop)

        keys.sync.keysetChangeFails = false
        joinedState(keys, server, clock)
        keys.sync.keysetChangeFails = true
        val cancels = scheduler.cancels
        services.startChecks()
        assertTrue("the checks after the keys go on", scheduler.cancels > cancels)
    }

    /** On a phone the connection fails first, as the next test acts out. Should the server answer all the same, its answer is stored. */
    @Test
    fun anAnswerThatAClockBefore1970OrPast9999IsOffIsStored() {
        listOf(-1L, -DAYS_1000, SyncState.LATEST_TIME, SyncState.LATEST_TIME + 1, Long.MAX_VALUE, Long.MIN_VALUE).forEach { wrong ->
            val right = clock.nowMillis
            store.update { joinedState(keys, server, clock) }
            server.requests.clear()
            clock.nowMillis = wrong
            // The server is right: its `info` is hours off the phone's clock, and it refuses the time of `heads`.
            server.clockOffset = right - wrong
            server.answerNext("/v1/heads", HttpResult.Answer(200, Bytes().u8(5).i64(right).done()))
            assertEquals("$wrong", RunEnd.ENDED, runBlocking { services.run.run(asked = true) })
            assertEquals("$wrong", SyncProblem.CLOCK, problemOf(store.now(), services.clock.nowMillis()))
            assertEquals(right - services.clock.nowMillis(), store.now().clockOff)
            assertTrue(server.paths().contains("/v1/heads"))
            clock.nowMillis = right
            server.clockOffset = 0
        }
    }

    @Test
    fun aClockBefore1970OrPast9999StoresOnlyTimesSyncCanKeep() {
        listOf(-1L, SyncState.LATEST_TIME + 1).forEach { wrong ->
            val right = clock.nowMillis
            store.update { joinedState(keys, server, clock) }
            clock.nowMillis = wrong
            server.requests.clear()
            // Android takes no certificate for valid at such a time. Three such runs store the end of the 4-hour wait, and a used-up day its end.
            repeat(SyncState.MOST_FAILED_RUNS) {
                server.answerNext("/v1/info", HttpResult.CertificateDates)
                assertEquals(RunEnd.ENDED, runBlocking { services.run.run(asked = false) })
            }
            assertEquals("$wrong", List(SyncState.MOST_FAILED_RUNS) { "/v1/info" }, server.paths())
            assertEquals("$wrong", SyncProblem.CERTIFICATE_DATES, problemOf(store.now(), services.clock.nowMillis()))
            assertEquals("$wrong", services.clock.nowMillis() + SyncRun.RETRY_WAIT_MILLIS, store.now().retryAt)
            store.update { it.withDayWait(DayWait.EVERYTHING, services.clock.nowMillis()) }
            assertEquals("$wrong", SyncRun.nextUtcMidnight(services.clock.nowMillis()), store.now().dayWaitUntil)
            clock.nowMillis = right
        }
        assertEquals("Apps waits for the next minute", 0, SyncClock.LAST_MILLIS % MINUTE)
        assertEquals("a right clock is not changed", clock.nowMillis, services.clock.nowMillis())
    }

    /** What [action], and the work it starts on the scope of [services], throws with nobody to catch it. On a phone it closes Sync. */
    private fun uncaughtIn(action: () -> Unit): Throwable? {
        val seen = AtomicReference<Throwable?>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, thrown -> seen.set(thrown) }
        try {
            action()
            runBlocking { services.scope.coroutineContext[Job]!!.children.forEach { it.join() } }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        return seen.get()
    }

    @Test
    fun aStopThatComesWithAPokeCancelsTheJobThePokeAskedFor() {
        store.update { joinedState(keys, server, clock) }
        // A run finds this phone removed just as Water pokes: the stop writes, then cancels the jobs.
        var stop: Thread? = null
        scheduler.onRunSoon = {
            scheduler.onRunSoon = {}
            val stopping = thread {
                store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
                scheduler.cancel()
            }
            stop = stopping
            // A stop that waits for the store comes after this job, and cancels it.
            stopping.join(300)
        }
        call(Courier.POKE)
        stop!!.join()
        assertEquals("the poke's job does not outlive the stop", "cancel", scheduler.events.last())
    }

    @Test
    fun aCloseThatAVersionStopCutGoesAgainWhenTheStopEnds() {
        // `account/delete` got `01`: the close waits, and the phone stopped for the server's version.
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER, closing = true) }
        // The server was updated. This start finds version 1 and ends the stop.
        services.startChecks()
        assertTrue("the close goes again", server.paths().contains("/v1/account/delete"))
        assertEquals(Stop.CLOSED, store.now().stop)
    }

    @Test
    fun anInfoWhoseAnswerCameAfterALeaveWritesNothing() {
        store.update { joinedState(keys, server, clock).copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER) }
        server.onRequest = { path -> if (path == "/v1/info") forgetServer(store, keys.sync.crypto.sync, scheduler) }
        services.startChecks()
        assertEquals(SyncState(), store.now())
        assertEquals("no periodic job for a server the phone left", 0, scheduler.periodic)
    }

    private companion object {
        const val SLOW_MILLIS = 300L
        const val DAYS_1000 = 1_000 * SyncRun.DAY_MILLIS
        const val MINUTE = 60_000L
    }
}
