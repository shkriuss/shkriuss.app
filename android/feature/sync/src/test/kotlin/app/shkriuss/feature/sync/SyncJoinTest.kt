package app.shkriuss.feature.sync

import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.NameKeyState
import app.shkriuss.core.testing.TestClock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * The join steps (docs/apps/sync/spec.md, "The join steps"), with each
 * step's writes in their order ("Stopped between two writes"), a real
 * device key and a join that a data app signed with its own words.
 */
class SyncJoinTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock()
    private val keys by lazy { TestKeys(temporary.newFolder()) }
    private val server by lazy { FakeServer(clock) }
    private val preferences = MemoryPreferences()
    private val store = SyncStateStore(preferences)
    private val scheduler = FakeScheduler()
    private val join by lazy { SyncJoin(store, SyncServer(server, keys.sync.crypto.sync, clock), keys.sync.crypto.sync, scheduler, clock, "Pixel 9 Pro") }

    private fun requestFor(): DeviceJoinRequest = (join.joinRequest() as KeyStep.Request).request

    @Test
    fun aSetupCodeMadeWhileItsJoinWasCancelledIsNotStored() {
        join.enterAddress("sync.example.workers.dev")
        // The join is cancelled while the code is made: the cancel holds the store until the code waits to be written.
        val inCancel = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancel = thread { store.update { inCancel.countDown(); release.await(); SyncState(deleteSetupCode = it.deleteSetupCode) } }
        inCancel.await()
        var answer: SetupCodeStep? = null
        val making = thread { answer = join.setupCode() }
        val until = System.nanoTime() + 5_000_000_000L
        while (making.state != Thread.State.BLOCKED && making.isAlive && System.nanoTime() < until) Thread.sleep(1)
        release.countDown()
        cancel.join()
        making.join()
        assertEquals(SetupCodeStep.NotSaved, answer)
        assertNull("a cancelled join keeps no setup code", store.now().setupCode)
        assertTrue("no code showed, so none waits to be deleted", store.now().deleteSetupCode.isEmpty())
    }

    @Test
    fun theAddressStepStartsTheJoinWithWhatInfoGives() {
        assertEquals(AddressStep.Ready(hasAccount = true), join.enterAddress("sync.example.workers.dev"))
        val state = store.now()
        assertEquals(Stage.JOINING, state.stage)
        assertEquals(server.address, state.address)
        assertEquals(server.serverId, state.serverId)
        assertEquals(clock.nowMillis, state.joinedAt)
        assertEquals(Limits(100, 524_288, 256), state.limits)
        server.serverState = ServerState.NO_ACCOUNT
        assertEquals(AddressStep.Ready(hasAccount = false), join.enterAddress("sync.example.workers.dev"))
    }

    @Test
    fun aNewJoinStartsWithNoClose() {
        // The dialog of an earlier server's close is unread: a new address starts a join that owes no close.
        store.update { SyncState(closing = true) }
        assertEquals(AddressStep.Ready(hasAccount = true), join.enterAddress("sync.example.workers.dev"))
        assertFalse(store.now().closing)
    }

    @Test
    fun theAddressStepSaysWhatIsWrongBeforeAnyKeyIsMade() {
        assertEquals(AddressStep.NotAnAddress, join.enterAddress("http://sync.example.workers.dev"))
        server.clockOffset = 7 * 60 * 1000L
        assertEquals(AddressStep.ClockOff(7 * 60 * 1000L), join.enterAddress("sync.example.workers.dev"))
        server.clockOffset = 0
        server.serverState = ServerState.CLOSED
        assertEquals(AddressStep.Closed, join.enterAddress("sync.example.workers.dev"))
        server.serverState = ServerState.IN_USE
        server.lowest = 2
        server.highest = 2
        assertEquals(AddressStep.UpdateSync, join.enterAddress("sync.example.workers.dev"))
        server.lowest = 0
        server.highest = 0
        assertEquals(AddressStep.UpdateServer, join.enterAddress("sync.example.workers.dev"))
        server.unreachable = true
        assertEquals(AddressStep.Unreachable, join.enterAddress("sync.example.workers.dev"))
        server.unreachable = false
        server.answerNext("/v1/info", HttpResult.Untrusted)
        assertEquals(AddressStep.Untrusted, join.enterAddress("sync.example.workers.dev"))
        server.answerNext("/v1/info", HttpResult.CertificateDates)
        assertEquals(AddressStep.CertificateDates, join.enterAddress("sync.example.workers.dev"))
        server.answerNext("/v1/info", HttpResult.Answer(200, byteArrayOf(0, 1)))
        assertEquals(AddressStep.NotASyncServer, join.enterAddress("sync.example.workers.dev"))
        server.answerNext("/v1/info", HttpResult.Answer(301, ByteArray(0)))
        assertEquals("a redirect", AddressStep.NotASyncServer, join.enterAddress("sync.example.workers.dev"))
        assertEquals(Stage.NOT_JOINED, store.now().stage)
        assertNull(store.now().deviceAlias)
    }

    @Test
    fun theSetupCodeIsStoredBeforeItShowsAndShowsAgain() {
        join.enterAddress("sync.example.workers.dev")
        val code = (join.setupCode() as SetupCodeStep.Code).code
        assertTrue(SyncState.isSetupCode(code))
        assertEquals(code, store.now().setupCode)
        assertEquals(listOf(server.address), store.now().deleteSetupCode)
        assertEquals("the same code shows again", SetupCodeStep.Code(code), join.setupCode())
    }

    @Test
    fun aDonePressedBeforeANewCodeOfTheSameAddressKeepsItsLine() {
        join.enterAddress("sync.example.workers.dev")
        assertTrue(join.setupCode() is SetupCodeStep.Code)
        // Done of the line is pressed. Before it runs, that join is cancelled and a new one makes a new code there.
        val made = join.setupCodesMade(server.address)
        assertTrue(join.cancel())
        join.enterAddress("sync.example.workers.dev")
        assertTrue(join.setupCode() is SetupCodeStep.Code)
        assertTrue(join.setupCodeDeleted(server.address, made))
        assertEquals("the new code keeps its line", listOf(server.address), store.now().deleteSetupCode)
        // A Done pressed now takes it.
        assertTrue(join.setupCodeDeleted(server.address, join.setupCodesMade(server.address)))
        assertTrue(store.now().deleteSetupCode.isEmpty())
    }

    @Test
    fun withEightSetupCodesWaitingNoNewCodeIsMade() {
        val waiting = (1..8).map { "https://s$it.example.org" }
        store.update { it.copy(deleteSetupCode = waiting) }
        join.enterAddress("sync.example.workers.dev")
        assertEquals(SetupCodeStep.TooManyWaiting, join.setupCode())
        assertTrue(join.setupCodeDeleted("https://s1.example.org", join.setupCodesMade("https://s1.example.org")))
        assertTrue(join.setupCode() is SetupCodeStep.Code)
    }

    @Test
    fun theDeviceKeyIsMadeAfterItsNumberAndItsIdIsStored() {
        join.enterAddress("sync.example.workers.dev")
        val request = requestFor()
        val state = store.now()
        val key = keys.sync.crypto.sync.deviceKey(state.deviceAlias!!)!!
        assertEquals(key.deviceId.toHex(), state.deviceId!!.hex)
        assertEquals(server.address, request.address)
        assertArrayEquals("the same join keeps its key", request.devicePublicKey, requestFor().devicePublicKey)
    }

    @Test
    fun aSignedJoinIsSentAndJoinsTheServer() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        val step = join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345")
        assertEquals(EnrolStep.Joined(showedSetupCode = false), step)
        val state = store.now()
        assertEquals(Stage.JOINED, state.stage)
        assertEquals(server.epoch, state.epoch)
        assertEquals(keys.recoveryKey.keyId, state.keyId)
        assertEquals("Pixel 9 Pro", state.name)
        assertNull(state.joinedAt)
        assertNull(state.codeKind)
        assertEquals(NameKeyState.STORED, keys.sync.crypto.sync.nameKeyState())
        assertEquals(1, scheduler.periodic)
        val body = server.requests.last { it.url.endsWith("/v1/enrol") }.body!!
        assertEquals("a device code", 1, body[0].toInt())
    }

    @Test
    fun aNameKeyThatCannotBeWrittenIsNotSavedAndNothingIsSent() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        val signed = keys.sign(request, clock.nowMillis)
        // The phone is full, as far as the name key's file goes: no file can be written where it belongs.
        keys.syncFolder.deleteRecursively()
        keys.syncFolder.writeText("")
        assertEquals(EnrolStep.NotSaved, join.takeSignedJoin(signed, request, "ABCD2345"))
        assertEquals(Stage.JOINING, store.now().stage)
        assertFalse("no enrol was sent", server.paths().contains("/v1/enrol"))
    }

    @Test
    fun aNameKeyWithNoBackgroundKeyIsNotSavedAndTheNextTryJoins() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        // Android makes no Background key for the name key now.
        keys.sync.cannotMakeKeys = true
        assertEquals(EnrolStep.NotSaved, join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345"))
        assertEquals(Stage.JOINING, store.now().stage)
        keys.sync.cannotMakeKeys = false
        assertEquals(EnrolStep.Joined(showedSetupCode = false), join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345"))
    }

    @Test
    fun aJoinWithASetupCodeShowsTheStepToDeleteIt() {
        join.enterAddress("sync.example.workers.dev")
        val code = (join.setupCode() as SetupCodeStep.Code).code
        val request = requestFor()
        assertEquals(EnrolStep.Joined(showedSetupCode = true), join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, code))
        assertNull("the setup code goes with the join", store.now().setupCode)
        assertEquals("the line to delete it stays", listOf(server.address), store.now().deleteSetupCode)
    }

    @Test
    fun aJoinThatShowedASetupCodeAndUsedADeviceCodeShowsTheStepToDeleteIt() {
        join.enterAddress("sync.example.workers.dev")
        join.setupCode()
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        assertEquals(EnrolStep.Joined(showedSetupCode = true), join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345"))
    }

    @Test
    fun aSentEnrolCanBeLeftToSignAndSendAgain() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        server.unreachable = true
        assertEquals(EnrolStep.Unreachable, join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345"))
        assertEquals(EnrolStep.NotTaken, join.leaveSentEnrol())
        assertEquals(Stage.JOINING, store.now().stage)
        assertEquals("the same device key", request.devicePublicKey.toList(), requestFor().devicePublicKey.toList())
        assertEquals(EnrolStep.Changed, join.leaveSentEnrol())
    }

    @Test
    fun aJoinThatWasSignedForAnotherRequestIsNotSent() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        val other = DeviceJoinRequest.of(request.serverId, "https://other.example.org", request.devicePublicKey)!!
        assertEquals(EnrolStep.NotForThisJoin, join.takeSignedJoin(keys.sign(other, clock.nowMillis), request, "ABCD2345"))
        assertFalse(server.requests.any { it.url.endsWith("/v1/enrol") })
    }

    @Test
    fun eachAnswerOfEnrolGoesToItsStep() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        var request = requestFor()
        val signed = keys.sign(request, clock.nowMillis)

        server.refuseNext("/v1/enrol", 0x09)
        assertEquals(EnrolStep.WrongCode, join.takeSignedJoin(signed, request, "ABCD2345"))
        assertEquals("back before stage 2", Stage.JOINING, store.now().stage)

        server.refuseNext("/v1/enrol", 0x0a, 1, 2, 3, 4)
        assertEquals(EnrolStep.OtherAccount(KeyId(0x01020304)), join.takeSignedJoin(signed, request, "ABCD2345"))

        server.refuseNext("/v1/enrol", 0x04)
        server.refuseNext("/v1/enrol", 0x04)
        assertEquals(EnrolStep.Refused, join.takeSignedJoin(signed, request, "ABCD2345"))

        server.unreachable = true
        assertEquals(EnrolStep.Unreachable, join.enrolAgain(signed, "ABCD2345"))
        server.unreachable = false
        clock.advanceBy(SyncJoin.STATEMENT_LIFE_MILLIS + 1)
        assertEquals("Try again after 10 minutes goes back to step 6", EnrolStep.TooOld, join.enrolAgain(signed, "ABCD2345"))

        val alias = store.now().deviceAlias!!
        server.refuseNext("/v1/enrol", 0x03)
        assertEquals(EnrolStep.KeyRemoved, join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345"))
        assertNull(keys.sync.crypto.sync.deviceKey(alias))
        assertNull(store.now().deviceAlias)

        request = requestFor()
        server.refuseNext("/v1/enrol", 0x06)
        assertEquals(EnrolStep.Closed, join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345"))
        assertEquals(Stage.NOT_JOINED, store.now().stage)
        assertEquals("the join's keys go", NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
    }

    @Test
    fun aKeepersAnswerOlderThanTenMinutesIsNotSent() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        val signed = keys.sign(request, clock.nowMillis)
        // The answer reached Sync late, as after Android ended Sync while the keeper's screen was open.
        clock.advanceBy(SyncJoin.STATEMENT_LIFE_MILLIS + 1)
        server.requests.clear()
        assertEquals(EnrolStep.TooOld, join.takeSignedJoin(signed, request, "ABCD2345"))
        assertTrue("nothing is sent", server.paths().isEmpty())
        assertEquals("the join stays before stage 2, to sign anew at step 6", Stage.JOINING, store.now().stage)
    }

    @Test
    fun step3AsksInfoAgainAndWritesNothing() {
        join.enterAddress("sync.example.workers.dev")
        val before = store.now()
        server.serverState = ServerState.NO_ACCOUNT
        assertEquals(AddressStep.Ready(hasAccount = false), join.serverAccount())
        assertEquals("nothing is written", before, store.now())
        server.unreachable = true
        assertEquals(AddressStep.Unreachable, join.serverAccount())
        server.unreachable = false
        // Another server at the same address: step 2 starts the join again.
        server.serverId = syncId(5)
        assertEquals(AddressStep.Changed, join.serverAccount())
        assertEquals(before, store.now())
    }

    @Test
    fun aJoinWhoseEnrolWasSentAsksHeadsAtTheNextStart() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        server.unreachable = true
        assertEquals(EnrolStep.Unreachable, join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345"))
        assertEquals(Stage.ENROL_SENT, store.now().stage)

        server.unreachable = false
        server.revision = 4
        assertEquals(EnrolStep.Joined(showedSetupCode = false), join.checkSentEnrol())
        assertEquals(Stage.JOINED, store.now().stage)
        assertEquals(4, store.now().revision)

        store.update { it.copy(stage = Stage.ENROL_SENT) }
        server.refuseNext("/v1/heads", 0x02)
        assertEquals("the server did not take it", EnrolStep.NotTaken, join.checkSentEnrol())
        assertEquals(Stage.JOINING, store.now().stage)
    }

    @Test
    fun cancellingDropsTheJoinAndItsKeysButNotTheLinesToDeleteSetupCodes() {
        join.enterAddress("sync.example.workers.dev")
        join.setupCode()
        val request = requestFor()
        val alias = store.now().deviceAlias!!
        keys.sync.crypto.sync.storeNameKey(keys.sign(request, clock.nowMillis))
        assertTrue(join.cancel())
        assertEquals(SyncState(deleteSetupCode = listOf(server.address)), store.now())
        assertNull(keys.sync.crypto.sync.deviceKey(alias))
        assertEquals(NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
        assertEquals(1, scheduler.cancels)
    }

    @Test
    fun anotherServerDropsTheOldKeyAndSetupCode() {
        join.enterAddress("sync.example.workers.dev")
        join.setupCode()
        requestFor()
        val alias = store.now().deviceAlias!!
        val other = FakeServer(clock, "https://other.example.org")
        val otherJoin = SyncJoin(store, SyncServer(other, keys.sync.crypto.sync, clock), keys.sync.crypto.sync, scheduler, clock, "Pixel 9 Pro")
        otherJoin.enterAddress("other.example.org")
        assertNull(store.now().setupCode)
        assertNull(store.now().deviceAlias)
        assertNull(keys.sync.crypto.sync.deviceKey(alias))
        assertEquals("the line to delete the first code stays", listOf(server.address), store.now().deleteSetupCode)
    }

    @Test
    fun aJoinedPhoneDoesNotStartAJoinOverItsServer() {
        store.update { joinedState(keys, server, clock) }
        assertEquals(AddressStep.NotSaved, join.enterAddress("other.example.org"))
        assertEquals(Stage.JOINED, store.now().stage)
        assertEquals("no request", emptyList<String>(), server.paths())
    }

    @Test
    fun theFirstNameIsTheModelCutTo40OrAndroidDevice() {
        fun nameOf(model: String) = SyncJoin(store, SyncServer(server, keys.sync.crypto.sync, clock), keys.sync.crypto.sync, scheduler, clock, model).firstName()
        assertEquals("Pixel 9 Pro", nameOf(" Pixel 9 Pro "))
        assertEquals("a".repeat(40), nameOf("a".repeat(50)))
        assertEquals(SyncJoin.DEFAULT_NAME, nameOf(""))
        assertEquals(SyncJoin.DEFAULT_NAME, nameOf("one\nline"))
        assertNotNull(nameOf("Ŝ".repeat(45)))
    }

    @Test
    fun aKeystoreThatFailsForAMomentKeepsTheJoinsKey() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        server.unreachable = true
        join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345")
        server.unreachable = false
        val alias = store.now().deviceAlias!!
        keys.sync.keystoreFails = true
        assertEquals(EnrolStep.NotSaved, join.checkSentEnrol())
        keys.sync.keystoreFails = false
        assertEquals(alias, store.now().deviceAlias)
        assertEquals(Stage.ENROL_SENT, store.now().stage)
        assertNotNull(keys.sync.crypto.sync.deviceKey(alias))
    }

    @Test
    fun anAnswerOfEnrolAfterTheJoinWasCancelledChangesNothing() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        server.onRequest = { path -> if (path == "/v1/enrol") join.cancel() }
        assertEquals(EnrolStep.Changed, join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345"))
        assertEquals(Stage.NOT_JOINED, store.now().stage)
        assertNull(store.now().epoch)
        assertEquals(0, scheduler.periodic)
    }

    @Test
    fun theCheckOfASentEnrolAfterANewJoinChangesNothing() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        server.unreachable = true
        join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345")
        server.unreachable = false
        // While heads is on its way, the user goes back and starts the join anew with another key.
        server.onRequest = { path ->
            if (path == "/v1/heads") {
                store.update { it.copy(stage = Stage.JOINING, deviceAlias = null, deviceId = null) }
            }
        }
        assertEquals(EnrolStep.Changed, join.checkSentEnrol())
        assertEquals(Stage.JOINING, store.now().stage)
    }

    @Test
    fun anInfoAnswerAfterBackChangesNothing() {
        // The first join of this phone: Back writes the same empty state that was there.
        server.onRequest = { path -> if (path == "/v1/info") join.cancel() }
        assertEquals(AddressStep.Changed, join.enterAddress("sync.example.workers.dev"))
        assertEquals(SyncState(), store.now())
    }

    @Test
    fun anInfoAnswerAfterAnotherAddressChangesNothing() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        requestFor()
        val alias = store.now().deviceAlias!!
        var newer: SyncState? = null
        // While the answer for the first address is on its way, the user goes back and enters it again.
        server.onRequest = { path ->
            if (path == "/v1/info" && newer == null) {
                newer = SyncState()
                join.enterAddress("sync.example.workers.dev")
                newer = store.now()
                clock.advanceBy(1000)
            }
        }
        assertEquals(AddressStep.Changed, join.enterAddress("sync.example.workers.dev"))
        assertEquals(newer, store.now())
        assertNotNull("the newer join keeps its key", keys.sync.crypto.sync.deviceKey(alias))
    }

    @Test
    fun aKeeperAnswerAfterBackChangesNothing() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        val signed = keys.sign(request, clock.nowMillis)
        join.cancel()
        assertEquals(EnrolStep.Changed, join.takeSignedJoin(signed, request, "ABCD2345"))
        assertEquals(Stage.NOT_JOINED, store.now().stage)
        assertNull(store.now().address)
        assertEquals("no name key", NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
        assertTrue("no request went out", server.paths().none { it == "/v1/enrol" })
    }

    @Test
    fun aKeeperAnswerForAnEarlierJoinChangesNothingInTheNewOne() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val older = requestFor()
        val signed = keys.sign(older, clock.nowMillis)
        // Back to step 1, and a new join of the same server with a new key.
        join.cancel()
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        requestFor()
        val newer = store.now()
        assertEquals(EnrolStep.Changed, join.takeSignedJoin(signed, older, "ABCD2345"))
        assertEquals(newer, store.now())
        assertEquals(NameKeyState.MISSING, keys.sync.crypto.sync.nameKeyState())
    }

    @Test
    fun theCheckOfASentEnrolSaysWhichSideToUpdate() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        server.unreachable = true
        join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345")
        server.unreachable = false
        server.refuseNext("/v1/heads", 0x01, 2, 2)
        assertEquals(EnrolStep.Line(AddressStep.UpdateSync), join.checkSentEnrol())
        server.refuseNext("/v1/heads", 0x01, 0, 0)
        assertEquals(EnrolStep.Line(AddressStep.UpdateServer), join.checkSentEnrol())
        assertEquals("the join waits at stage 2", Stage.ENROL_SENT, store.now().stage)
    }

    @Test
    fun aKeyMadeWhileTheJoinWasCancelledWritesNothingAndGoes() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val back = Thread { join.cancel() }
        // Right after the key number is written, Back cancels the join while the Keystore makes the key.
        preferences.afterCommit = {
            back.start()
            while (back.state != Thread.State.BLOCKED && back.isAlive) Thread.onSpinWait()
        }
        assertEquals(KeyStep.Changed, join.joinRequest())
        back.join()
        assertEquals(SyncState(), store.now())
        assertNull("the key is gone", keys.sync.crypto.sync.deviceKey(1))
    }

    @Test
    fun aCheckOfASentEnrolThatGetsAnAnswerNotOfASyncServerSaysSo() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        server.unreachable = true
        join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345")
        server.unreachable = false
        // A redirect, and an answer that breaks its layout: the server answered, as something else.
        server.answerNext("/v1/heads", HttpResult.Answer(302, ByteArray(0)))
        assertEquals(EnrolStep.Line(AddressStep.NotASyncServer), join.checkSentEnrol())
        server.answerNext("/v1/heads", HttpResult.Answer(200, ByteArray(0)))
        assertEquals(EnrolStep.Line(AddressStep.NotASyncServer), join.checkSentEnrol())
        server.unreachable = true
        assertEquals("only no answer at all is no connection", EnrolStep.Unreachable, join.checkSentEnrol())
    }

    @Test
    fun aCertificateRefusedForItsDatesAtStep7KeepsTheJoinAndSaysSo() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        val signed = keys.sign(request, clock.nowMillis)
        val line = EnrolStep.Line(AddressStep.CertificateDates)
        server.answerNext("/v1/enrol", HttpResult.CertificateDates)
        assertEquals(line, join.takeSignedJoin(signed, request, "ABCD2345"))
        assertEquals("the join waits for the next try", Stage.ENROL_SENT, store.now().stage)
        server.answerNext("/v1/heads", HttpResult.CertificateDates)
        assertEquals("also at the check of a start", line, join.checkSentEnrol())
        assertEquals(Stage.ENROL_SENT, store.now().stage)
        assertEquals(EnrolStep.Joined(showedSetupCode = false), join.enrolAgain(signed, "ABCD2345"))
    }

    @Test
    fun aCheckOfASentEnrolThatTheServerRefusesTwiceSaysSo() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val request = requestFor()
        server.unreachable = true
        join.takeSignedJoin(keys.sign(request, clock.nowMillis), request, "ABCD2345")
        server.unreachable = false
        server.refuseNext("/v1/heads", 0x04)
        server.refuseNext("/v1/heads", 0x04)
        assertEquals(EnrolStep.Refused, join.checkSentEnrol())
    }

    @Test
    fun aTryAgainOfAnEarlierJoinChangesNothingInTheNewOne() {
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val older = requestFor()
        val signedOlder = keys.sign(older, clock.nowMillis)
        server.unreachable = true
        join.takeSignedJoin(signedOlder, older, "ABCD2345")
        server.unreachable = false
        // That step 7 stays open while the user cancels and joins again, with a new key.
        join.cancel()
        join.enterAddress("sync.example.workers.dev")
        join.chooseCode(CodeKind.DEVICE_CODE)
        val newer = requestFor()
        assertTrue(join.takeSignedJoin(keys.sign(newer, clock.nowMillis), newer, "ABCD2345") is EnrolStep.Joined)
        val joined = store.now()
        assertEquals(EnrolStep.Changed, join.enrolAgain(signedOlder, "ABCD2345"))
        clock.advanceBy(SyncJoin.STATEMENT_LIFE_MILLIS + 1)
        assertEquals("also when its statement is too old", EnrolStep.Changed, join.enrolAgain(signedOlder, "ABCD2345"))
        assertEquals(joined, store.now())
    }
}
