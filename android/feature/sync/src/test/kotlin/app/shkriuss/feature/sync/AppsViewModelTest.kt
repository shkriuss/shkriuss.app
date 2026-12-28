package app.shkriuss.feature.sync

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.sync.ComparisonState
import app.shkriuss.core.sync.Refusal
import app.shkriuss.core.sync.SendBlock
import app.shkriuss.core.sync.SyncCounts
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncStatus
import app.shkriuss.feature.sync.ui.SyncModels
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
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

/**
 * Apps (docs/apps/sync/spec.md, "Apps" and "Problems"): the device line,
 * each row's first line in the spec's order, its counts, **Sync now**,
 * **Compare** and the dialog of a close that ended.
 */
@RunWith(RobolectricTestRunner::class)
class AppsViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val water = FakeDataApp("water")
    private val notes = FakeDataApp("notes")
    private val sync by lazy { ScreenTestSync(temporary.newFolder(), FakeCouriers(water, notes)) }

    private fun model() = AppsViewModel(sync.services, ScreenTestSync.WORK) { awaitCancellation() }

    private val app = CourierApp("app.shkriuss.water", "Water", AppName.of("water"))

    private fun status(
        on: Boolean = true,
        canSync: Boolean = true,
        version: Int = 1,
        comparison: ComparisonState = ComparisonState.NONE,
        changes: Boolean = false,
        streams: Boolean = false,
        block: SendBlock = SendBlock.NONE,
        counts: SyncCounts = SyncCounts(0, 0, 0, 0, 0, 0, 0),
    ) = SyncStatus(version, 1, on, canSync, null, 0, 0, null, comparison, changes, false, streams, false, block, counts)

    private fun lineOf(answer: CourierAnswer<SyncStatus>?, state: SyncState = SyncState(), progress: RunProgress? = null, metered: Boolean = false) =
        AppsViewModel.rowOf(app, answer, state, progress, metered, 0).line

    @Test
    fun eachRowSaysTheFirstLineThatApplies() {
        assertEquals(AppLine.UpdateBoth, lineOf(CourierAnswer.Refused(Refusal.UPDATE)))
        assertEquals(AppLine.UpdateBoth, lineOf(CourierAnswer.Done(status(version = 2))))
        assertEquals(AppLine.NoAnswer, lineOf(CourierAnswer.NoAnswer))
        val wasOn = SyncState().withApp("water") { it.copy(on = true) }
        assertEquals(AppLine.OpenOnce, lineOf(CourierAnswer.NoAnswer, wasOn))
        assertEquals(AppLine.Off, lineOf(CourierAnswer.Refused(Refusal.OFF)))
        assertEquals(AppLine.Off, lineOf(CourierAnswer.Done(status(on = false))))
        assertEquals(AppLine.CannotUseKeys, lineOf(CourierAnswer.Refused(Refusal.NOT_NOW)))
        assertEquals(AppLine.CannotUseKeys, lineOf(CourierAnswer.Done(status(canSync = false))))
        assertEquals(AppLine.Blocked(SendBlock.ENTER_THE_NEW_RECOVERY_KEY), lineOf(CourierAnswer.Done(status(block = SendBlock.ENTER_THE_NEW_RECOVERY_KEY))))
        val sending = RunProgress("water", RunStep.SENDING_FILES, 120_000_000, 1_200_000_000)
        assertEquals(AppLine.Running(RunStep.SENDING_FILES, 120_000_000, 1_200_000_000), lineOf(CourierAnswer.Done(status(changes = true)), progress = sending))
        assertEquals("a run serves it: it answered the run", AppLine.Running(RunStep.SENDING_FILES, 120_000_000, 1_200_000_000), lineOf(CourierAnswer.NoAnswer, progress = sending))
        val leftForOneItem = SyncState().withApp("water") { it.copy(failed = 1) }
        assertEquals(AppLine.ItemFailed, lineOf(CourierAnswer.Done(status(changes = true, streams = true)), leftForOneItem, metered = true))
        assertEquals(AppLine.Off, lineOf(CourierAnswer.Done(status(on = false)), leftForOneItem))
        assertEquals(AppLine.Running(RunStep.SENDING_FILES, 120_000_000, 1_200_000_000), lineOf(CourierAnswer.Done(status(changes = true)), leftForOneItem, sending))
        assertEquals(AppLine.FilesWaitForWifi, lineOf(CourierAnswer.Done(status(streams = true)), metered = true))
        assertEquals(AppLine.HasFiles, lineOf(CourierAnswer.Done(status(streams = true)), SyncState(filesOnMobile = true), metered = true))
        val waits = SyncState(dayWait = DayWait.COMPARISONS, dayWaitUntil = SyncRun.DAY_MILLIS)
        assertEquals(AppLine.ComparisonWaits(SyncRun.DAY_MILLIS), lineOf(CourierAnswer.Done(status(comparison = ComparisonState.SENDING)), waits))
        assertEquals(AppLine.Comparing, lineOf(CourierAnswer.Done(status(comparison = ComparisonState.FETCHING))))
        assertEquals(AppLine.HasChanges, lineOf(CourierAnswer.Done(status(changes = true, streams = true))))
        assertEquals(AppLine.UpToDate, lineOf(CourierAnswer.Done(status())))
        assertNull("not asked: no line", lineOf(null))
    }

    @Test
    fun aRowCountsWhatItSkippedDidNotSendAndDidNotMatch() {
        val joined = SyncState(stage = Stage.JOINED)
        val row = AppsViewModel.rowOf(app, CourierAnswer.Done(status(counts = SyncCounts(1, 2, 3, 6, 2, 1, 1))), joined, null, false, 0)
        assertEquals(12, row.skipped)
        assertEquals(3, row.notSent)
        assertEquals(1, row.filesMismatched)
        assertTrue(row.canCompare)
        assertFalse(AppsViewModel.rowOf(app, CourierAnswer.Done(status(comparison = ComparisonState.FETCHING)), joined, null, false, 0).canCompare)
        assertFalse(AppsViewModel.rowOf(app, CourierAnswer.Done(status(on = false)), joined, null, false, 0).canCompare)
        val stopped = SyncState(stage = Stage.STOPPED, stop = Stop.REMOVED)
        assertFalse("a stopped phone serves no comparison", AppsViewModel.rowOf(app, CourierAnswer.Done(status()), stopped, null, false, 0).canCompare)
    }

    @Test
    fun theRowsAreTheDataAppsByNameWithWhatTheirStatusSays() {
        sync.joined()
        water.toSend += byteArrayOf(1) to byteArrayOf(2)
        notes.on = false
        val model = model()
        model.refresh()
        sync.idle()
        val rows = model.state.value.rows!!
        assertEquals(listOf("Notes", "Water"), rows.map { it.app.label })
        assertEquals(AppLine.Off, rows[0].line)
        assertEquals(AppLine.HasChanges, rows[1].line)
        assertTrue("a status call on the phone, with no network", sync.server.requests.isEmpty())
    }

    @Test
    fun noAnswerAfterAStatusThatSaidSyncIsOnAsksToOpenTheApp() {
        sync.joined()
        val model = model()
        model.refresh()
        sync.idle()
        assertEquals(AppLine.UpToDate, model.state.value.rows!!.single { it.app == water.app }.line)
        water.answers = false
        model.refresh()
        sync.idle()
        assertEquals(AppLine.OpenOnce, model.state.value.rows!!.single { it.app == water.app }.line)
    }

    @Test
    fun aRunThatServesAnAppShowsOverAStatusThatSaidOtherwise() {
        // A poke started a run before Apps asked again: the run's answers are the newer ones.
        val sending = RunProgress("water", RunStep.SENDING_FILES, 120_000_000, 1_200_000_000)
        val running = AppLine.Running(RunStep.SENDING_FILES, 120_000_000, 1_200_000_000)
        assertEquals(running, lineOf(CourierAnswer.Done(status(on = false)), progress = sending))
        assertEquals(running, lineOf(CourierAnswer.Done(status(canSync = false)), progress = sending))
        assertEquals(running, lineOf(CourierAnswer.Done(status(version = 2)), progress = sending))
        assertEquals(running, lineOf(CourierAnswer.Refused(Refusal.OFF), progress = sending))
        assertEquals(running, lineOf(CourierAnswer.Refused(Refusal.NOT_NOW), progress = sending))
        assertEquals(running, lineOf(CourierAnswer.Refused(Refusal.UPDATE), progress = sending))
        assertEquals(
            "byte 58 comes before a run, as the spec orders them",
            AppLine.Blocked(SendBlock.ENTER_THE_NEW_RECOVERY_KEY),
            lineOf(CourierAnswer.Done(status(block = SendBlock.ENTER_THE_NEW_RECOVERY_KEY)), progress = sending),
        )
    }

    @Test
    fun whatAnAppSaidOfSyncBeingOnDoesNotOutliveItsJoin() {
        sync.joined()
        val model = model()
        model.refresh()
        sync.idle()
        assertEquals(AppLine.UpToDate, model.state.value.rows!!.single { it.app == water.app }.line)
        // Leave, and a join to another server, which Apps asks when it opens after the join steps; Water does not answer there.
        water.answers = false
        sync.store.update { it.copy(serverId = SyncId(ByteArray(16) { 7 }), deviceId = SyncId(ByteArray(16) { 8 })) }
        model.refresh()
        sync.idle()
        assertEquals(AppLine.NoAnswer, model.state.value.rows!!.single { it.app == water.app }.line)
    }

    @Test
    fun aStatusAskedInAnEarlierJoinIsDropped() {
        sync.joined()
        val model = model()
        // Leave and a new join, while Water's answer to status is on its way: the answer is of the join before.
        // Water does not answer in the new join, which Apps asks when it opens after the join steps.
        water.onStatus = {
            sync.store.update { it.copy(serverId = SyncId(ByteArray(16) { 7 }), deviceId = SyncId(ByteArray(16) { 8 })) }
            water.answers = false
        }
        model.refresh()
        sync.idle()
        assertNull("the answer of the join before is dropped: the row has its name only", model.state.value.rows!!.single { it.app == water.app }.line)
        model.refresh()
        sync.idle()
        assertEquals("the earlier join's 'sync is on' does not count", AppLine.NoAnswer, model.state.value.rows!!.single { it.app == water.app }.line)
    }

    @Test
    fun theAnswersOfAnEarlierJoinAreNotShownInANewOne() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = AppsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { awaitCancellation() }
        model.refresh()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(model.state.value.rows!!.single { it.app == water.app }.canCompare)
        // Leave, and a join to another server: Apps opens again and asks the apps, which waits on the queue.
        sync.store.update { it.copy(serverId = SyncId(ByteArray(16) { 7 }), deviceId = SyncId(ByteArray(16) { 8 })) }
        model.refresh()
        sync.idle()
        val row = model.state.value.rows!!.single { it.app == water.app }
        assertNull("not asked in this join yet: its name only", row.line)
        assertFalse(row.canCompare)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(AppLine.UpToDate, model.state.value.rows!!.single { it.app == water.app }.line)
    }

    @Test
    fun anAppThatFailsTheCheckOfItsCertificateIsNamedByItsAppName() {
        sync.joined()
        // Another app under the suite's name of Tasks, which calls itself Water.
        sync.couriers.signedOtherwise = listOf(CourierApp("app.shkriuss.tasks", "Water", AppName.of("tasks")))
        val model = model()
        model.refresh()
        sync.idle()
        val rows = model.state.value.rows!!
        assertEquals("named by its app name", "Tasks", rows.single { it.app.packageName == "app.shkriuss.tasks" }.app.label)
        assertEquals("one Water", 1, rows.count { it.app.label == "Water" })
    }

    @Test
    fun appsSaysSyncingWhileARunGoesAndSyncNowDoesNothing() {
        sync.joined()
        val model = model()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        sync.server.onRequest = {
            reached.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val run = thread { runBlocking { sync.services.run.run(asked = false) } }
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        sync.idle()
        assertEquals(DeviceLine.Syncing, model.state.value.device)
        assertTrue(model.state.value.running)
        val asked = sync.scheduler.soon.size
        model.syncNow()
        sync.idle()
        assertEquals("one run: the button does nothing while a run goes", asked, sync.scheduler.soon.size)
        release.countDown()
        run.join()
        sync.idle()
    }

    @Test
    fun anAppThatFailsTheCheckOfItsCertificateIsListedAndNeitherCalledNorOpened() {
        sync.joined()
        val other = CourierApp("app.shkriuss.tasks", "Tasks", AppName.of("tasks"))
        sync.couriers.signedOtherwise = listOf(other)
        val model = model()
        model.refresh()
        sync.idle()
        val row = model.state.value.rows!!.single { it.app.packageName == other.packageName }
        assertEquals(AppLine.UpdateBoth, row.line)
        assertFalse("not opened from Sync", row.passed)
        assertFalse(row.canCompare)
        assertTrue(model.state.value.rows!!.single { it.app == water.app }.passed)
    }

    @Test
    fun theDeviceLineSaysAProblemFirstThenWhetherItSynced() {
        val model = model()
        sync.joined()
        sync.idle()
        assertEquals(DeviceLine.NotSynced, model.state.value.device)
        sync.store.update { it.copy(syncedAt = 5) }
        sync.idle()
        assertEquals(DeviceLine.Synced(5), model.state.value.device)
        sync.store.update { it.copy(fault = true) }
        sync.idle()
        assertEquals(DeviceLine.Problem(SyncProblem.FAULT), model.state.value.device)
    }

    @Test
    fun syncNowSaysWhenAndroidRefusedTheRun() {
        sync.joined()
        val model = model()
        model.syncNow()
        sync.idle()
        assertEquals(listOf(true), sync.scheduler.soon)
        assertFalse(model.state.value.runRefused)
        sync.scheduler.refuse = true
        model.syncNow()
        sync.idle()
        assertTrue(model.state.value.runRefused)
    }

    @Test
    fun aRunThatGoesTakesBackTheRefusalOfSyncNow() {
        sync.joined()
        val model = model()
        sync.scheduler.refuse = true
        model.syncNow()
        sync.idle()
        assertTrue(model.state.value.runRefused)
        // The periodic job starts a run later. Its first request waits, so the test sees Apps while it goes.
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        sync.server.onRequest = {
            reached.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val run = thread { runBlocking { sync.services.run.run(asked = false) } }
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        sync.idle()
        assertTrue(model.state.value.running)
        assertFalse("a run goes: Android took it", model.state.value.runRefused)
        release.countDown()
        run.join()
        sync.idle()
        assertFalse(model.state.value.runRefused)
    }

    @Test
    fun aCompareThatAsksForNoRunKeepsTheRefusalOfSyncNow() {
        sync.joined()
        val model = model()
        model.refresh()
        sync.idle()
        sync.scheduler.refuse = true
        model.syncNow()
        sync.idle()
        assertTrue(model.state.value.runRefused)
        // The app gives no answer to compare: no run is asked for, so Android's refusal still stands.
        water.failCalls += "compare"
        val asked = sync.scheduler.soon.size
        model.compare(water.app)
        sync.idle()
        assertEquals("no run asked for", asked, sync.scheduler.soon.size)
        assertTrue(model.state.value.runRefused)
    }

    @Test
    fun compareIsNotOfferedWhileARunComparesTheApp() {
        val joined = SyncState(stage = Stage.JOINED)
        fun canCompare(progress: RunProgress?) = AppsViewModel.rowOf(app, CourierAnswer.Done(status()), joined, progress, false, 0).canCompare
        assertTrue(canCompare(null))
        assertTrue(canCompare(RunProgress("water", RunStep.FETCHING)))
        assertFalse("a run compares it, over a status from before", canCompare(RunProgress("water", RunStep.COMPARING)))
    }

    @Test
    fun syncNowAsksForNoRunOnceSyncStopped() {
        sync.joined()
        sync.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        val model = model()
        model.syncNow()
        sync.idle()
        assertEquals("the stop cancelled the jobs, and none comes back", emptyList<Boolean>(), sync.scheduler.soon)
        assertFalse(model.state.value.runRefused)
    }

    @Test
    fun tryAgainAsksForNoRunOnceSyncStopped() {
        sync.joined()
        // A request found this phone removed after the press of Try again, before its call went.
        sync.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        val model = model()
        model.tryAgain()
        sync.idle()
        assertEquals("the stop cancelled the jobs, and none comes back", emptyList<Boolean>(), sync.scheduler.soon)
        assertFalse(model.state.value.runRefused)
    }

    @Test
    fun anAppReplacedSinceItWasListedIsNotCalled() {
        sync.joined()
        val model = model()
        model.refresh()
        sync.idle()
        val calls = water.calls.size
        // Water is replaced by an app of the same name, signed otherwise, after Apps listed it.
        sync.couriers.replaced += water.app
        model.compare(water.app)
        sync.idle()
        assertEquals("neither compare nor status", calls, water.calls.size)
        assertEquals("no run asked for", emptyList<Boolean>(), sync.scheduler.soon)
    }

    @Test
    fun syncNowThatAStopOvertookAsksForNoRun() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = AppsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { awaitCancellation() }
        model.syncNow()
        // A request finds this phone removed before the work thread asks Android.
        sync.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(emptyList<Boolean>(), sync.scheduler.soon)
        assertFalse(model.state.value.runRefused)
    }

    @Test
    fun compareCallsTheAppThenAsksForARun() {
        sync.joined()
        val model = model()
        model.refresh()
        sync.idle()
        model.compare(water.app)
        sync.idle()
        assertTrue(water.calls.contains("compare"))
        assertEquals(listOf(true), sync.scheduler.soon)
        val row = model.state.value.rows!!.single { it.app == water.app }
        assertEquals(AppLine.Comparing, row.line)
        assertFalse("not offered while a comparison runs", row.canCompare)
    }

    @Test
    fun theRunThatCompareAsksForServesTheAppAlsoWhenNothingElseChanged() {
        sync.joined()
        // The day's first run served every app, and nothing changed since.
        runBlocking { sync.services.run.run(asked = false) }
        val model = model()
        model.refresh()
        sync.idle()
        model.compare(water.app)
        sync.idle()
        water.calls.clear()
        runBlocking { sync.services.run.run(asked = true) }
        assertTrue("the run serves Water", water.calls.contains("status"))
    }

    @Test
    fun aCompareWhoseMarkCannotBeSavedStillStartsAndAsksForARun() {
        sync.joined()
        // A full disk: Sync's preferences take no write.
        sync.preferences.failWrites = true
        assertEquals(CompareResult.STARTED, sync.services.compare(water.app))
        assertTrue(water.calls.contains("compare"))
        assertEquals(listOf(true), sync.scheduler.soon)
    }

    @Test
    fun compareTwiceCallsTheAppOnce() {
        sync.joined()
        // The call waits until the test lets it go, as for a slow app.
        val queued = ArrayDeque<Runnable>()
        val model = AppsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { awaitCancellation() }
        model.refresh()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        model.compare(water.app)
        assertFalse("not offered while its compare goes", model.state.value.rows!!.single { it.app == water.app }.canCompare)
        model.compare(water.app)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(1, water.calls.count { it == "compare" })
        assertEquals(listOf(true), sync.scheduler.soon)
    }

    @Test
    fun aStatusAnswerOlderThanACompareIsDropped() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = AppsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { awaitCancellation() }
        model.refresh()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(model.state.value.rows!!.single { it.app == water.app }.canCompare)
        // Apps comes to the front again. Water's answer is on its way when the user presses Compare on the row shown,
        // and the compare and the status after it end first.
        water.afterStatus = {
            model.compare(water.app)
            queued.removeFirst().run()
        }
        model.refresh()
        queued.removeFirst().run()
        sync.idle()
        assertEquals(1, water.calls.count { it == "compare" })
        val row = model.state.value.rows!!.single { it.app == water.app }
        assertEquals("the older answer is dropped", AppLine.Comparing, row.line)
        assertFalse("not offered while the comparison runs", row.canCompare)
    }

    @Test
    fun aCompareThatAStopOvertookReachesNoApp() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = AppsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher()) { awaitCancellation() }
        model.refresh()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        model.compare(water.app)
        // A run finds this phone removed before the call goes.
        sync.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertEquals(0, water.calls.count { it == "compare" })
        assertEquals("no run asked for", emptyList<Boolean>(), sync.scheduler.soon)
    }

    @Test
    fun aCompareAnsweredAfterANewJoinAsksForNoRunOfThatJoin() {
        sync.joined()
        val model = model()
        model.refresh()
        sync.idle()
        // While Water takes the compare, the phone leaves and joins another server, as another device.
        water.onCompare = { sync.joined() }
        model.compare(water.app)
        sync.idle()
        assertEquals(1, water.calls.count { it == "compare" })
        assertEquals("no run for the new join", emptyList<Boolean>(), sync.scheduler.soon)
        assertFalse(model.state.value.runRefused)
    }

    @Test
    fun theDialogOfACloseShowsOnlyOnceTheCloseEnded() {
        val joined = SyncState(stage = Stage.JOINED, closing = true)
        assertFalse("a close that got no answer has not ended", SyncModels.closeEnded(joined))
        assertTrue(SyncModels.closeEnded(SyncState(stage = Stage.STOPPED, stop = Stop.CLOSED, closing = true)))
        assertTrue("after Join another server", SyncModels.closeEnded(SyncState(closing = true)))
        assertFalse(SyncModels.closeEnded(SyncState(stage = Stage.STOPPED, stop = Stop.CLOSED)))
        assertFalse(SyncModels.closeEnded(SyncState(stage = Stage.STOPPED, stop = Stop.REMOVED, closing = true)))
    }
}
