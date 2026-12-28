package app.shkriuss.feature.sync

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.NameKeyState
import app.shkriuss.core.crypto.RequestMethod
import app.shkriuss.core.data.Clock
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.sync.ComparisonState
import app.shkriuss.core.sync.ListedStream
import app.shkriuss.core.sync.StreamWork
import app.shkriuss.core.testing.TestClock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * One run of Sync against a server in memory and data apps in memory
 * (docs/architecture/sync-protocol.md, "When the Sync app runs";
 * docs/apps/sync/spec.md, "When Sync runs" and "Problems").
 */
class SyncRunTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock()
    private val keys by lazy { TestKeys(temporary.newFolder()) }
    private val server by lazy { FakeServer(clock) }
    private val water = FakeDataApp("water")
    private val notes = FakeDataApp("notes")
    private val couriers = FakeCouriers(water, notes)
    private val store = SyncStateStore(MemoryPreferences())
    private val scheduler = FakeScheduler()
    private var metered = false
    private val run by lazy {
        val sync = keys.sync.crypto.sync
        SyncRun(store, SyncServer(server, sync, clock), couriers, sync, { metered }, ProblemWriter(store, sync, scheduler, clock), clock)
    }

    private fun joined() {
        val state = joinedState(keys, server, clock)
        store.update { state }
    }

    private fun run(asked: Boolean = false): RunEnd = runBlocking { run.run(asked) }

    private fun storeOnServer(app: String, vararg numbers: Long) {
        numbers.forEach { number -> server.records.getOrPut(app) { mutableListOf() } += FakeRecord(id(number.toInt()), number, blob(server.keyId, number.toInt())) }
        server.heads[app] = numbers.max()
    }

    @Test
    fun aPhoneThatHasNotJoinedMakesNoRequest() {
        assertEquals(RunEnd.NOT_JOINED, run())
        store.update { it.copy(stage = Stage.JOINING) }
        assertEquals(RunEnd.NOT_JOINED, run())
        assertEquals(emptyList<String>(), server.paths())
    }

    @Test
    fun theFirstRunOfADayAsksEveryAppAndReadsTheDevicesThenAQuietRunAsksOnlyHeads() {
        joined()
        assertEquals(RunEnd.WORKED, run())
        assertEquals(listOf("/v1/heads", "/v1/devices"), server.paths())
        assertEquals(listOf("status", "export", "streams", "export", "status"), water.calls)
        assertNotNull(store.now().syncedAt)
        assertNotNull(store.now().app("water").goodAt)

        server.requests.clear()
        water.calls.clear()
        clock.advanceBy(15 * 60 * 1000L)
        assertEquals(RunEnd.WORKED, run())
        assertEquals("a quiet run: one request", listOf("/v1/heads"), server.paths())
        assertEquals("no app is woken", emptyList<String>(), water.calls)
    }

    @Test
    fun anAppWhoseHeadMovedFetchesEveryPageAndRemembersTheHead() {
        joined()
        run()
        storeOnServer("water", 1, 2, 3)
        store.update { it.copy(limits = Limits(2, 524_288, 256)) }
        server.requests.clear()
        assertEquals(RunEnd.WORKED, run())
        assertEquals(listOf("/v1/heads", "/v1/changes", "/v1/changes"), server.paths())
        assertEquals(3, water.taken.size)
        assertEquals(3, water.cursor)
        assertEquals(3, store.now().app("water").head)
        assertEquals("notes had nothing", emptyList<String>(), notes.taken)
    }

    @Test
    fun aPokedAppIsServedAndThePokeIsCleared() {
        joined()
        run()
        notes.toSend += id(9) to blob(server.keyId, 9)
        store.update { state -> state.withApp("notes") { it.copy(poked = true) } }
        assertEquals(RunEnd.WORKED, run())
        assertEquals(emptyList<Pair<ByteArray, ByteArray>>(), notes.toSend)
        assertEquals(1L, server.heads["notes"])
        assertFalse(store.now().app("notes").poked)
        assertFalse("nothing left to do", store.now().app("notes").work)
    }

    @Test
    fun aRunTheUserAskedForServesEveryAppAlsoOneWhosePokeWasLost() {
        joined()
        run()
        notes.toSend += id(9) to blob(server.keyId, 9)
        run()
        assertEquals("a run of Android's own knows nothing of the change", 1, notes.toSend.size)

        assertEquals(RunEnd.WORKED, run(asked = true))

        assertEquals(emptyList<Pair<ByteArray, ByteArray>>(), notes.toSend)
        assertEquals(1L, server.heads["notes"])
    }

    @Test
    fun aServerPutBackToTheHeadBeforeThisPhoneSentIsNoticedAtTheNextRun() {
        joined()
        run()
        water.toSend += id(1) to blob(server.keyId, 1)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(1L, server.heads["water"])

        // Nothing changed since: a quiet run does not serve Water again.
        water.calls.clear()
        run()
        assertEquals(emptyList<String>(), water.calls)

        // The server is put back to where it was before Water sent: its head, and what it told this phone, are 0 again.
        server.heads["water"] = 0
        server.told["water"] = 0
        server.records["water"]?.clear()
        run()
        assertTrue("Water is served, and its fetch tells the server that it knows more", water.calls.contains("status"))
    }

    @Test
    fun aServerPutBackBelowWhatItToldThisPhoneIsNoticedAlsoWhenTheCursorStayedBehind() {
        joined()
        run()
        water.toSend += id(9) to blob(server.keyId, 9)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        // Another device's record comes between this run's fetch and its send: Water's cursor stays at 0, its Known moves to 2.
        water.onExport = { storeOnServer("water", 1) }
        run()
        assertEquals(0L, water.cursor)
        assertEquals(2L, water.known)

        // The server is put back to where its head is Water's cursor, and it told this phone no more than that.
        server.heads["water"] = 0
        server.told["water"] = 0
        server.records["water"]?.clear()
        water.calls.clear()
        run()
        assertTrue("Water is served: the server told this phone less than its Known", water.calls.contains("status"))
    }

    @Test
    fun aRecordThatChangedOnTheServerIsFetchedBeforeTheNextBatch() {
        joined()
        run()
        water.toSend += id(1) to blob(server.keyId, 1)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        // The server's copy changed after the batch's cursor: refused with 01.
        server.answerNext("/v1/changes", HttpResult.Answer(200, Bytes().u8(0).bytes(server.epoch.toBytes()).i64(0).i64(0).i32(1).u8(1).done()))
        server.requests.clear()
        run()
        val changes = server.requests.filter { it.url.contains("/v1/changes") }.map { it.method }
        assertEquals(listOf(RequestMethod.POST, RequestMethod.GET, RequestMethod.POST), changes)
        assertEquals(0, water.toSend.size)
    }

    @Test
    fun aFullServerStopsSendingUntilTheNextDayOrTryAgain() {
        joined()
        run()
        water.toSend += id(3) to blob(server.keyId, 3)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.refuseNext("/v1/changes", 0x08)
        run()
        assertTrue(store.now().full)
        assertEquals(SyncProblem.FULL, problemOf(store.now(), clock.nowMillis))

        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertFalse("sending is tried once a day", "/v1/changes" in server.paths())

        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run(asked = true)
        assertFalse("Try again sends, and a stored batch ends it", store.now().full)
        assertEquals(1L, server.heads["water"])
    }

    @Test
    fun aWaitOfEveryRequestStaysWhenALaterBatchOfAComparisonIsAnswered0701() {
        joined()
        run()
        water.comparison = ComparisonState.SENDING
        water.comparisonToSend += id(4) to blob(server.keyId, 4)
        water.toSend += id(5) to blob(server.keyId, 5)
        // The ordinary batch is stored. While the comparison's batch is on its way, a device action gets 07 02.
        var sends = 0
        server.onRequest = { path ->
            if (path == "/v1/changes" && server.requests.last().method == RequestMethod.POST && ++sends == 2) {
                store.update { it.copy(dayWait = DayWait.EVERYTHING, dayWaitUntil = SyncRun.nextUtcMidnight(clock.nowMillis)) }
            }
        }
        server.answerNext("/v1/changes", null)
        server.refuseNext("/v1/changes", 0x07, 0x01)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(2, sends)
        assertEquals("every request still waits", DayWait.EVERYTHING, store.now().dayWait)
        assertEquals(SyncProblem.DAY_LIMIT, problemOf(store.now(), clock.nowMillis))
    }

    @Test
    fun aRevisionThatADeviceActionWritesWhileHeadsIsOnItsWayIsNoPutBackAndStays() {
        joined()
        run()
        // Another device changed the list, so the run reads it.
        server.revision = store.now().revision + 1
        val newer = server.revision + 1
        // While `heads` is on its way, Rename on this phone writes the revision its answer gave.
        server.onRequest = { path -> if (path == "/v1/heads") store.update { it.copy(revision = newer) } }
        run()
        assertEquals(newer, store.now().revision)
        assertFalse("no put-back", store.now().putBack)
    }

    @Test
    fun aPokeOfAnAppThatCannotBeCalledBecomesWorkAndMakesNoJobRunAgain() {
        joined()
        run()
        // Tasks poked, and was then uninstalled, or cannot be called while it is updated.
        store.update { state -> state.withApp("tasks") { it.copy(poked = true) } }
        assertEquals(RunEnd.WORKED, run())
        assertFalse("the job does not run again for it", runsAgain(RunEnd.WORKED, store.now()))
        assertTrue("it is served once it can be called", store.now().app("tasks").work)
    }

    @Test
    fun theDaysLimitStopsEveryRequestUntilMidnightUtc() {
        joined()
        run()
        server.refuseNext("/v1/heads", 0x07, 0x02)
        assertEquals(RunEnd.ENDED, run())
        assertEquals(DayWait.EVERYTHING, store.now().dayWait)
        assertEquals(SyncProblem.DAY_LIMIT, problemOf(store.now(), clock.nowMillis))
        server.requests.clear()
        assertEquals(RunEnd.WAITING, run(asked = true))
        assertEquals("Sync now skips no wait for 00:00 UTC", emptyList<String>(), server.paths())
        clock.nowMillis = SyncRun.nextUtcMidnight(clock.nowMillis)
        assertEquals(RunEnd.WORKED, run())
        assertNull(store.now().dayWait)
    }

    @Test
    fun cloudflaresLimitOfRequestsWaitsTooButOnlyBatchesOfAComparisonWaitAfter0701() {
        joined()
        run()
        server.answerNext("/v1/heads", HttpResult.Answer(SyncServer.DAY_REQUESTS_STATUS, ByteArray(0)))
        run()
        assertEquals(DayWait.EVERYTHING, store.now().dayWait)

        clock.nowMillis = SyncRun.nextUtcMidnight(clock.nowMillis) + 1_000
        water.comparison = ComparisonState.SENDING
        water.comparisonToSend += id(4) to blob(server.keyId, 4)
        water.toSend += id(5) to blob(server.keyId, 5)
        // The ordinary batch is stored; the comparison's batch is answered 07 01.
        server.answerNext("/v1/changes", null)
        server.refuseNext("/v1/changes", 0x07, 0x01)
        assertEquals(RunEnd.WORKED, run())
        assertEquals("the ordinary batch went", 0, water.toSend.size)
        assertEquals(1, water.comparisonToSend.size)
        assertEquals(DayWait.COMPARISONS, store.now().dayWait)
        assertNull("only comparisons wait: no problem", problemOf(store.now(), clock.nowMillis))

        water.toSend += id(6) to blob(server.keyId, 6)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertEquals("ordinary batches still go", 0, water.toSend.size)
        assertEquals("the comparison waits for 00:00 UTC", 1, water.comparisonToSend.size)
    }

    @Test
    fun answersThatStopSyncStopItAndCancelTheWorks() {
        joined()
        server.refuseNext("/v1/heads", 0x02)
        assertEquals(RunEnd.ENDED, run())
        assertEquals(Stage.STOPPED, store.now().stage)
        assertEquals(Stop.NOT_A_DEVICE, store.now().stop)
        assertEquals(1, scheduler.cancels)
        server.requests.clear()
        assertEquals("a stopped phone makes no request", RunEnd.NOT_JOINED, run())
        assertEquals(emptyList<String>(), server.paths())
    }

    @Test
    fun aRemovedPhoneDeletesItsDeviceKey() {
        joined()
        val alias = store.now().deviceAlias!!
        server.refuseNext("/v1/heads", 0x03)
        run()
        assertEquals(Stop.REMOVED, store.now().stop)
        assertNull(keys.sync.crypto.sync.deviceKey(alias))
        assertEquals(NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
        assertEquals(SyncProblem.REMOVED, problemOf(store.now(), clock.nowMillis))
    }

    @Test
    fun aClosedServerAndAVersionStopSync() {
        joined()
        server.serverState = ServerState.CLOSED
        run()
        assertEquals(Stop.CLOSED, store.now().stop)

        store.update { joinedState(keys, server, clock).copy(infoAt = null) }
        server.serverState = ServerState.IN_USE
        server.lowest = 2
        server.highest = 2
        run()
        assertEquals(Stop.UPDATE_SYNC, store.now().stop)

        store.update { joinedState(keys, server, clock) }
        server.refuseNext("/v1/heads", 0x01, 0x00, 0x00)
        run()
        assertEquals(Stop.UPDATE_SERVER, store.now().stop)
    }

    @Test
    fun aRequestThatDoesNotCheckIsSentOnceMoreThenIsAFaultThatAPassingRequestClears() {
        joined()
        run()
        server.refuseNext("/v1/heads", 0x04)
        server.requests.clear()
        assertEquals("sent again once, and passed", RunEnd.WORKED, run())
        assertEquals(listOf("/v1/heads", "/v1/heads"), server.paths())

        server.refuseNext("/v1/heads", 0x04)
        server.refuseNext("/v1/heads", 0x04)
        run()
        assertTrue(store.now().fault)
        assertEquals(SyncProblem.FAULT, problemOf(store.now(), clock.nowMillis))
        assertEquals("a fault is not a failed run", 0, store.now().failedRuns)
        run()
        assertFalse(store.now().fault)
    }

    @Test
    fun theClockOfA05IsShownUntilARequestPasses() {
        joined()
        run()
        server.refuseNext("/v1/heads", 0x05, 0, 0, 0, 0, 0, 0, 0, 0)
        run()
        assertEquals(-clock.nowMillis, store.now().clockOff)
        assertEquals(SyncProblem.CLOCK, problemOf(store.now(), clock.nowMillis))
        run()
        assertNull(store.now().clockOff)
    }

    @Test
    fun threeFailedRunsWaitFourHoursButSyncNowGoes() {
        joined()
        run()
        server.unreachable = true
        repeat(3) { assertEquals(RunEnd.ENDED, run()) }
        assertEquals(3, store.now().failedRuns)
        assertEquals(SyncProblem.CANNOT_REACH, problemOf(store.now(), clock.nowMillis))
        server.requests.clear()
        assertEquals(RunEnd.WAITING, run())
        assertEquals(emptyList<String>(), server.paths())
        server.unreachable = false
        assertEquals(RunEnd.WORKED, run(asked = true))
        assertEquals(0, store.now().failedRuns)
        assertNull(store.now().retryAt)
    }

    @Test
    fun threeRunsWhoseCertificateIsRefusedForItsDatesNameThem() {
        joined()
        run()
        repeat(3) {
            assertNull("fewer than three failed runs show nothing", problemOf(store.now(), clock.nowMillis))
            server.answerNext("/v1/heads", HttpResult.CertificateDates)
            assertEquals(RunEnd.ENDED, run())
        }
        assertEquals(SyncProblem.CERTIFICATE_DATES, problemOf(store.now(), clock.nowMillis))
        assertEquals("the same 4-hour wait as for any server that is not reached", clock.nowMillis + SyncRun.RETRY_WAIT_MILLIS, store.now().retryAt)
        assertEquals(RunEnd.WAITING, run())
        // Try again, with the clock still wrong, then with no network: the line says what the last run met.
        server.answerNext("/v1/heads", HttpResult.CertificateDates)
        assertEquals(RunEnd.ENDED, run(asked = true))
        assertEquals(SyncProblem.CERTIFICATE_DATES, problemOf(store.now(), clock.nowMillis))
        server.answerNext("/v1/heads", HttpResult.NoAnswer)
        assertEquals(RunEnd.ENDED, run(asked = true))
        assertEquals(SyncProblem.CANNOT_REACH, problemOf(store.now(), clock.nowMillis))
        server.answerNext("/v1/heads", HttpResult.Untrusted)
        assertEquals(RunEnd.ENDED, run(asked = true))
        assertEquals("a certificate refused for another reason", SyncProblem.CANNOT_REACH, problemOf(store.now(), clock.nowMillis))
        server.answerNext("/v1/heads", HttpResult.CertificateDates)
        assertEquals(RunEnd.ENDED, run(asked = true))
        assertEquals(RunEnd.WORKED, run(asked = true))
        assertNull(problemOf(store.now(), clock.nowMillis))
        assertFalse(store.now().certificateDates)
    }

    @Test
    fun onceTheClockIsSetRightTheNextRunGoesWithoutTheFourHourWait() {
        joined()
        run()
        val right = clock.nowMillis
        for (wrong in listOf(right - 365 * SyncRun.DAY_MILLIS, right + 365 * SyncRun.DAY_MILLIS)) {
            clock.nowMillis = wrong
            repeat(3) {
                // On another day than the last `info`, a run asks it first.
                server.answerNext("/v1/info", HttpResult.CertificateDates)
                assertEquals(RunEnd.ENDED, run())
            }
            assertEquals(SyncProblem.CERTIFICATE_DATES, problemOf(store.now(), clock.nowMillis))
            clock.nowMillis = right
            assertEquals(RunEnd.WORKED, run())
            assertNull(problemOf(store.now(), clock.nowMillis))
        }
    }

    @Test
    fun aRunThatAndroidStopsAfterItsRequestsPassedEndsTheWaitOfFailedRuns() {
        joined()
        run()
        server.unreachable = true
        repeat(3) { run() }
        assertNotNull(store.now().retryAt)
        server.unreachable = false
        storeOnServer("water", 1)
        var stopped = false
        water.onStatus = { stopped = true }
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = true) { stopped } })
        assertEquals("heads passed", 0, store.now().failedRuns)
        assertNull(store.now().retryAt)
        assertNull("no line says the server cannot be reached", problemOf(store.now(), clock.nowMillis))
    }

    @Test
    fun aRunThatFailsAfterARequestPassedStillCountsAsAFailedRun() {
        joined()
        run()
        // Each run is the first of a new day, so `info` passes; then `heads` gets no answer.
        repeat(3) {
            clock.advanceBy(SyncRun.DAY_MILLIS)
            server.answerNext("/v1/heads", HttpResult.NoAnswer)
            assertEquals(RunEnd.ENDED, run())
        }
        assertEquals(3, store.now().failedRuns)
        assertNotNull("the 4-hour wait starts", store.now().retryAt)
        assertEquals(SyncProblem.CANNOT_REACH, problemOf(store.now(), clock.nowMillis))
    }

    @Test
    fun aRunGoesAgainOnceTheFourHourWaitIsOver() {
        joined()
        run()
        server.unreachable = true
        repeat(3) { run() }
        assertEquals(clock.nowMillis + SyncRun.RETRY_WAIT_MILLIS, store.now().retryAt)
        server.unreachable = false
        clock.advanceBy(SyncRun.RETRY_WAIT_MILLIS)
        server.requests.clear()
        assertEquals(RunEnd.WORKED, run())
        assertTrue(server.paths().contains("/v1/heads"))
        assertEquals(0, store.now().failedRuns)
    }

    @Test
    fun aRunWithNoLimitsReadsInfoFirst() {
        joined()
        store.update { it.copy(limits = null) }
        server.requests.clear()
        run()
        assertEquals("/v1/info", server.paths().first())
        assertNotNull(store.now().limits)
    }

    @Test
    fun infoWhoseClockIsOffKeepsTheClockLine() {
        joined()
        store.update { it.copy(clockOff = 7 * 60_000L) }
        server.clockOffset = 7 * 60_000L
        clock.advanceBy(SyncRun.DAY_MILLIS)
        server.answerNext("/v1/heads", HttpResult.NoAnswer)
        assertEquals(RunEnd.ENDED, run())
        assertTrue("info was read", server.paths().contains("/v1/info"))
        assertEquals("info is not signed: its clock alone does not end the line", 7 * 60_000L, store.now().clockOff)
    }

    @Test
    fun aLackOfCpuTimeHalvesTheRequestAndADayLaterAHalvingIsUndone() {
        joined()
        run()
        storeOnServer("water", 1)
        server.answerNext("/v1/changes", HttpResult.Answer(SyncServer.CPU_TIME_STATUS, ByteArray(0)))
        server.requests.clear()
        run()
        assertEquals(1, store.now().halved)
        val fetches = server.requests.filter { it.url.contains("/v1/changes") }.map { it.url.substringAfter("most=") }
        assertEquals(listOf("100", "50"), fetches)
        clock.advanceBy(SyncRun.DAY_MILLIS)
        run()
        assertEquals(0, store.now().halved)
    }

    @Test
    fun anotherEpochIsTakenAndTheAppIsServedAgainWithIt() {
        joined()
        run()
        storeOnServer("water", 1)
        server.epoch = syncId(7)
        run()
        assertEquals(syncId(7), store.now().epoch)
        assertEquals(syncId(7), water.epoch)
        assertEquals(1, water.taken.size)
    }

    @Test
    fun tooMuchInOneRequestReadsInfoAgain() {
        joined()
        run()
        storeOnServer("water", 1)
        server.refuseNext("/v1/changes", 0x0c)
        server.limits = Triple(10L, 65_536L, 16L)
        server.requests.clear()
        run()
        assertEquals(Limits(10, 65_536, 16), store.now().limits)
        assertEquals("/v1/info", server.paths()[2])
    }

    @Test
    fun aLowerRevisionOrARemovedDeviceInAgainIsAPutBackAndTheDeviceIsRemovedAgain() {
        joined()
        server.revision = 5
        val lost = FakeDevice(syncId(9), ByteArray(65) { 4 }, removed = true, addedAt = 1, sealedName = ByteArray(60))
        server.devices += lost
        run()
        assertEquals(setOf(syncId(9).hex), store.now().removed)
        assertFalse(store.now().putBack)

        // The database is put back: the device is in again, and the revision is lower.
        lost.removed = false
        server.revision = 3
        run()
        assertTrue(store.now().putBack)
        assertTrue("removed again", lost.removed)
        assertEquals(SyncProblem.PUT_BACK, problemOf(store.now(), clock.nowMillis))
    }

    @Test
    fun anAppThatCannotBeCalledInTheFirstRunOfADayIsServedOnceItCanBe() {
        joined()
        run()
        clock.advanceBy(SyncRun.DAY_MILLIS)
        // Water is installed but fails the comparison of certificates, as while one of two apps is updated.
        couriers.apps.remove(water)
        couriers.signedOtherwise = listOf(water.app)
        run()
        assertTrue("the day's check is done", SyncRun.sameUtcDay(store.now().statusAt, clock.nowMillis))

        couriers.apps.add(water)
        couriers.signedOtherwise = emptyList()
        water.calls.clear()
        run()
        assertTrue("Water gets the day's check once it can be called", "status" in water.calls)
    }

    @Test
    fun anAppWhoseNameIsTooLongForAnAppNameIsLeftOut() {
        joined()
        run()
        clock.advanceBy(SyncRun.DAY_MILLIS)
        // Any app may name its package app.shkriuss. and 33 letters, and fail the comparison of certificates.
        val long = "a".repeat(33)
        couriers.signedOtherwise = listOf(CourierApp("app.shkriuss.$long", "Long", AppName.of(long)))
        water.calls.clear()
        run()
        assertFalse("the long name is not kept", long in store.now().apps)
        assertTrue("Water still gets the day's check", "status" in water.calls)
        assertTrue("the day's check is done", SyncRun.sameUtcDay(store.now().statusAt, clock.nowMillis))
    }

    @Test
    fun aTimeLaterThanNowCountsAsLongAgo() {
        val now = clock.nowMillis
        assertTrue(SyncRun.sameUtcDay(now, now))
        assertFalse("a clock set back", SyncRun.sameUtcDay(now + 1, now))
        assertFalse(SyncRun.sameUtcDay(null, now))
        assertFalse(SyncRun.sameUtcDay(now - SyncRun.DAY_MILLIS, now))
    }

    @Test
    fun waitsTooFarAheadAreOverAndAHalvingMadeInTheFutureIsUndone() {
        val now = clock.nowMillis
        val waiting = SyncState(
            dayWait = DayWait.EVERYTHING,
            dayWaitUntil = SyncRun.nextUtcMidnight(now),
            retryAt = now + SyncRun.RETRY_WAIT_MILLIS,
            halved = 2,
            halvedAt = now,
        )
        assertEquals("waits within their length stay", waiting, waiting.withWaitsOver(now))

        val ahead = waiting.copy(
            dayWaitUntil = now + SyncRun.DAY_MILLIS + 1,
            retryAt = now + SyncRun.RETRY_WAIT_MILLIS + 1,
            halvedAt = now + 1,
        ).withWaitsOver(now)
        assertNull(ahead.dayWait)
        assertNull(ahead.dayWaitUntil)
        assertNull(ahead.retryAt)
        assertEquals(1, ahead.halved)
        assertEquals(now, ahead.halvedAt)
    }

    @Test
    fun thePutBackLineWaitsForAListReadAfterThePutBackWasFound() {
        joined()
        server.revision = 5
        run()
        val earlier = store.now().devicesAt
        assertNotNull(earlier)
        val sync = keys.sync.crypto.sync
        val devices = SyncDevices(store, SyncServer(server, sync, clock), sync, scheduler, ProblemWriter(store, sync, scheduler, clock), clock)

        // The put-back is found, and the list that `heads` asks for gets no answer.
        server.revision = 3
        server.answerNext("/v1/devices", HttpResult.NoAnswer)
        run()
        assertTrue(store.now().putBack)
        devices.putBackSeen(earlier)
        assertTrue("only a list read before the put-back was found", store.now().putBack)

        val read = (devices.list("?") as DeviceAnswer.Done).value
        devices.putBackSeen(read.readAt)
        assertFalse(store.now().putBack)
    }

    @Test
    fun aListThatDevicesReadBeforeALaterPutBackDoesNotClearIt() {
        joined()
        server.revision = 5
        run()
        val sync = keys.sync.crypto.sync
        val devices = SyncDevices(store, SyncServer(server, sync, clock), sync, scheduler, ProblemWriter(store, sync, scheduler, clock), clock)
        val read = (devices.list("?") as DeviceAnswer.Done).value

        // Before Devices shows that list, a run finds a put-back and reads the list itself.
        clock.advanceBy(1_000)
        server.revision = 3
        run()
        assertTrue(store.now().putBack)
        assertNotNull(store.now().devicesAt)
        devices.putBackSeen(read.readAt)
        assertTrue("Devices showed no list read after it", store.now().putBack)
    }

    @Test
    fun lostKeysStopSync() {
        joined()
        keys.sync.crypto.sync.deleteNameKey()
        run()
        assertEquals(Stop.KEYS_GONE, store.now().stop)

        store.update { joinedState(keys, server, clock).copy(deviceId = syncId(3)) }
        run()
        assertEquals("a device key that does not give deviceId", Stop.KEYS_GONE, store.now().stop)
    }

    @Test
    fun anAppThatGivesNoAnswerIsLeftAndTheOthersAreServed() {
        joined()
        water.answers = false
        notes.toSend += id(2) to blob(server.keyId, 2)
        assertEquals(RunEnd.WORKED, run())
        assertEquals(1L, server.heads["notes"])
        assertNull(store.now().app("water").goodAt)
    }

    @Test
    fun anAppWithSyncOffIsRecordedAndSendsNothing() {
        joined()
        water.on = false
        water.toSend += id(2) to blob(server.keyId, 2)
        run()
        assertFalse(store.now().app("water").on)
        assertNull(server.heads["water"])
    }

    @Test
    fun aStreamIsSentInChunksTheServerLacksAfterItsHashIsChecked() {
        joined()
        run()
        val bytes = ByteArray(SyncRun.CHUNK_BYTES + 100) { (it % 251).toByte() }
        val fileId = id(0x31)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), bytes.size.toLong(), 0, 0))
        val damaged = id(0x32)
        water.stored[hex(damaged)] = byteArrayOf(1, 2, 3)
        water.streams += ListedStream(StreamWork.SEND, uuid(damaged), sha256(byteArrayOf(9)), 3, 0, 0)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(2, server.chunks.keys.count { it.startsWith("water/${hex(fileId)}") })
        assertEquals(setOf(hex(damaged) to false, hex(fileId) to true), water.sent.toSet())
    }

    @Test
    fun aStreamIsFetchedAndFinishedButNotOnAMeteredNetwork() {
        joined()
        run()
        val bytes = ByteArray(5_000) { (it % 7).toByte() }
        val fileId = id(0x41)
        val hash = sha256(bytes)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/0"] = bytes
        water.streams = listOf(ListedStream(StreamWork.FETCH, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        metered = true
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals("files wait for Wi-Fi", emptyList<String>(), water.finished)

        metered = false
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(listOf(hex(fileId)), water.finished)
        assertTrue(bytes.contentEquals(water.written.getValue(hex(fileId)).toByteArray()))
    }

    @Test
    fun aStreamWhoseBytesAreAllOnThePhoneIsFinishedOnAMeteredNetwork() {
        joined()
        run()
        val bytes = ByteArray(5_000) { (it % 7).toByte() }
        val fileId = id(0x42)
        // A run wrote the last chunk and was stopped before finishStream.
        water.streams = listOf(ListedStream(StreamWork.FETCH, uuid(fileId), sha256(bytes), bytes.size.toLong(), bytes.size.toLong(), 0))
        metered = true
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertEquals(listOf(hex(fileId)), water.finished)
        assertFalse("nothing is fetched", "/v1/files/fetch" in server.paths())
    }

    @Test
    fun filesOnMobileDataMoveOnAMeteredNetwork() {
        joined()
        run()
        val bytes = ByteArray(10) { 1 }
        val fileId = id(0x51)
        val hash = sha256(bytes)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/0"] = bytes
        water.streams = listOf(ListedStream(StreamWork.FETCH, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        metered = true
        store.update { state -> state.copy(filesOnMobile = true).withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(listOf(hex(fileId)), water.finished)
    }

    @Test
    fun noChunkIsSentOnMobileDataWithTheSettingOffAlsoForSyncNow() {
        joined()
        run()
        val bytes = ByteArray(10) { 5 }
        val fileId = id(0x52)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), bytes.size.toLong(), 0, 0))
        metered = true
        server.requests.clear()
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run(asked = true)
        assertFalse("/v1/files/send" in server.paths())
        assertEquals(emptyList<Pair<String, Boolean>>(), water.sent)
    }

    @Test
    fun aNetworkThatTurnsMeteredDuringAFetchStopsTheChunksAndTheRunGoesOn() {
        joined()
        run()
        val bytes = ByteArray(SyncRun.CHUNK_BYTES + 100) { (it % 13).toByte() }
        val fileId = id(0x53)
        val hash = sha256(bytes)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/0"] = bytes.copyOf(SyncRun.CHUNK_BYTES)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/1"] = bytes.copyOfRange(SyncRun.CHUNK_BYTES, bytes.size)
        water.streams = listOf(ListedStream(StreamWork.FETCH, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        server.onRequest = { path -> if (path == "/v1/files/fetch") metered = true }
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        assertEquals(RunEnd.WORKED, run())
        assertEquals("one chunk request", 1, server.paths().count { it == "/v1/files/fetch" })
        assertEquals(emptyList<String>(), water.finished)
        assertEquals(SyncRun.CHUNK_BYTES, water.written.getValue(hex(fileId)).size())
    }

    @Test
    fun theFetchCountMovesOnceTheChunksOfARequestAreWritten() {
        joined()
        run()
        val bytes = ByteArray(5_000) { (it % 7).toByte() }
        val fileId = id(0x54)
        val hash = sha256(bytes)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/0"] = bytes
        water.streams = listOf(ListedStream(StreamWork.FETCH, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        val seen = mutableListOf<RunProgress?>()
        server.onRequest = { path -> if (path == "/v1/files/fetch") seen += run.now.value }
        water.onFinish = { seen += run.now.value }
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(
            listOf(RunProgress("water", RunStep.FETCHING_FILES, 0, 5_000), RunProgress("water", RunStep.FETCHING_FILES, 5_000, 5_000)),
            seen,
        )
    }

    @Test
    fun theSendCountMovesAfterEachChunkRequest() {
        joined()
        run()
        val bytes = ByteArray(SyncRun.CHUNK_BYTES + 100) { (it % 251).toByte() }
        val fileId = id(0x55)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), bytes.size.toLong(), 0, 0))
        val seen = mutableListOf<RunProgress?>()
        server.onRequest = { path -> if (path == "/v1/files/send") seen += run.now.value }
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        val total = bytes.size.toLong()
        assertEquals(
            listOf(RunProgress("water", RunStep.SENDING_FILES, 0, total), RunProgress("water", RunStep.SENDING_FILES, SyncRun.CHUNK_BYTES.toLong(), total)),
            seen,
        )
    }

    @Test
    fun aDeletedFilesChunksAreDeletedAndTheAppIsTold() {
        joined()
        run()
        val fileId = id(0x61)
        water.streams = listOf(ListedStream(StreamWork.DELETE, uuid(fileId), ByteArray(32), 0, 0, 12))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        metered = true
        run()
        assertEquals("a deletion moves no chunk, so it goes on any network", listOf(hex(fileId)), water.deleted)
    }

    @Test
    fun aComparisonsBatchesGoAfterTheOrdinaryOnes() {
        joined()
        run()
        water.comparison = ComparisonState.SENDING
        water.comparisonToSend += id(7) to blob(server.keyId, 7)
        water.toSend += id(8) to blob(server.keyId, 8)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        val order = server.records.getValue("water").sortedBy { it.number }.map { it.id[0].toInt() }
        assertEquals(listOf(8, 7), order)
    }

    @Test
    fun aRefusedPageEndsTheAppForThisRunAndItsCursorStays() {
        joined()
        run()
        storeOnServer("water", 1)
        water.dropPages = true
        run()
        assertEquals(0, water.cursor)
        assertEquals("the head is not remembered, so the next run fetches again", 0, store.now().app("water").head)
    }

    private fun uuid(bytes: ByteArray): String {
        val text = hex(bytes)
        return "${text.substring(0, 8)}-${text.substring(8, 12)}-${text.substring(12, 16)}-${text.substring(16, 20)}-${text.substring(20)}"
    }

    @Test
    fun afterAResult05TheAppGetsNoFurtherBatchInThisRun() {
        joined()
        run()
        water.comparison = ComparisonState.SENDING
        water.toSend += id(1) to blob(server.keyId, 1)
        water.comparisonToSend += id(2) to blob(server.keyId, 2)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        // Its file's chunks are being deleted: not stored, for now.
        server.answerNext("/v1/changes", HttpResult.Answer(200, Bytes().u8(0).bytes(server.epoch.toBytes()).i64(0).i64(0).i32(1).u8(5).done()))
        server.requests.clear()
        run()
        assertEquals("one batch only", 1, server.requests.count { it.url.contains("/v1/changes") })
        assertEquals(1, water.toSend.size)
        assertEquals(1, water.comparisonToSend.size)
    }

    @Test
    fun aPageThatSaysMoreWaitAndMovesNothingIsAFault() {
        joined()
        run()
        storeOnServer("water", 1)
        server.answerNext("/v1/changes", HttpResult.Answer(200, Bytes().u8(0).bytes(server.epoch.toBytes()).i64(0).i64(0).u8(1).i32(0).done()))
        assertEquals(RunEnd.ENDED, run())
        assertTrue(store.now().fault)
    }

    @Test
    fun aLackOfCpuTimeOnAFileRequestHalvesOnceAndTheFilesWaitForTheNextRun() {
        joined()
        run()
        water.hasTwoFilesToSend()
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.answerNext("/v1/files/send", HttpResult.Answer(SyncServer.CPU_TIME_STATUS, ByteArray(0)))
        server.requests.clear()
        assertEquals(RunEnd.WORKED, run())
        assertEquals("the same request is not made again", 1, server.paths().count { it == "/v1/files/send" })
        assertEquals(1, store.now().halved)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(listOf(hex(id(0x71)) to true, hex(id(0x72)) to true), water.sent)
    }

    @Test
    fun aStreamWhoseChunksAreAllOnTheServerIsSentOnAMeteredNetworkWithNoChunkMoved() {
        joined()
        run()
        val bytes = ByteArray(10) { 4 }
        val fileId = id(0x72)
        val hash = sha256(bytes)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/0"] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), hash, 10, 0, 0))
        metered = true
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertEquals(listOf(hex(fileId) to true), water.sent)
        assertFalse("/v1/files/send" in server.paths())
    }

    @Test
    fun onlyTheChunksTheServerLacksAreSent() {
        joined()
        run()
        val bytes = ByteArray(SyncRun.CHUNK_BYTES + 5) { (it % 13).toByte() }
        val fileId = id(0x73)
        val hash = sha256(bytes)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/0"] = bytes.copyOf(SyncRun.CHUNK_BYTES)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        val sends = server.requests.filter { it.url.contains("/v1/files/send") }
        assertEquals(1, sends.size)
        assertEquals("one chunk, the second", 1, java.nio.ByteBuffer.wrap(sends.single().body!!).short.toInt())
        assertEquals(1, java.nio.ByteBuffer.wrap(sends.single().body!!, 2 + 16 + 32, 4).int)
        assertEquals(listOf(hex(fileId) to true), water.sent)
    }

    @Test
    fun whatARunWritesAfterTheUserLeftDoesNotOverwriteTheLeave() {
        joined()
        run()
        water.toSend += id(1) to blob(server.keyId, 1)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        // Leave, while the run serves Water: stage 0 and the server's values gone, then the keys.
        water.onStatus = { forgetServer(store, keys.sync.crypto.sync, scheduler) }
        run()
        assertEquals(SyncState(), store.now())
        assertNull("no problem from the run", problemOf(store.now(), clock.nowMillis))
    }

    @Test
    fun aRunStopsBeforeItsNextRequestWhenAndroidStoppedItsJob() {
        joined()
        run()
        storeOnServer("water", 1)
        var stopped = false
        water.onStatus = { stopped = true }
        server.requests.clear()
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { stopped } })
        assertEquals("heads only", listOf("/v1/heads"), server.paths())
        assertFalse(store.now().fault)
        assertEquals(0, store.now().failedRuns)
    }

    @Test
    fun aFullServerTakesNoChunksUntilSendingIsTriedAgain() {
        joined()
        run()
        val bytes = ByteArray(10) { 6 }
        val fileId = id(0x74)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), 10, 0, 0))
        store.update { state -> state.copy(full = true, fullAt = clock.nowMillis).withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertFalse("/v1/files/send" in server.paths())
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run(asked = true)
        assertEquals(listOf(hex(fileId) to true), water.sent)
    }

    @Test
    fun aResult05KeepsEachAppFromFurtherBatchesAlsoWhenItIsServedAgain() {
        joined()
        run()
        notes.toSend += id(1) to blob(server.keyId, 1)
        water.toSend += id(2) to blob(server.keyId, 2)
        store.update { state -> state.withApp("notes") { it.copy(poked = true) }.withApp("water") { it.copy(poked = true) } }
        val chunksBeingDeleted = HttpResult.Answer(200, Bytes().u8(0).bytes(server.epoch.toBytes()).i64(0).i64(0).i32(1).u8(5).done())
        server.answerNext("/v1/changes", chunksBeingDeleted)
        server.answerNext("/v1/changes", chunksBeingDeleted)
        // Notes pokes again while Water is served: it is served once more in this run, and gets no batch.
        water.onStatus = { store.update { state -> state.withApp("notes") { it.copy(poked = true) } } }
        server.requests.clear()
        notes.calls.clear()
        run()
        assertEquals(2, server.requests.count { it.url.contains("/v1/changes") })
        assertEquals("Notes is served twice", 4, notes.calls.count { it == "status" })
        assertEquals("and asked for one batch", 1, notes.calls.count { it == "export" })
    }

    @Test
    fun anAppWhoseTransferFailedIsServedAtTheNextRun() {
        joined()
        run()
        water.toSend += id(3) to blob(server.keyId, 3)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.answerNext("/v1/changes", HttpResult.NoAnswer)
        assertEquals(RunEnd.ENDED, run())
        assertTrue("its work is kept", store.now().app("water").work)
        assertFalse(store.now().app("water").poked)
        run()
        assertEquals(0, water.toSend.size)
    }

    @Test
    fun anAppWhoseListOfStreamsGivesNoAnswerIsNotRecordedAsServed() {
        joined()
        run()
        val servedAt = store.now().app("water").goodAt
        clock.advanceBy(60_000)
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(id(0x75)), ByteArray(32) { 1 }, 10, 0, 0))
        water.failCalls += "streams"
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals("left for this run", servedAt, store.now().app("water").goodAt)
        assertTrue(store.now().app("water").work)
    }

    @Test
    fun aStreamThatCouldNotBeReadIsNotReportedAsDamaged() {
        joined()
        run()
        val fileId = id(0x76)
        water.stored[hex(fileId)] = ByteArray(10) { 1 }
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(ByteArray(10) { 1 }), 10, 0, 0))
        water.failCalls += "readStream"
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals("nothing said about the stream", emptyList<Pair<String, Boolean>>(), water.sent)
        assertFalse("/v1/files/send" in server.paths())
    }

    @Test
    fun aRunStoppedWhileTheAppExportsSendsNoBatch() {
        joined()
        run()
        water.toSend += id(1) to blob(server.keyId, 1)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        var stopped = false
        water.onExport = { stopped = true }
        server.requests.clear()
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { stopped } })
        assertFalse("/v1/changes" in server.paths())
    }

    @Test
    fun aFileRequestThatRanOutOfCpuTimeStopsTheReadingOfALargeStream() {
        joined()
        run()
        val bytes = ByteArray(3 * SyncRun.CHUNK_BYTES) { (it % 11).toByte() }
        val fileId = id(0x77)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), bytes.size.toLong(), 0, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.answerNext("/v1/files/send", HttpResult.Answer(SyncServer.CPU_TIME_STATUS, ByteArray(0)))
        server.requests.clear()
        run()
        assertEquals(1, server.paths().count { it == "/v1/files/send" })
        // The hash reads the stream once; the chunks are read up to the request that was refused, not to the end.
        assertEquals(bytes.size + 2L * SyncRun.CHUNK_BYTES, water.bytesRead)
    }

    @Test
    fun aStreamThatEndsEarlyIsLeftAndAnAppWithNoStreamIsToldItDoesNotFit() {
        joined()
        run()
        val short = id(0x78)
        water.stored[hex(short)] = ByteArray(5) { 2 }
        val missing = id(0x79)
        water.streams = listOf(
            ListedStream(StreamWork.SEND, uuid(missing), ByteArray(32) { 3 }, 10, 0, 0),
            ListedStream(StreamWork.SEND, uuid(short), sha256(ByteArray(10) { 2 }), 10, 0, 0),
        )
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals("only the stream the app does not have", listOf(hex(missing) to false), water.sent)
    }

    @Test
    fun aNewEpochIsHandedToEveryAppAfterARunThatEndedAtTheListOfDevices() {
        joined()
        run()
        server.epoch = syncId(7)
        server.revision = 1
        server.answerNext("/v1/devices", HttpResult.NoAnswer)
        assertEquals(RunEnd.ENDED, run())
        assertEquals("the epoch waits for the next run", syncId(2), store.now().epoch)
        assertEquals(RunEnd.WORKED, run())
        assertEquals(syncId(7), store.now().epoch)
        assertEquals(syncId(7), water.epoch)
        assertEquals(syncId(7), notes.epoch)
    }

    @Test
    fun aNewEpochIsHandedAtTheNextRunToTheAppsThatARunDidNotReach() {
        joined()
        run()
        storeOnServer("notes", 1)
        server.epoch = syncId(7)
        // Notes comes first. Its fetch gets no answer, and the run ends before Water.
        server.answerNext("/v1/changes", HttpResult.NoAnswer)
        assertEquals(RunEnd.ENDED, run())
        assertEquals(syncId(2), water.epoch)
        assertTrue("Water waits with work", store.now().app("water").work)
        assertEquals(RunEnd.WORKED, run())
        assertEquals(syncId(7), water.epoch)
        assertFalse(store.now().app("water").work)
    }

    @Test
    fun anAppThatPokesEachTimeItIsServedMakesItsJobRunAgain() {
        joined()
        run()
        lateinit var pokeAgain: () -> Unit
        pokeAgain = {
            store.update { state -> state.withApp("water") { it.copy(poked = true) } }
            water.onStatus = pokeAgain
        }
        water.onStatus = pokeAgain
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        water.calls.clear()
        val end = run()
        assertEquals(RunEnd.WORKED, end)
        assertTrue("the poke is left", store.now().app("water").poked)
        assertEquals("three passes", 3, water.calls.count { it == "streams" })
        assertTrue(runsAgain(end, store.now()))
    }

    @Test
    fun aRunWithNoPokeLeftOrThatEndedEarlyDoesNotRunAgain() {
        joined()
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        val end = run()
        assertEquals(RunEnd.WORKED, end)
        assertFalse(runsAgain(end, store.now()))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        assertFalse("a run that ended early waits for the next job", runsAgain(RunEnd.ENDED, store.now()))
    }

    @Test
    fun aStreamThatEndsEarlyOnItsSecondReadWaitsForTheNextRunAndTheOthersGo() {
        joined()
        run()
        val cut = id(0x7a)
        val good = id(0x7b)
        listOf(cut, good).forEach { water.stored[hex(it)] = ByteArray(10) { 4 } }
        water.streams = listOf(cut, good).map { ListedStream(StreamWork.SEND, uuid(it), sha256(ByteArray(10) { 4 }), 10, 0, 0) }
        // The first read checks the hash; the second, for the chunks, ends early.
        water.cutRead = 2
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals("nothing said about the stream that ended early", listOf(hex(good) to true), water.sent)
        assertTrue(store.now().app("water").work)
        run()
        assertTrue("the next run sends it", (hex(cut) to true) in water.sent)
    }

    @Test
    fun aStreamThatTheAppNoLongerHasAtItsSecondReadHoldsUpNoOtherFile() {
        joined()
        run()
        val gone = id(0x7c)
        val good = id(0x7d)
        listOf(gone, good).forEach { water.stored[hex(it)] = ByteArray(10) { 4 } }
        water.streams = listOf(gone, good).map { ListedStream(StreamWork.SEND, uuid(it), sha256(ByteArray(10) { 4 }), 10, 0, 0) }
        // The user deletes the file between the check and the read for its chunks.
        water.goneRead = 2
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(listOf(hex(good) to true), water.sent)
    }

    @Test
    fun anAppThatGivesNoAnswerAtTheSecondReadOfAStreamIsLeft() {
        joined()
        run()
        val fileId = id(0x7e)
        water.stored[hex(fileId)] = ByteArray(10) { 4 }
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(ByteArray(10) { 4 }), 10, 0, 0))
        water.unansweredRead = 2
        val goodAt = store.now().app("water").goodAt
        clock.advanceBy(60_000)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        water.calls.clear()
        run()
        assertEquals("nothing said about the stream", emptyList<Pair<String, Boolean>>(), water.sent)
        assertEquals("not recorded as served", goodAt, store.now().app("water").goodAt)
        assertEquals("no status after the streams", 1, water.calls.count { it == "status" })
        assertTrue(store.now().app("water").work)
    }

    @Test
    fun aStreamWhosePipeFailsWhileItIsFetchedLeavesTheApp() {
        joined()
        run()
        val bytes = ByteArray(5_000) { (it % 7).toByte() }
        val fileId = id(0x42)
        val hash = sha256(bytes)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/0"] = bytes
        water.streams = listOf(ListedStream(StreamWork.FETCH, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        water.failWrites = true
        val goodAt = store.now().app("water").goodAt
        clock.advanceBy(60_000)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        water.calls.clear()
        run()
        assertEquals(emptyList<String>(), water.finished)
        assertEquals("not recorded as served", goodAt, store.now().app("water").goodAt)
        assertEquals("no status after the streams", 1, water.calls.count { it == "status" })
    }

    @Test
    fun infoThatPassesClearsAFaultAlsoWhenHeadsThenFails() {
        joined()
        store.update { it.copy(fault = true, clockOff = 7 * 60_000L) }
        clock.advanceBy(SyncRun.DAY_MILLIS)
        server.answerNext("/v1/heads", HttpResult.NoAnswer)
        assertEquals(RunEnd.ENDED, run())
        assertTrue("info was read", server.paths().contains("/v1/info"))
        assertFalse(store.now().fault)
        assertNull(store.now().clockOff)
    }

    @Test
    fun anAppWhoseImportAnswersAnotherCursorIsNotRecordedAsServed() {
        joined()
        run()
        storeOnServer("water", 1, 2, 3)
        water.cursorBehind = true
        run()
        assertEquals("its head is not taken", 0, store.now().app("water").head)
        water.cursorBehind = false
        water.cursor = 0
        run()
        assertEquals(3, store.now().app("water").head)
    }

    @Test
    fun moreChunksOnTheServerThanAStreamHasIsAFault() {
        joined()
        run()
        val bytes = ByteArray(10) { 5 }
        val fileId = id(0x43)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), 10, 0, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.answerNext("/v1/files/have", HttpResult.Answer(200, Bytes().u8(0).i32(2).done()))
        assertEquals(RunEnd.ENDED, run())
        assertTrue(store.now().fault)
        assertEquals("the app is not told the stream is on the server", emptyList<Pair<String, Boolean>>(), water.sent)
    }

    @Test
    fun aRunStoppedWhileFilesAreSentTellsTheAppNothing() {
        joined()
        run()
        val bytes = ByteArray(10) { 6 }
        val fileId = id(0x44)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), 10, 0, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        var stopped = false
        server.onRequest = { path -> if (path == "/v1/files/send") stopped = true }
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { stopped } })
        assertTrue("the chunk went", server.paths().contains("/v1/files/send"))
        assertEquals("no streamSent after the stop", emptyList<Pair<String, Boolean>>(), water.sent)
    }

    @Test
    fun anAppWhoseFirstStatusOfTheDayFailedIsAskedAgainAtTheNextRun() {
        joined()
        water.failCalls += "status"
        run()
        water.failCalls.clear()
        water.calls.clear()
        clock.advanceBy(15 * 60 * 1000L)
        run()
        assertTrue("water is asked again", "status" in water.calls)
        water.calls.clear()
        clock.advanceBy(15 * 60 * 1000L)
        run()
        assertEquals("then the day's check is done", emptyList<String>(), water.calls)
    }

    @Test
    fun aLackOfCpuTimeForHeadsEndsTheRunAndHalvesNothing() {
        joined()
        server.answerNext("/v1/heads", HttpResult.Answer(SyncServer.CPU_TIME_STATUS, ByteArray(0)))
        assertEquals(RunEnd.ENDED, run())
        assertEquals("one heads", 1, server.paths().count { it == "/v1/heads" })
        assertEquals(0, store.now().halved)
    }

    @Test
    fun aBatchOfTheOtherKindLeavesTheAppAndGoesNowhere() {
        joined()
        run()
        water.toSend += id(3) to blob(server.keyId, 3)
        water.otherKind = true
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertTrue("no batch was sent", server.requests.none { it.method == RequestMethod.POST && it.url.contains("/v1/changes") })
        assertEquals(1, water.toSend.size)
    }

    @Test
    fun aFullServerStaysFullUntilARecordIsStored() {
        joined()
        run()
        water.toSend += id(4) to blob(server.keyId, 4)
        store.update { state -> state.copy(full = true, fullAt = clock.nowMillis).withApp("water") { it.copy(poked = true) } }
        val nothingStored = HttpResult.Answer(200, Bytes().u8(0).bytes(server.epoch.toBytes()).i64(0).i64(0).i32(1).u8(5).done())
        server.answerNext("/v1/changes", nothingStored)
        run(asked = true)
        assertTrue("still full", store.now().full)
    }

    @Test
    fun anAppWhoseFirstStatusOfTheDayNamedAnotherVersionIsAskedAgain() {
        joined()
        water.courierVersion = 2
        run()
        water.courierVersion = 1
        water.calls.clear()
        clock.advanceBy(15 * 60 * 1000L)
        run()
        assertTrue("water is asked again", "status" in water.calls)
    }

    @Test
    fun aStreamThatChangedAfterItsCheckSendsNoChunkAndDoesNotFit() {
        joined()
        run()
        val bytes = ByteArray(10) { 8 }
        val fileId = id(0x45)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), 10, 0, 0))
        // The check reads the good bytes; the read that sends gets others.
        water.changedRead = 2
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertFalse("no chunk went", "/v1/files/send" in server.paths())
        assertEquals(listOf(hex(fileId) to false), water.sent)
    }

    @Test
    fun aBatchForAnotherEpochLeavesTheAppAndGoesNowhere() {
        joined()
        run()
        water.toSend += id(6) to blob(server.keyId, 6)
        water.batchEpoch = syncId(9)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertTrue("no batch was sent", server.requests.none { it.method == RequestMethod.POST && it.url.contains("/v1/changes") })
        assertEquals(syncId(2), store.now().epoch)
    }

    @Test
    fun aRunWhoseJoinChangedWhileHeadsWasOnItsWayGivesNoAppTheNewJoin() {
        joined()
        run()
        water.calls.clear()
        notes.calls.clear()
        // While heads is on its way, the user leaves and joins another server. The Leave could not delete this
        // run's key, so its signed requests still pass.
        server.onRequest = { path ->
            if (path == "/v1/heads") {
                server.onRequest = {}
                store.update { joinedState(keys, server, clock).copy(serverId = syncId(8), epoch = syncId(9), statusAt = null, devicesAt = clock.nowMillis) }
            }
        }
        assertEquals(RunEnd.ENDED, run())
        assertEquals("no courier call", emptyList<String>(), water.calls + notes.calls)
    }

    @Test
    fun aStatusOfAnotherEpochLeavesTheApp() {
        joined()
        run()
        water.toSend += id(7) to blob(server.keyId, 7)
        water.statusEpoch = syncId(9)
        val goodAt = store.now().app("water").goodAt
        clock.advanceBy(60_000)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertTrue("no batch was sent", server.requests.none { it.method == RequestMethod.POST && it.url.contains("/v1/changes") })
        assertEquals(goodAt, store.now().app("water").goodAt)
    }

    @Test
    fun aRunStoppedWhileHeadsWasOnItsWayReadsNoListOfDevices() {
        joined()
        run()
        server.revision = 1
        var stopped = false
        server.onRequest = { path -> if (path == "/v1/heads") stopped = true }
        server.requests.clear()
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { stopped } })
        assertFalse("/v1/devices" in server.paths())
    }

    @Test
    fun aFileRequestOutOfCpuTimeHalvesItsItemsAlsoWhenOneRecordIsTheLimit() {
        joined()
        run()
        water.hasTwoFilesToSend()
        store.update { state -> state.copy(limits = Limits(1, 524_288, 256)).withApp("water") { it.copy(poked = true) } }
        server.answerNext("/v1/files/have", HttpResult.Answer(SyncServer.CPU_TIME_STATUS, ByteArray(0)))
        run()
        assertEquals(1, store.now().halved)
        assertEquals(0, store.now().failedRuns)
    }

    @Test
    fun anEighthHalvingTakesAFileRequestOf256ItemsDownToOne() {
        joined()
        run()
        water.hasTwoFilesToSend()
        store.update { state ->
            state.copy(limits = Limits(1, 524_288, 256), halved = 7, halvedAt = clock.nowMillis).withApp("water") { it.copy(poked = true) }
        }
        server.answerNext("/v1/files/have", HttpResult.Answer(SyncServer.CPU_TIME_STATUS, ByteArray(0)))
        run()
        assertEquals(8, store.now().halved)
        assertEquals(0, store.now().failedRuns)
        assertFalse(store.now().fault)
    }

    @Test
    fun aFileRequestThatPassesClearsAFaultEvenWhenALaterOneFails() {
        joined()
        run()
        val first = ByteArray(10) { 1 }
        val second = ByteArray(10) { 2 }
        water.stored[hex(id(0x4b))] = first
        water.stored[hex(id(0x4c))] = second
        water.streams = listOf(
            ListedStream(StreamWork.SEND, uuid(id(0x4b)), sha256(first), 10, 0, 0),
            ListedStream(StreamWork.SEND, uuid(id(0x4c)), sha256(second), 10, 0, 0),
        )
        store.update { state -> state.copy(limits = Limits(1, 524_288, 1)).withApp("water") { it.copy(poked = true) } }
        // A device action, such as Rename, finds a fault while the run goes, after `heads` passed.
        var acted = false
        server.onRequest = { path ->
            if (path == "/v1/files/have" && !acted) {
                acted = true
                store.update { it.copy(fault = true) }
            }
        }
        server.answerNext("/v1/files/have", null)
        server.answerNext("/v1/files/have", HttpResult.NoAnswer)
        run()
        assertEquals(2, server.paths().count { it == "/v1/files/have" })
        assertFalse("the first file request passed after the fault", store.now().fault)
    }

    @Test
    fun anAppThatGivesNoAnswerForAStreamIsLeftBeforeTheChunksOfAnEarlierOneGo() {
        joined()
        run()
        val first = ByteArray(10) { 3 }
        val second = ByteArray(10) { 4 }
        water.stored[hex(id(0x4d))] = first
        water.stored[hex(id(0x4e))] = second
        water.streams = listOf(
            ListedStream(StreamWork.SEND, uuid(id(0x4d)), sha256(first), 10, 0, 0),
            ListedStream(StreamWork.SEND, uuid(id(0x4e)), sha256(second), 10, 0, 0),
        )
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        // The first stream is checked and read into the next request; the check of the second gets no answer.
        water.unansweredRead = 3
        server.requests.clear()
        run()
        assertFalse("/v1/files/send" in server.paths())
        assertTrue("no call after the one that failed", water.sent.isEmpty())
    }

    @Test
    fun aPageOfMoreRecordsThanTheFetchAskedForIsAFault() {
        joined()
        run()
        store.update { it.copy(limits = Limits(2, 524_288, 256)) }
        storeOnServer("water", 1, 2, 3)
        server.ignoresMost = true
        run()
        assertTrue(store.now().fault)
        assertTrue("the page is not imported", water.taken.isEmpty())
    }

    @Test
    fun aPageOfRecordsOverTheByteLimitOfInfoIsAFaultButOneRecordAloneIsTaken() {
        joined()
        run()
        store.update { it.copy(limits = Limits(100, 65_536, 256)) }
        server.records.getOrPut("water") { mutableListOf() } += FakeRecord(id(1), 1, blob(server.keyId, 1, 70_000))
        server.heads["water"] = 1
        run()
        assertFalse(store.now().fault)
        assertEquals(1, water.taken.size)

        server.records.getValue("water") += listOf(FakeRecord(id(2), 2, blob(server.keyId, 2, 40_000)), FakeRecord(id(3), 3, blob(server.keyId, 3, 40_000)))
        server.heads["water"] = 3
        run()
        assertTrue(store.now().fault)
        assertEquals("the page is not imported", 1, water.taken.size)
    }

    @Test
    fun aFileRequestRefusedAsTooMuchHalvesItsItemsWhenOnlyTheRecordLimitFell() {
        joined()
        run()
        water.hasTwoFilesToSend()
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.refuseNext("/v1/files/have", 0x0c)
        server.limits = Triple(10L, 524_288L, 256L)
        run()
        assertEquals(Limits(10, 524_288, 256), store.now().limits)
        assertEquals(1, store.now().halved)
        assertEquals(0, store.now().failedRuns)
    }

    @Test
    fun aFetchRefusedAsTooMuchIsHalvedWhenOnlyTheItemLimitFell() {
        joined()
        run()
        storeOnServer("water", 1)
        server.refuseNext("/v1/changes", 0x0c)
        server.limits = Triple(100L, 524_288L, 16L)
        server.requests.clear()
        run()
        assertEquals(1, store.now().halved)
        val fetches = server.requests.filter { it.url.contains("/v1/changes") }.map { it.url.substringAfter("most=") }
        assertEquals(listOf("100", "50"), fetches)
    }

    @Test
    fun aLastStatusOfAnotherEpochDoesNotRecordTheAppAsServed() {
        joined()
        run()
        water.toSend += id(7) to blob(server.keyId, 7)
        water.onExport = { water.statusEpoch = syncId(9) }
        val goodAt = store.now().app("water").goodAt
        clock.advanceBy(60_000)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertTrue("the batch was sent", server.requests.any { it.method == RequestMethod.POST && it.url.contains("/v1/changes") })
        assertEquals(goodAt, store.now().app("water").goodAt)
        assertTrue("the app is served again", store.now().app("water").work)
    }

    @Test
    fun theCheckOfAStreamReadsAtMostOneBytePastItsListedLength() {
        joined()
        run()
        val bytes = ByteArray(3 * SyncRun.CHUNK_BYTES) { (it % 13).toByte() }
        val fileId = id(0x4a)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes.copyOf(10)), 10, 0, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        run()
        assertEquals(11L, water.bytesRead)
        assertEquals(listOf(hex(fileId) to false), water.sent)
    }

    @Test
    fun aRunStoppedWhileAStreamIsCheckedReadsNoMoreOfIt() {
        joined()
        run()
        val bytes = ByteArray(3 * SyncRun.CHUNK_BYTES) { (it % 7).toByte() }
        val fileId = id(0x4b)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), bytes.size.toLong(), 0, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { water.bytesRead > 0 } })
        assertTrue("the read ended at the stop", water.bytesRead < bytes.size)
        assertFalse("/v1/files/send" in server.paths())
    }

    @Test
    fun aStatusOfAnotherEpochKeepsTheWorkThatSyncKnew() {
        joined()
        run()
        store.update { state -> state.withApp("water") { it.copy(work = true) } }
        water.statusEpoch = syncId(9)
        run()
        assertTrue("the app is served again", store.now().app("water").work)
    }

    @Test
    fun aRunStoppedWhileAStreamIsSkippedToItsFirstMissingChunkReadsNoMoreOfIt() {
        joined()
        run()
        val bytes = ByteArray(3 * SyncRun.CHUNK_BYTES) { (it % 5).toByte() }
        val fileId = id(0x4c)
        val hash = sha256(bytes)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        repeat(2) { number -> server.chunks["water/${hex(fileId)}/${hex(hash)}/$number"] = ByteArray(SyncRun.CHUNK_BYTES) }
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        // The check reads the stream once; the stop comes with the first bytes of the second read.
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { water.bytesRead > bytes.size } })
        assertTrue("the skip ended at the stop", water.bytesRead < bytes.size + 2L * SyncRun.CHUNK_BYTES)
        assertFalse("/v1/files/send" in server.paths())
    }

    @Test
    fun aRunStoppedAfterA0CReadsNoInfo() {
        joined()
        run()
        storeOnServer("water", 1)
        server.refuseNext("/v1/changes", 0x0c)
        var stopped = false
        server.onRequest = { path -> if (path == "/v1/changes") stopped = true }
        server.requests.clear()
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { stopped } })
        assertFalse("/v1/info" in server.paths())
    }

    @Test
    fun aStreamLongerThanItsChunksCanBeNumberedLeavesTheApp() {
        joined()
        run()
        val bytes = ByteArray(10) { 1 }
        val fileId = id(0x4d)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), Long.MAX_VALUE, 0, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertFalse("/v1/files/have" in server.paths())
        assertTrue("nothing is said about the stream", water.sent.isEmpty())
    }

    @Test
    fun aStatusOfAnotherEpochAfterAChangedCursorFetchesNothing() {
        joined()
        run()
        water.toSend += id(7) to blob(server.keyId, 7)
        var once = true
        water.onExport = {
            if (once) {
                // Another device stored the same record first: the batch is answered "changed after the cursor".
                once = false
                server.records.getOrPut("water") { mutableListOf() } += FakeRecord(id(7), 1, blob(server.keyId, 8))
                server.heads["water"] = 1
                water.statusEpoch = syncId(9)
            }
        }
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertTrue("the batch was sent", server.requests.any { it.method == RequestMethod.POST && it.url.contains("/v1/changes") })
        assertFalse("no fetch with that status", server.requests.any { it.method == RequestMethod.GET && it.url.contains("/v1/changes") })
    }

    @Test
    fun aRunStoppedAfterA04SendsTheRequestNoMoreTimes() {
        joined()
        run()
        server.refuseNext("/v1/heads", 0x04)
        var stopped = false
        server.onRequest = { path -> if (path == "/v1/heads") stopped = true }
        server.requests.clear()
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { stopped } })
        assertEquals(1, server.paths().count { it == "/v1/heads" })
    }

    @Test
    fun aFetchedStreamWithAllItsBytesHereIsFinishedWithoutAFetch() {
        joined()
        run()
        val fileId = id(0x4e)
        water.streams = listOf(ListedStream(StreamWork.FETCH, uuid(fileId), sha256(ByteArray(10)), 10, 10, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertFalse("/v1/files/fetch" in server.paths())
        assertEquals(listOf(hex(fileId)), water.finished)
    }

    @Test
    fun aNewKeyIdOfTheServerReachesEveryApp() {
        joined()
        run()
        water.calls.clear()
        server.keyId = KeyId(0x01020304)
        run()
        assertEquals(KeyId(0x01020304), store.now().keyId)
        assertTrue("water was served", "status" in water.calls)
    }

    @Test
    fun aNewKeyIdReachesEveryAppAlsoAfterARunThatEndedAtTheListOfDevices() {
        joined()
        run()
        server.keyId = KeyId(0x01020304)
        server.revision = 3
        server.answerNext("/v1/devices", HttpResult.NoAnswer)
        run()
        water.calls.clear()
        run()
        assertTrue("water was served", "status" in water.calls)
    }

    @Test
    fun aRunStoppedWhileAChunkIsReadReadsNoMoreOfIt() {
        joined()
        run()
        val bytes = ByteArray(3 * SyncRun.CHUNK_BYTES) { (it % 3).toByte() }
        val fileId = id(0x4f)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), bytes.size.toLong(), 0, 0))
        // A pipe that gives at most 1,000 bytes at a time, as a slow app's pipe may.
        water.readLimit = 1_000
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        // The check reads the stream once; the stop comes with the first bytes of the second read.
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { water.bytesRead > bytes.size } })
        assertTrue("the chunk was not read to its end", water.bytesRead < bytes.size + SyncRun.CHUNK_BYTES)
        assertFalse("/v1/files/send" in server.paths())
    }

    @Test
    fun aRunStoppedWhileAChunkIsWrittenWritesNoMoreOfIt() {
        joined()
        run()
        val bytes = ByteArray(SyncRun.CHUNK_BYTES) { (it % 7).toByte() }
        val fileId = id(0x50)
        val hash = sha256(bytes)
        server.chunks["water/${hex(fileId)}/${hex(hash)}/0"] = bytes
        water.streams = listOf(ListedStream(StreamWork.FETCH, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        // The stop comes with the first bytes the app takes.
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { (water.written[hex(fileId)]?.size() ?: 0) > 0 } })
        assertTrue("the chunk was not written to its end", water.written.getValue(hex(fileId)).size() < bytes.size)
        assertTrue("nothing is finished", water.finished.isEmpty())
    }

    @Test
    fun aFullServerAtAFileRequestStopsSendingAndFetchingGoesOn() {
        joined()
        run()
        val sendBytes = ByteArray(10) { 4 }
        val sendId = id(0x51)
        water.stored[hex(sendId)] = sendBytes
        val fetchBytes = ByteArray(10) { 6 }
        val fetchId = id(0x52)
        val fetchHash = sha256(fetchBytes)
        server.chunks["water/${hex(fetchId)}/${hex(fetchHash)}/0"] = fetchBytes
        water.streams = listOf(
            ListedStream(StreamWork.SEND, uuid(sendId), sha256(sendBytes), 10, 0, 0),
            ListedStream(StreamWork.FETCH, uuid(fetchId), fetchHash, 10, 0, 0),
        )
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.refuseNext("/v1/files/send", 0x08)
        assertEquals(RunEnd.WORKED, run())
        assertTrue(store.now().full)
        assertEquals("the fetch went on", listOf(hex(fetchId)), water.finished)
    }

    @Test
    fun aLeaveJustAfterTheRunLookedAtTheStateIsKept() {
        joined()
        run()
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
        val late = SyncRun(store, SyncServer(server, sync, hooked), couriers, sync, { metered }, ProblemWriter(store, sync, scheduler, hooked), hooked)
        // The user leaves right after the run saw the phone joined.
        hook = { forgetServer(store, sync, scheduler) }
        assertEquals(RunEnd.NOT_JOINED, runBlocking { late.run(asked = false) })
        assertEquals(Stage.NOT_JOINED, store.now().stage)
        assertNull(store.now().stop)
    }

    @Test
    fun aNewEpochReachesAnAppThatCouldNotBeCalledWhenItCame() {
        joined()
        run()
        // Notes is being updated: Sync cannot call it in the run that finds the new epoch.
        couriers.apps.remove(notes)
        server.epoch = syncId(7)
        run()
        couriers.apps.add(notes)
        notes.calls.clear()
        run()
        assertTrue("notes is served", "status" in notes.calls)
        assertEquals(syncId(7), notes.epoch)
    }

    @Test
    fun aStatusAfterAChangedCursorThatCannotSyncFetchesNothing() {
        joined()
        run()
        water.toSend += id(7) to blob(server.keyId, 7)
        var once = true
        water.onExport = {
            if (once) {
                once = false
                server.records.getOrPut("water") { mutableListOf() } += FakeRecord(id(7), 1, blob(server.keyId, 8))
                server.heads["water"] = 1
                // The app cannot sync from now on, as when its keys cannot be used.
                water.canSync = false
            }
        }
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertTrue("the batch was sent", server.requests.any { it.method == RequestMethod.POST && it.url.contains("/v1/changes") })
        assertFalse("no fetch with that status", server.requests.any { it.method == RequestMethod.GET && it.url.contains("/v1/changes") })
    }

    @Test
    fun aPokeWhoseStatusDoesNotComeStaysAsWork() {
        joined()
        run()
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        water.failCalls += "status"
        run()
        assertFalse(store.now().app("water").poked)
        assertTrue("the next run serves the app again", store.now().app("water").work)
    }

    @Test
    fun aPokeWhoseRunStopsBeforeItsStatusStaysAsWork() {
        joined()
        run()
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        // Android stops the job as soon as the serve of the app has begun.
        assertEquals(RunEnd.ENDED, runBlocking { run.run(asked = false) { !store.now().app("water").poked } })
        assertTrue("the next run serves the app again", store.now().app("water").work)
    }

    @Test
    fun aStreamThatChangedInAChunkTheServerHasDoesNotFit() {
        joined()
        run()
        val bytes = ByteArray(3 * SyncRun.CHUNK_BYTES) { (it % 9).toByte() }
        val fileId = id(0x53)
        val hash = sha256(bytes)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), hash, bytes.size.toLong(), 0, 0))
        repeat(2) { number -> server.chunks["water/${hex(fileId)}/${hex(hash)}/$number"] = ByteArray(SyncRun.CHUNK_BYTES) }
        // The stored file changes in its first chunk, which the server has, between the check and the read that sends.
        water.changedRead = water.reads + 2
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertFalse("/v1/files/send" in server.paths())
        assertEquals(listOf(hex(fileId) to false), water.sent)
    }

    @Test
    fun aStreamThatGrewAfterItsCheckDoesNotFit() {
        joined()
        run()
        val bytes = ByteArray(10) { 7 }
        val fileId = id(0x54)
        water.stored[hex(fileId)] = bytes
        water.streams = listOf(ListedStream(StreamWork.SEND, uuid(fileId), sha256(bytes), 10, 0, 0))
        // The stored file grows by a byte between the check and the read that sends.
        water.grownRead = water.reads + 2
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        server.requests.clear()
        run()
        assertEquals(listOf(hex(fileId) to false), water.sent)
        assertFalse("none of its chunks go", "/v1/files/send" in server.paths())
    }

    /** Two files to move, each alone in its request. The server takes or gives the first, and never the second. */
    private fun FakeDataApp.hasAFileThatMovesAndOneThatFails(work: StreamWork) {
        store.update { it.copy(limits = Limits(100, 524_288, 1)) }
        val bytes = listOf(ByteArray(10) { 1 }, ByteArray(10) { 2 })
        val files = listOf(id(0x73), id(0x74))
        files.zip(bytes).forEach { (file, content) ->
            if (work == StreamWork.SEND) stored[hex(file)] = content else server.chunks["$name/${hex(file)}/${hex(sha256(content))}/0"] = content
        }
        streams = files.zip(bytes).map { (file, content) -> ListedStream(work, uuid(file), sha256(content), 10, 0, 0) }
        server.outOfCpuTime = { request ->
            val path = if (work == StreamWork.SEND) "/v1/files/send" else "/v1/files/fetch"
            path in request.url && hex(files[1]) in hex(request.body ?: ByteArray(0))
        }
    }

    /** Two small files to send, which go in one request. */
    private fun FakeDataApp.hasTwoFilesToSend() {
        val bytes = ByteArray(10) { 9 }
        streams = listOf(id(0x71), id(0x72)).map { file ->
            stored[hex(file)] = bytes
            ListedStream(StreamWork.SEND, uuid(file), sha256(bytes), 10, 0, 0)
        }
    }

    /** Notes has a large record that no request of its own size passes, then a small one. Water has a small one. */
    private fun aRecordOfNotesTheServerCannotTake() {
        notes.toSend += id(2) to blob(server.keyId, 2, size = 500_000)
        notes.toSend += id(3) to blob(server.keyId, 3)
        water.toSend += id(4) to blob(server.keyId, 4)
    }

    private fun isLargeBatch(request: HttpRequest): Boolean =
        "/v1/changes" in request.url && request.method == RequestMethod.POST && (request.body?.size ?: 0) > 400_000

    @Test
    fun aRecordTheServerCannotTakeLeavesOnlyItsAppAndTheNextAppIsServed() {
        joined()
        aRecordOfNotesTheServerCannotTake()
        server.outOfCpuTime = ::isLargeBatch
        assertEquals(RunEnd.WORKED, run())
        assertTrue("Water comes after Notes, and is served", water.toSend.isEmpty())
        assertNotNull(store.now().app("water").goodAt)
        assertEquals("Notes keeps what it has to send", 2, notes.toSend.size)
        assertNull("and is not recorded as served", store.now().app("notes").goodAt)
        assertTrue(store.now().app("notes").work)
        assertEquals("no failed run", 0, store.now().failedRuns)
        assertFalse(store.now().fault)
    }

    @Test
    fun aRecordTheServerCannotGiveLeavesOnlyItsApp() {
        joined()
        storeOnServer("notes", 1)
        storeOnServer("water", 1)
        server.outOfCpuTime = { "/v1/changes" in it.url && it.method == RequestMethod.GET && "app=notes" in it.url }
        assertEquals(RunEnd.WORKED, run())
        assertEquals(1, water.taken.size)
        assertNull(store.now().app("notes").goodAt)
        assertEquals(0, store.now().failedRuns)
    }

    @Test
    fun aRecordRefusedAsTooMuchAloneLeavesOnlyItsAppAndIsNoFault() {
        joined()
        aRecordOfNotesTheServerCannotTake()
        server.tooMuch = ::isLargeBatch
        assertEquals(RunEnd.WORKED, run())
        assertTrue(water.toSend.isEmpty())
        assertEquals(2, notes.toSend.size)
        assertFalse(store.now().fault)
    }

    @Test
    fun aFileTheServerCannotTakeLeavesOnlyItsApp() {
        joined()
        val bytes = ByteArray(10) { 5 }
        listOf(notes, water).forEach { app ->
            app.stored[hex(id(0x51))] = bytes
            app.streams = listOf(ListedStream(StreamWork.SEND, uuid(id(0x51)), sha256(bytes), 10, 0, 0))
        }
        // One item in a request already: nothing is left to halve.
        store.update { it.copy(limits = Limits(100, 524_288, 1)) }
        server.outOfCpuTime = { "/v1/files/send" in it.url && "app=notes" in it.url }
        assertEquals(RunEnd.WORKED, run())
        assertEquals(listOf(hex(id(0x51)) to true), water.sent)
        assertEquals(emptyList<Pair<String, Boolean>>(), notes.sent)
        assertNull(store.now().app("notes").goodAt)
        assertEquals(0, store.now().failedRuns)
    }

    /** A full part always goes alone, whatever the limit of items. A half of it is no smaller request. */
    @Test
    fun aFilePartThatGoesAloneLeavesItsAppAtOnceAndHalvesNothing() {
        for (refused in listOf(false, true)) {
            joined()
            val bytes = ByteArray(10) { 5 }
            listOf(notes, water).forEach { app ->
                app.stored[hex(id(0x51))] = bytes
                app.streams = listOf(ListedStream(StreamWork.SEND, uuid(id(0x51)), sha256(bytes), 10, 0, 0))
                app.sent.clear()
            }
            if (refused) server.refuseNext("/v1/files/send", 0x0c) else server.answerNext("/v1/files/send", HttpResult.Answer(SyncServer.CPU_TIME_STATUS, ByteArray(0)))
            assertEquals(RunEnd.WORKED, run())
            assertEquals("the app after it still sends its files", listOf(hex(id(0x51)) to true), water.sent)
            assertEquals(emptyList<Pair<String, Boolean>>(), notes.sent)
            assertEquals("its line shows from this run on", 1, store.now().app("notes").failed)
            assertNull(store.now().app("notes").goodAt)
            assertEquals(0, store.now().halved)
        }
    }

    /** At a first sync every record waits in the comparison, which goes after the files. */
    @Test
    fun aFilePartTheServerCannotTakeOrGiveHoldsBackNoRecordOfItsApp() {
        for (work in listOf(StreamWork.SEND, StreamWork.FETCH)) {
            joined()
            notes.hasAFileThatMovesAndOneThatFails(work)
            repeat(3) { notes.comparisonToSend += id(0x20 + it) to blob(server.keyId, 2) }
            // The record of a file goes once its stream is on the server.
            server.onRequest = { path -> if (path == "/v1/files/send" && notes.toSend.isEmpty()) notes.toSend += id(0x1f) to blob(server.keyId, 1) }
            assertEquals(RunEnd.WORKED, run())
            assertEquals("$work: the records do not wait", 0, notes.comparisonToSend.size)
            assertEquals("$work: nor does that of the file that went", 0, notes.toSend.size)
            assertEquals("$work: the app is left all the same", 1, store.now().app("notes").failed)
            assertNull(store.now().app("notes").goodAt)
        }
    }

    /** Parts can also fail by chance. While others go through, the app needs many runs, and 4 hours between them would take days. */
    @Test
    fun aRunThatMovedAPartOfAFileStartsTheCountOfFailedRunsAgain() {
        for (work in listOf(StreamWork.SEND, StreamWork.FETCH)) {
            joined()
            notes.hasAFileThatMovesAndOneThatFails(work)
            store.update { state -> state.withApp("notes") { it.copy(failed = 2) } }
            run()
            assertEquals("$work: a part went through", 1, store.now().app("notes").failed)
            assertNull(store.now().app("notes").retryAt)
            // Now only the one that fails is left.
            notes.streams = notes.streams.drop(1)
            repeat(2) { run() }
            assertEquals("$work: none went through", 3, store.now().app("notes").failed)
            assertNotNull(store.now().app("notes").retryAt)
        }
    }

    @Test
    fun aPartThatOneAppMovedStartsNoCountOfAnotherAppAgain() {
        for (work in listOf(StreamWork.SEND, StreamWork.FETCH)) {
            joined()
            server.requests.clear()
            notes.hasAFileThatMovesAndOneThatFails(work)
            notes.streams = notes.streams.take(1)
            water.hasAFileThatMovesAndOneThatFails(work)
            water.streams = water.streams.drop(1)
            store.update { state -> state.withApp("water") { it.copy(failed = 2) } }
            run()
            val files = server.requests.filter { "/v1/files/" in it.url }.map { request ->
                hex(id(0x73)) in hex(request.body ?: ByteArray(0))
            }
            assertEquals("$work: the part that moves goes first", listOf(true, false), files.distinct())
            assertEquals("$work: the other app moved nothing", 3, store.now().app("water").failed)
            assertNotNull(store.now().app("water").retryAt)
        }
    }

    @Test
    fun aFileThatCannotBeReadToItsEndHoldsUpNoOtherFileOfItsApp() {
        joined()
        run()
        val short = id(0x4d)
        val good = id(0x4e)
        water.stored[hex(short)] = ByteArray(5) { 2 }
        water.stored[hex(good)] = ByteArray(10) { 4 }
        water.streams = listOf(
            ListedStream(StreamWork.SEND, uuid(short), sha256(ByteArray(10) { 2 }), 10, 0, 0),
            ListedStream(StreamWork.SEND, uuid(good), sha256(ByteArray(10) { 4 }), 10, 0, 0),
        )
        water.comparisonToSend += id(1) to blob(server.keyId, 1)
        val goodAt = store.now().app("water").goodAt
        clock.advanceBy(60_000)
        store.update { state -> state.withApp("water") { it.copy(poked = true) } }
        assertEquals(RunEnd.WORKED, run())
        assertEquals("the good file went, and nothing is said about the other", listOf(hex(good) to true), water.sent)
        assertTrue("the comparison goes on", water.comparisonToSend.isEmpty())
        assertTrue("the app is served", store.now().app("water").goodAt!! > goodAt!!)
        assertTrue("its file still waits", store.now().app("water").work)
    }

    @Test
    fun anAppLeftForOneItemInThreeRunsIsTriedEvery4HoursAndAtSyncNow() {
        joined()
        aRecordOfNotesTheServerCannotTake()
        server.outOfCpuTime = ::isLargeBatch
        fun triesOfNotes(asked: Boolean = false): Int {
            server.requests.clear()
            assertEquals(RunEnd.WORKED, run(asked))
            return server.requests.count(::isLargeBatch)
        }
        repeat(3) {
            assertTrue("each of the first three runs tries", triesOfNotes() > 0)
            assertEquals(it + 1, store.now().app("notes").failed)
            clock.advanceBy(15 * 60 * 1000L)
        }
        assertEquals("then it waits", 0, triesOfNotes())
        assertEquals("the user asks", 1, triesOfNotes(asked = true))
        clock.advanceBy(SyncRun.RETRY_WAIT_MILLIS - 1)
        assertEquals("4 hours from the last try", 0, triesOfNotes())
        clock.advanceBy(1)
        assertEquals(1, triesOfNotes())
        assertEquals("the count stays at three", 3, store.now().app("notes").failed)

        // The user makes the record smaller. At Sync now it goes, with the one behind it, and nothing of the wait is left.
        notes.toSend[0] = id(2) to blob(server.keyId, 2)
        assertEquals(RunEnd.WORKED, run(asked = true))
        assertTrue(notes.toSend.isEmpty())
        assertEquals(0, store.now().app("notes").failed)
        assertNull(store.now().app("notes").retryAt)
        assertNotNull(store.now().app("notes").goodAt)
    }

    @Test
    fun aPokeOfAnAppThatWaitsIsKeptAsWorkAndMakesNoJobRunAgain() {
        joined()
        run()
        notes.toSend += id(3) to blob(server.keyId, 3)
        val until = clock.nowMillis + 60_000
        store.update { state -> state.withApp("notes") { it.copy(poked = true, failed = 3, retryAt = until) } }
        notes.calls.clear()
        val end = run()
        assertFalse(runsAgain(end, store.now()))
        assertTrue(store.now().app("notes").work)
        assertEquals("not served while it waits", emptyList<String>(), notes.calls)
        clock.advanceBy(60_000)
        run()
        assertTrue("served once the wait is over", notes.toSend.isEmpty())
    }

    @Test
    fun aPokeWhileTheServerFailsForOneItemServesTheAppInTheNextRunOnly() {
        joined()
        aRecordOfNotesTheServerCannotTake()
        store.update { it.copy(limits = Limits(1, 524_288, 256)) }
        server.outOfCpuTime = { request ->
            isLargeBatch(request).also { large -> if (large) store.update { state -> state.withApp("notes") { it.copy(poked = true) } } }
        }
        val end = run()
        assertEquals("tried once in this run", 1, server.requests.count(::isLargeBatch))
        assertEquals(1, store.now().app("notes").failed)
        assertTrue("the poke makes the job run again", runsAgain(end, store.now()))
    }

    @Test
    fun aWaitOfAnAppThatEndsTooFarAheadIsOver() {
        joined()
        run()
        notes.toSend += id(3) to blob(server.keyId, 3)
        // The phone's clock was a day ahead when the wait was written.
        store.update { state -> state.withApp("notes") { it.copy(work = true, failed = 3, retryAt = clock.nowMillis + SyncRun.DAY_MILLIS) } }
        run()
        assertTrue(notes.toSend.isEmpty())
    }
}
