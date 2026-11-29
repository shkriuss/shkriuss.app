package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.NameKeyState
import app.shkriuss.core.security.KeyApp
import app.shkriuss.core.security.SignDeviceAnswer
import app.shkriuss.core.security.SigningApps
import app.shkriuss.core.security.SilentApp
import java.util.concurrent.Executor
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The join steps as the screen drives them (docs/apps/sync/spec.md, "The
 * join steps"): each step, its lines, Back, where the steps open after a
 * stop, and the answers of the data app and of the server. A real device
 * key, and a data app that signs with its own words.
 */
@RunWith(RobolectricTestRunner::class)
class JoinViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val sync by lazy { ScreenTestSync(temporary.newFolder()) }

    private fun model() = JoinViewModel(sync.services, sync.parts, ScreenTestSync.WORK)

    private val JoinViewModel.screen: JoinScreen get() = state.value

    /** Steps 1 and 2, to step 3. */
    private fun JoinViewModel.toHow() {
        start()
        setAddress("sync.example.workers.dev")
        enterAddress()
        sync.idle()
        assertEquals(JoinStep.HOW, screen.step)
    }

    /** The data app signs what step 6 asks. */
    private fun JoinViewModel.signedByWater() {
        val request = sign("app.shkriuss.water")!!
        signAnswer("app.shkriuss.water", SignDeviceAnswer.Signed(sync.keys.sign(request, sync.clock.nowMillis)))
        sync.idle()
    }

    @Test
    fun aJoinWithASetupCodeGoesThroughEveryStepAndEndsAtTheStepToDeleteIt() {
        val model = model()
        assertEquals(JoinStep.START, model.screen.step)
        model.toHow()
        assertTrue(model.screen.hasAccount)
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        assertEquals(JoinStep.SETUP_CODE, model.screen.step)
        val code = model.screen.setupCode!!
        assertEquals("stored before it shows", code, sync.store.now().setupCode)
        model.continueWithSetupCode()
        sync.idle()
        assertEquals(JoinStep.ALLOW, model.screen.step)
        assertTrue(model.screen.canSign)
        assertEquals(listOf("Water"), model.screen.apps!!.withKeys.map { it.label })
        model.signedByWater()
        assertEquals(JoinStep.DELETE_SETUP_CODE, model.screen.step)
        assertEquals(Stage.JOINED, sync.store.now().stage)
        assertEquals(listOf(sync.server.address), sync.store.now().deleteSetupCode)

        model.setupCodeDone()
        sync.idle()
        assertEquals(JoinStep.START, model.screen.step)
        assertEquals("Done takes the address out", emptyList<String>(), sync.store.now().deleteSetupCode)
    }

    @Test
    fun aJoinWithADeviceCodeEndsOnApps() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        assertEquals(JoinStep.DEVICE_CODE, model.screen.step)
        model.setCode("abcd-2345")
        model.enterCode()
        sync.idle()
        assertEquals(JoinStep.ALLOW, model.screen.step)
        model.signedByWater()
        assertEquals(Stage.JOINED, sync.store.now().stage)
        assertEquals("the steps start again, behind Apps", JoinStep.START, model.screen.step)
        val body = sync.server.requests.last { it.url.endsWith("/v1/enrol") }.body!!
        assertEquals("ABCD2345", String(body.copyOfRange(2, 10)))
    }

    @Test
    fun step2ShowsTheAddressAsItIsStored() {
        val model = model()
        model.start()
        model.setAddress(" SYNC.Example.workers.dev/ ")
        model.enterAddress()
        sync.idle()
        assertEquals(JoinStep.HOW, model.screen.step)
        assertEquals("https://sync.example.workers.dev", sync.store.now().address)
        assertEquals("sync.example.workers.dev", model.screen.address)
        // Back to step 2: the field shows what is stored, as after a new start of Sync.
        model.back()
        assertEquals(JoinStep.ADDRESS, model.screen.step)
        assertEquals("sync.example.workers.dev", model.screen.address)
    }

    @Test
    fun step2SaysWhatIsWrongWithTheAddressOrTheServer() {
        val model = model()
        model.start()
        model.setAddress("http://sync.example.workers.dev")
        model.enterAddress()
        assertEquals(JoinLine.OfAddress(AddressStep.NotAnAddress), model.screen.line)
        assertTrue("no request for an address that is not one", sync.server.requests.isEmpty())

        model.setAddress("sync.example.workers.dev")
        sync.server.clockOffset = 7 * 60_000L
        model.enterAddress()
        sync.idle()
        assertEquals(JoinLine.OfAddress(AddressStep.ClockOff(7 * 60_000L)), model.screen.line)
        assertEquals(JoinStep.ADDRESS, model.screen.step)

        sync.server.clockOffset = 0
        sync.server.unreachable = true
        model.enterAddress()
        sync.idle()
        assertEquals(JoinLine.OfAddress(AddressStep.Unreachable), model.screen.line)
        assertFalse(model.screen.busy)
    }

    @Test
    fun aServerWithNoAccountOffersOnlyASetupCode() {
        sync.server.serverState = ServerState.NO_ACCOUNT
        val model = model()
        model.toHow()
        assertFalse(model.screen.hasAccount)
        model.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        assertEquals("the row is not there", JoinStep.HOW, model.screen.step)
    }

    @Test
    fun step4TakesOnlyTheEightCharactersOfACode() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        model.setCode("ABCD234")
        model.enterCode()
        assertEquals(JoinLine.EnterTheCode, model.screen.line)
        assertEquals(JoinStep.DEVICE_CODE, model.screen.step)
        model.setCode("ABCD 2345")
        model.enterCode()
        sync.idle()
        assertEquals(JoinStep.ALLOW, model.screen.step)
    }

    @Test
    fun aWrongCodeGoesBackToItsStep() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        model.setCode("ABCD2345")
        model.enterCode()
        sync.idle()
        sync.server.refuseNext("/v1/enrol", 0x09)
        model.signedByWater()
        assertEquals(JoinStep.DEVICE_CODE, model.screen.step)
        assertEquals("", model.screen.code)
        assertEquals(JoinLine.WrongCode, model.screen.line)

        sync.store.update { it.copy(codeKind = null) }
        val setup = model()
        setup.toHow()
        setup.choose(CodeKind.SETUP_CODE)
        sync.idle()
        setup.continueWithSetupCode()
        sync.idle()
        sync.server.refuseNext("/v1/enrol", 0x09)
        setup.signedByWater()
        assertEquals(JoinStep.SETUP_CODE, setup.screen.step)
        assertEquals(JoinLine.WrongSetupCode, setup.screen.line)
        assertNotNull("the same code shows", setup.screen.setupCode)
    }

    @Test
    fun backToStep1CancelsTheJoin() {
        val model = model()
        model.toHow()
        assertTrue(model.back())
        assertEquals(JoinStep.ADDRESS, model.screen.step)
        assertEquals(Stage.JOINING, sync.store.now().stage)
        assertTrue(model.back())
        sync.idle()
        assertEquals(JoinStep.START, model.screen.step)
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
        assertFalse("Back from step 1 leaves the app", model.back())
    }

    /** The join steps in a store that the test clears, as when the user leaves Sync, on a work thread that runs [queued] when told. */
    private fun heldModel(store: ViewModelStore, queued: ArrayDeque<Runnable>): JoinViewModel {
        val work = Executor { queued += it }.asCoroutineDispatcher()
        val factory = viewModelFactory { initializer { JoinViewModel(sync.services, sync.parts, work) } }
        return ViewModelProvider(store, factory)[JoinViewModel::class.java].also {
            while (queued.isNotEmpty()) queued.removeFirst().run()
            sync.idle()
        }
    }

    @Test
    fun backAtStep2StopsTheCheckOnItsWayAlsoWhenSyncIsLeftAtOnce() {
        val queued = ArrayDeque<Runnable>()
        val store = ViewModelStore()
        val model = heldModel(store, queued)
        model.start()
        model.setAddress("sync.example.workers.dev")
        // `info` is on its way when the user presses Back, then Back again at step 1, which leaves Sync.
        sync.server.onRequest = { path ->
            if (path == "/v1/info") {
                sync.server.onRequest = {}
                assertTrue(model.back())
                store.clear()
            }
        }
        model.enterAddress()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
        assertNull(sync.store.now().address)
    }

    @Test
    fun theCancelOfBackAtStep2GoesAlsoWhenSyncIsLeftAtOnce() {
        val queued = ArrayDeque<Runnable>()
        val store = ViewModelStore()
        val model = heldModel(store, queued)
        model.start()
        model.setAddress("sync.example.workers.dev")
        // `info` answered and the join is written. Before the screen heard of it, the user presses Back, then leaves Sync.
        sync.preferences.afterCommit = {
            assertTrue(model.back())
            store.clear()
        }
        model.enterAddress()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
    }

    @Test
    fun anAnswerThatComesAfterBackChangesNothingOnTheScreen() {
        val model = model()
        model.start()
        model.setAddress("sync.example.workers.dev")
        sync.server.onRequest = { model.back() }
        model.enterAddress()
        sync.idle()
        assertEquals(JoinStep.START, model.screen.step)
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
    }

    @Test
    fun theStepsOpenWhereTheStoredJoinIs() {
        val first = model()
        first.toHow()
        assertEquals("after a stop at step 3: step 2, filled in", JoinStep.ADDRESS, model().screen.step)
        assertEquals("sync.example.workers.dev", model().screen.address)

        first.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        assertEquals("a device code is typed again", JoinStep.DEVICE_CODE, model().screen.step)

        sync.store.update { it.copy(codeKind = CodeKind.SETUP_CODE) }
        val setup = model()
        sync.idle()
        assertEquals(JoinStep.SETUP_CODE, setup.screen.step)
        val code = setup.screen.setupCode!!
        assertEquals("the same code shows again", code, model().screen.setupCode)
        setup.continueWithSetupCode()
        sync.idle()
        assertEquals("with a device key: step 6", JoinStep.ALLOW, model().screen.step)
    }

    @Test
    fun aJoinWhoseEnrolWasSentAsksTheServerWhenTheStepsOpen() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.unreachable = true
        model.signedByWater()
        assertEquals(JoinStep.JOINING, model.screen.step)
        assertEquals(JoinLine.CouldNotReach, model.screen.line)
        assertTrue(model.screen.canTryAgain)
        assertTrue("the answer failed, and nothing is on its way: Back is offered", model.screen.backOffered)
        assertEquals(Stage.ENROL_SENT, sync.store.now().stage)

        // Android ended Sync. The server took the enrol meanwhile.
        sync.server.unreachable = false
        val again = model()
        sync.idle()
        assertTrue(sync.server.paths().contains("/v1/heads"))
        assertEquals(Stage.JOINED, sync.store.now().stage)
        assertEquals("a join that showed a setup code ends at step 8", JoinStep.DELETE_SETUP_CODE, again.screen.step)
    }

    @Test
    fun theStepsOpenAfterTheChecksAtStartFromWhatTheyLeft() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.unreachable = true
        model.signedByWater()
        assertEquals(Stage.ENROL_SENT, sync.store.now().stage)

        // Android ended Sync. At the next start, the screen is made before the start's checks end.
        sync.server.unreachable = false
        val start = sync.newStart()
        val again = JoinViewModel(start, sync.parts, ScreenTestSync.WORK)
        assertEquals(JoinStep.JOINING, again.screen.step)
        assertTrue("its buttons wait for the checks", again.screen.busy)
        sync.started(start)
        sync.idle()
        assertEquals(Stage.JOINED, sync.store.now().stage)
        assertEquals("the start's heads found it taken: step 8", JoinStep.DELETE_SETUP_CODE, again.screen.step)
        assertEquals(1, sync.server.paths().count { it == "/v1/heads" })
    }

    @Test
    fun theStepsOpenFromTheChecksAtStartAlsoWhenTheyEndedFirst() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.unreachable = true
        model.signedByWater()
        assertEquals(Stage.ENROL_SENT, sync.store.now().stage)

        // Android ended Sync, then started it for a job: the start's checks end before the screen is made.
        sync.server.unreachable = false
        val start = sync.newStart()
        sync.started(start)
        assertEquals(Stage.JOINED, sync.store.now().stage)
        val again = JoinViewModel(start, sync.parts, ScreenTestSync.WORK)
        sync.idle()
        assertEquals("the start's heads found it taken: step 8", JoinStep.DELETE_SETUP_CODE, again.screen.step)
        assertEquals(1, sync.server.paths().count { it == "/v1/heads" })
    }

    @Test
    fun aJoinThatTheStartFoundClosedShowsStep2AlsoWhenTheChecksEndedFirst() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.unreachable = true
        model.signedByWater()
        assertEquals(Stage.ENROL_SENT, sync.store.now().stage)

        sync.server.unreachable = false
        sync.server.refuseNext("/v1/heads", 0x06)
        val start = sync.newStart()
        sync.started(start)
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
        val again = JoinViewModel(start, sync.parts, ScreenTestSync.WORK)
        sync.idle()
        assertEquals(JoinStep.ADDRESS, again.screen.step)
        assertEquals(JoinLine.OfAddress(AddressStep.Closed), again.screen.line)
        assertEquals("sync.example.workers.dev", again.screen.address)
    }

    @Test
    fun aKeyThatTheStartFoundRemovedTakesTheJoinToStep6() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.unreachable = true
        model.signedByWater()
        assertEquals(Stage.ENROL_SENT, sync.store.now().stage)

        // Android ended Sync. At the next start, `heads` answers `03`: the key was deleted.
        sync.server.unreachable = false
        sync.server.refuseNext("/v1/heads", 0x03)
        val start = sync.newStart()
        val again = JoinViewModel(start, sync.parts, ScreenTestSync.WORK)
        sync.started(start)
        sync.idle()
        assertEquals(Stage.JOINING, sync.store.now().stage)
        assertEquals("a new key at step 6, not the setup code again", JoinStep.ALLOW, again.screen.step)
    }

    @Test
    fun aJoinThatTheStartCancelsShowsNoSetupCode() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        assertNotNull(model.screen.setupCode)

        // A day later, Sync starts again: the start cancels the join, so no setup code stays on the phone.
        sync.clock.advanceBy(SyncJoin.JOIN_LIFE_MILLIS)
        val start = sync.newStart()
        val again = JoinViewModel(start, sync.parts, ScreenTestSync.WORK)
        sync.started(start)
        sync.idle()
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
        assertEquals(JoinStep.START, again.screen.step)
        assertNull(again.screen.setupCode)
    }

    /** A setup-code join at step 6 that asked Water, and the screen made again after Android ended Sync, before the start's checks end. */
    private fun restartedWhileWaterSigns(): Triple<JoinViewModel, SyncServices, DeviceJoinRequest> {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        val request = model.sign("app.shkriuss.water")!!
        val start = sync.newStart()
        return Triple(JoinViewModel(start, sync.parts, ScreenTestSync.WORK), start, request)
    }

    @Test
    fun aKeepersRefusalThatComesBeforeTheChecksAtStartEndStaysOnStep6() {
        val (again, start) = restartedWhileWaterSigns()
        again.signAnswer("app.shkriuss.water", SignDeviceAnswer.Refused)
        assertTrue("its buttons still wait for the checks", again.screen.busy)
        sync.started(start)
        sync.idle()
        assertEquals(JoinStep.ALLOW, again.screen.step)
        assertEquals("named as step 6 names the app", JoinLine.SignRefused("Water"), again.screen.line)
        assertTrue(again.screen.canSign)
        assertFalse(again.screen.busy)
    }

    @Test
    fun aKeepersSignatureThatComesBeforeTheChecksAtStartEndGoesOnToStep7() {
        val (again, start, request) = restartedWhileWaterSigns()
        again.signAnswer("app.shkriuss.water", SignDeviceAnswer.Signed(sync.keys.sign(request, sync.clock.nowMillis)))
        assertEquals("no enrol before the checks end", 0, sync.server.paths().count { it == "/v1/enrol" })
        sync.started(start)
        sync.idle()
        assertEquals(Stage.JOINED, sync.store.now().stage)
        assertEquals(JoinStep.DELETE_SETUP_CODE, again.screen.step)
    }

    @Test
    fun step1WaitsForTheCancelOfTheJoinLeftAtStep2() {
        val queued = ArrayDeque<Runnable>()
        val model = JoinViewModel(sync.services, sync.parts, Executor { queued += it }.asCoroutineDispatcher())
        model.toHowQueued(queued)
        model.back()
        model.back()
        assertEquals(JoinStep.START, model.screen.step)
        // The cancel waits, as on a slow phone: Join a server does nothing until it ended.
        model.start()
        assertEquals(JoinStep.START, model.screen.step)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
        model.start()
        assertEquals(JoinStep.ADDRESS, model.screen.step)
    }

    /** Steps 1 and 2, to step 3, with the work on [queued]. */
    private fun JoinViewModel.toHowQueued(queued: ArrayDeque<Runnable>) {
        start()
        setAddress("sync.example.workers.dev")
        enterAddress()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(JoinStep.HOW, screen.step)
        assertEquals(Stage.JOINING, sync.store.now().stage)
    }

    @Test
    fun backAtStep3WaitsWhileItsChoiceIsSaved() {
        val queued = ArrayDeque<Runnable>()
        val model = JoinViewModel(sync.services, sync.parts, Executor { queued += it }.asCoroutineDispatcher())
        model.toHowQueued(queued)
        model.choose(CodeKind.DEVICE_CODE)
        // The choice is saved on the queue: Back would let it land after the user left step 3.
        assertFalse("the Back key leaves the app meanwhile", model.screen.backOffered)
        assertFalse(model.back())
        assertEquals(JoinStep.HOW, model.screen.step)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(JoinStep.DEVICE_CODE, model.screen.step)
        assertTrue(model.back())
        assertEquals(JoinStep.HOW, model.screen.step)
    }

    @Test
    fun backAtStep5WaitsUntilItsCodeIsStored() {
        val queued = ArrayDeque<Runnable>()
        val model = JoinViewModel(sync.services, sync.parts, Executor { queued += it }.asCoroutineDispatcher())
        model.toHowQueued(queued)
        model.choose(CodeKind.SETUP_CODE)
        // Only the choice runs: step 5 then makes its code, which waits on the queue.
        queued.removeFirst().run()
        sync.idle()
        assertEquals(JoinStep.SETUP_CODE, model.screen.step)
        assertTrue(model.screen.busy)
        assertFalse("the Back key leaves the app meanwhile", model.screen.backOffered)
        assertFalse(model.back())
        assertEquals(JoinStep.SETUP_CODE, model.screen.step)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals("the code that is listed to delete is the one that shows", sync.store.now().setupCode, model.screen.setupCode)
        assertTrue(model.screen.backOffered)
        assertTrue(model.back())
        assertEquals(JoinStep.HOW, model.screen.step)
    }

    @Test
    fun aJoinLeftAtStep2LeavesNothingForTheNextJoin() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        val first = model.screen.setupCode!!
        // Back to step 3, to step 2, and to step 1, which cancels the join.
        assertTrue(model.back())
        assertTrue(model.back())
        assertTrue(model.back())
        sync.idle()
        assertEquals(JoinStep.START, model.screen.step)
        assertNull("the cancelled join's code is not kept for the next", model.screen.setupCode)
        model.start()
        assertEquals("the field keeps what was typed", "sync.example.workers.dev", model.screen.address)
        model.enterAddress()
        sync.idle()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        assertNotEquals(first, model.screen.setupCode)
        assertEquals(sync.store.now().setupCode, model.screen.setupCode)
    }

    @Test
    fun backAtStep6WaitsWhileADataAppIsAsked() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        assertTrue(model.screen.backOffered)
        assertNotNull(model.sign("app.shkriuss.water"))
        // Water is in front, and the user comes back to Sync through the recent apps.
        assertFalse("the Back key leaves the app meanwhile", model.screen.backOffered)
        assertFalse(model.back())
        assertEquals(JoinStep.ALLOW, model.screen.step)
        model.signAnswer("app.shkriuss.water", SignDeviceAnswer.Declined)
        assertTrue(model.screen.backOffered)
        assertTrue(model.back())
        assertEquals(JoinStep.SETUP_CODE, model.screen.step)
    }

    @Test
    fun theCodeOfStep4TakesNoTypingBeforeTheChecksAtStartEnd() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        // Android ended Sync. The new screen shows step 4 before the start's checks end, which open it anew.
        val start = sync.newStart()
        val again = JoinViewModel(start, sync.parts, ScreenTestSync.WORK)
        assertEquals(JoinStep.DEVICE_CODE, again.screen.step)
        again.setCode("ABCD")
        assertEquals("typing waits for the checks", "", again.screen.code)
        sync.started(start)
        sync.idle()
        again.setCode("ABCD2345")
        assertEquals("ABCD2345", again.screen.code)
    }

    @Test
    fun theAddressDoesNotChangeWhileNextChecksIt() {
        val queued = ArrayDeque<Runnable>()
        val model = JoinViewModel(sync.services, sync.parts, Executor { queued += it }.asCoroutineDispatcher())
        model.start()
        model.setAddress("sync.example.workers.dev")
        model.enterAddress()
        assertTrue("info is on its way", model.screen.busy)
        model.setAddress("other.example.workers.dev")
        assertEquals("the field shows the address asked", "sync.example.workers.dev", model.screen.address)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(JoinStep.HOW, model.screen.step)
        assertEquals(sync.server.address, sync.store.now().address)
    }

    @Test
    fun tryAgainSendsTheSameEnrol() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        model.setCode("ABCD2345")
        model.enterCode()
        sync.idle()
        sync.server.unreachable = true
        model.signedByWater()
        assertEquals(JoinLine.CouldNotReach, model.screen.line)
        sync.server.unreachable = false
        model.tryAgain()
        sync.idle()
        assertEquals(Stage.JOINED, sync.store.now().stage)
        assertEquals(2, sync.server.paths().count { it == "/v1/enrol" })
    }

    @Test
    fun theDataAppsRefusalsStayAtStep6() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        model.sign("app.shkriuss.water")
        assertNull("one call at a time", model.sign("app.shkriuss.water"))
        model.signAnswer("app.shkriuss.water", SignDeviceAnswer.Refused)
        assertEquals(JoinLine.SignRefused("Water"), model.screen.line)
        model.sign("app.shkriuss.water")
        model.signAnswer("app.shkriuss.water", SignDeviceAnswer.Update)
        assertEquals(JoinLine.SignUpdate("Water"), model.screen.line)
        sync.parts.apps = SigningApps(listOf(KeyApp("app.shkriuss.water", "Water", "0a0b0c0d", keeps = false)), emptyList())
        model.sign("app.shkriuss.water")
        model.signAnswer("app.shkriuss.water", SignDeviceAnswer.NotKeeper)
        sync.idle()
        assertEquals(JoinLine.NotKeeper("Water"), model.screen.line)
        assertFalse("the buttons are listed again", model.screen.apps!!.withKeys.single().keeps)
        model.sign("app.shkriuss.water")
        model.signAnswer("app.shkriuss.water", SignDeviceAnswer.Declined)
        assertNull("a no stays here", model.screen.line)
        assertEquals(JoinStep.ALLOW, model.screen.step)
    }

    @Test
    fun step6ListsTheAppsThatDidNotAnswer() {
        sync.parts.apps = SigningApps(emptyList(), listOf(SilentApp("app.shkriuss.water", "Water")))
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        assertEquals(listOf("Water"), model.screen.apps!!.silent.map { it.label })
        assertTrue(model.screen.apps!!.withKeys.isEmpty())
    }

    @Test
    fun anOtherAccountForAnOlderKeyAsksTheSameAppAgainNamingThatKey() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.refuseNext("/v1/enrol", 0x0a, 1, 2, 3, 4)
        model.signedByWater()
        assertEquals("asked again, naming the older key", JoinStep.ALLOW, model.screen.step)
        assertEquals("app.shkriuss.water", model.screen.askAgain)
        model.askedAgain()
        val request = model.sign("app.shkriuss.water")!!
        assertEquals(KeyId(0x01020304), request.keyId)
        model.signAnswer("app.shkriuss.water", SignDeviceAnswer.OtherKey)
        assertEquals(JoinLine.OtherAccount("01020304"), model.screen.line)
    }

    @Test
    fun aDeviceCodeJoinWhoseCodeWasLostIsTypedAgainAndSendsNothing() {
        val first = model()
        first.toHow()
        first.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        first.setCode("ABCD2345")
        first.enterCode()
        sync.idle()
        val request = first.sign("app.shkriuss.water")!!
        // Android ended Sync while Water was in front: the answer reaches a new ViewModel.
        val model = model()
        model.signAnswer("app.shkriuss.water", SignDeviceAnswer.Signed(sync.keys.sign(request, sync.clock.nowMillis)))
        sync.idle()
        assertEquals(JoinStep.DEVICE_CODE, model.screen.step)
        assertFalse(sync.server.paths().contains("/v1/enrol"))
    }

    @Test
    fun aLeaveOpensStep1Again() {
        val model = model()
        sync.joined()
        sync.idle()
        forgetServer(sync.store, sync.keys.sync.crypto.sync, sync.scheduler)
        sync.idle()
        assertEquals(JoinStep.START, model.screen.step)
    }

    @Test
    fun joinAgainForgetsTheServerAndKeepsItsAddress() {
        val model = model()
        sync.joined()
        sync.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        sync.idle()
        var saved: Boolean? = null
        model.joinAgain(keepAddress = true) { saved = it }
        sync.idle()
        assertEquals(true, saved)
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
        assertNull(sync.store.now().address)
        assertEquals(NameKeyState.MISSING, sync.keys.sync.crypto.sync.nameKeyState())
        assertEquals(JoinStep.START, model.screen.step)
        assertEquals("sync.example.workers.dev", model.screen.address)
    }

    @Test
    fun aSentEnrolWhoseStatementIsGoneIsNotATrap() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.unreachable = true
        model.signedByWater()
        assertEquals(Stage.ENROL_SENT, sync.store.now().stage)

        // Android ended Sync: the statement is gone, and the server still cannot be reached.
        val start = sync.newStart()
        val again = JoinViewModel(start, sync.parts, ScreenTestSync.WORK)
        assertFalse("while the check waits, Back leaves the app", again.screen.backOffered)
        sync.started(start)
        sync.idle()
        assertEquals(JoinLine.CouldNotReach, again.screen.line)
        assertTrue("once it failed, Back is offered", again.screen.backOffered)
        assertTrue(again.back())
        sync.idle()
        assertEquals("back before enrol, to sign again", Stage.JOINING, sync.store.now().stage)
        assertEquals(JoinStep.ALLOW, again.screen.step)
        assertTrue(again.back())
        assertTrue(again.back())
        assertTrue(again.back())
        assertTrue(again.back())
        sync.idle()
        assertEquals(JoinStep.START, again.screen.step)
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
    }

    @Test
    fun aJoinThatShowedASetupCodeEndsAtStep8AlsoWithADeviceCode() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        assertNotNull(model.screen.setupCode)
        model.back()
        model.choose(CodeKind.DEVICE_CODE)
        sync.idle()
        model.setCode("ABCD2345")
        model.enterCode()
        sync.idle()
        model.signedByWater()
        assertEquals(Stage.JOINED, sync.store.now().stage)
        assertEquals("used or not", JoinStep.DELETE_SETUP_CODE, model.screen.step)
    }

    @Test
    fun step6AsksAgainByItselfOnlyOnceAfterAnOtherAccount() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.refuseNext("/v1/enrol", 0x0a, 1, 2, 3, 4)
        model.signedByWater()
        assertEquals("app.shkriuss.water", model.screen.askAgain)
        model.askedAgain()
        model.sign("app.shkriuss.water")
        model.signAnswer("app.shkriuss.water", SignDeviceAnswer.OtherKey)
        model.back()
        model.continueWithSetupCode()
        sync.idle()
        assertEquals(JoinStep.ALLOW, model.screen.step)
        assertNull("the app does not open again by itself", model.screen.askAgain)
    }

    @Test
    fun step5OffersTryAgainWhenItCouldNotSaveItsCode() {
        sync.store.update { it.copy(stage = Stage.JOINING, address = sync.server.address, serverId = sync.server.serverId, joinedAt = sync.clock.nowMillis, codeKind = CodeKind.SETUP_CODE) }
        sync.preferences.failWrites = true
        val model = model()
        sync.idle()
        assertEquals(JoinStep.SETUP_CODE, model.screen.step)
        assertEquals(JoinLine.NotSaved, model.screen.line)
        assertTrue(model.screen.canTryAgain)
        sync.preferences.failWrites = false
        model.tryAgain()
        sync.idle()
        assertNotNull(model.screen.setupCode)
    }

    @Test
    fun joinAgainTwiceForgetsTheServerOnce() {
        sync.joined()
        sync.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        val queued = ArrayDeque<Runnable>()
        val model = JoinViewModel(sync.services, sync.parts, Executor { queued += it }.asCoroutineDispatcher())
        val before = sync.scheduler.cancels
        model.joinAgain(keepAddress = true)
        model.joinAgain(keepAddress = true)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(Stage.NOT_JOINED, sync.store.now().stage)
        assertEquals("one cancel: a second could take a join started after the first", before + 1, sync.scheduler.cancels)
    }

    @Test
    fun theStartsAnswerToASentEnrolIsShownWithoutAskingAgain() {
        val model = model()
        model.toHow()
        model.choose(CodeKind.SETUP_CODE)
        sync.idle()
        model.continueWithSetupCode()
        sync.idle()
        sync.server.unreachable = true
        model.signedByWater()
        sync.server.requests.clear()

        // Sync starts again with no network.
        val start = sync.newStart()
        val again = JoinViewModel(start, sync.parts, ScreenTestSync.WORK)
        sync.started(start)
        sync.idle()
        assertEquals(JoinStep.JOINING, again.screen.step)
        assertEquals(JoinLine.CouldNotReach, again.screen.line)
        assertTrue(again.screen.canTryAgain)
        assertEquals("only the start asked", 1, sync.server.requests.count { it.url.endsWith("/v1/heads") })
    }

    @Test
    fun theLinesToDeleteASetupCodeFollowTheStoredState() {
        val model = model()
        sync.store.update { it.copy(deleteSetupCode = listOf("https://old.example.org")) }
        sync.idle()
        assertEquals(listOf("https://old.example.org"), model.screen.deleteSetupCode)
        model.setupCodeDeleted("https://old.example.org")
        sync.idle()
        assertEquals(emptyList<String>(), model.screen.deleteSetupCode)
    }
}
