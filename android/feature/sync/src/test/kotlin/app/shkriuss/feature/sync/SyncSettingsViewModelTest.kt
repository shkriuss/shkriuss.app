package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.util.concurrent.Executor
import kotlinx.coroutines.asCoroutineDispatcher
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

/** Sync's Settings (docs/apps/sync/spec.md, "Settings"): the setting, the server, and **Close the server**. */
@RunWith(RobolectricTestRunner::class)
class SyncSettingsViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val sync by lazy { ScreenTestSync(temporary.newFolder()) }

    private fun model() = SyncSettingsViewModel(sync.services, ScreenTestSync.WORK)

    @Test
    fun filesOnMobileDataIsOffAtFirstAndStored() {
        val model = model()
        assertFalse(model.state.value.filesOnMobile)
        model.setFilesOnMobile(true)
        sync.idle()
        assertTrue(sync.store.now().filesOnMobile)
        assertTrue(model.state.value.filesOnMobile)
        sync.preferences.failWrites = true
        model.setFilesOnMobile(false)
        sync.idle()
        assertEquals(SettingsMessage.NOT_SAVED, model.state.value.message)
        assertTrue(sync.store.now().filesOnMobile)
    }

    @Test
    fun aStoppedPhoneSendsNoClose() {
        sync.joined()
        val model = model()
        sync.idle()
        // A run found this phone removed while the question of a close showed.
        sync.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        model.close()
        sync.idle()
        assertFalse(sync.server.paths().contains("/v1/account/delete"))
        assertFalse(sync.store.now().closing)
    }

    @Test
    fun aCloseGoesOnlyToTheJoinItWasConfirmedIn() {
        sync.joined()
        // The close waits for the work thread, as on a busy phone.
        val queued = ArrayDeque<Runnable>()
        val model = SyncSettingsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher())
        sync.idle()
        model.close()
        // Before it goes, the phone left and joined again, with a new device key: another join.
        sync.joined()
        queued.removeFirst().run()
        sync.idle()
        assertFalse(sync.server.paths().contains("/v1/account/delete"))
        assertFalse(sync.store.now().closing)
        assertFalse(model.state.value.closing)
    }

    @Test
    fun twoQuickTapsOfFilesOnMobileStoreTheLast() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = SyncSettingsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher())
        sync.idle()
        model.setFilesOnMobile(true)
        model.setFilesOnMobile(false)
        // The work thread runs the later write first whenever it can.
        while (true) {
            sync.idle()
            if (queued.isEmpty()) break
            queued.removeLast().run()
        }
        assertFalse(sync.store.now().filesOnMobile)
        assertFalse(model.state.value.filesOnMobile)
    }

    @Test
    fun aSecondTapBeforeTheFirstWriteEndsTurnsTheSettingBack() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = SyncSettingsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher())
        sync.idle()
        // The switch sends the opposite of what it shows. The first write waits for the work thread.
        model.setFilesOnMobile(!model.state.value.filesOnMobile)
        sync.idle()
        assertTrue("the switch shows the tap at once", model.state.value.filesOnMobile)
        model.setFilesOnMobile(!model.state.value.filesOnMobile)
        while (true) {
            sync.idle()
            if (queued.isEmpty()) break
            queued.removeFirst().run()
        }
        assertFalse(sync.store.now().filesOnMobile)
        assertFalse(model.state.value.filesOnMobile)
    }

    @Test
    fun aConfirmedCloseGoesAlsoWhenTheScreenIsLeftAtOnce() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val work = Executor { queued += it }.asCoroutineDispatcher()
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer { SyncSettingsViewModel(sync.services, work) } }
        val model = ViewModelProvider(store, factory)[SyncSettingsViewModel::class.java]
        sync.idle()
        model.close()
        // The user leaves Settings before the work thread runs the close: the screen's models are cleared.
        store.clear()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(sync.server.paths().contains("/v1/account/delete"))
    }

    @Test
    fun aTapOfTheSettingIsStoredAlsoWhenTheScreenIsLeftAtOnce() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val work = Executor { queued += it }.asCoroutineDispatcher()
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer { SyncSettingsViewModel(sync.services, work) } }
        val model = ViewModelProvider(store, factory)[SyncSettingsViewModel::class.java]
        sync.idle()
        model.setFilesOnMobile(true)
        // The user leaves Settings before the work thread writes the setting: the screen's models are cleared.
        store.clear()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(sync.store.now().filesOnMobile)
    }

    @Test
    fun onlyAJoinedPhoneCanCloseItsServer() {
        val model = model()
        sync.idle()
        assertNull(model.state.value.address)
        assertFalse(model.state.value.canClose)
        sync.joined()
        sync.idle()
        assertEquals("sync.example.workers.dev", model.state.value.address)
        assertTrue(model.state.value.canClose)
    }

    @Test
    fun aCloseThatGotNoAnswerShowsThatItWaitsUntilItIsCancelled() {
        sync.joined()
        val model = model()
        sync.idle()
        assertFalse(model.state.value.closeWaits)
        sync.server.unreachable = true
        model.close()
        sync.idle()
        assertTrue(model.state.value.closeWaits)
        assertTrue("Close the server can be asked for again at once", model.state.value.canClose)

        model.cancelClose()
        sync.idle()
        assertFalse(model.state.value.closeWaits)
        assertFalse(model.state.value.cancelling)
        assertNull("only the close said that the server did not answer", model.state.value.message.takeIf { it != SettingsMessage.UNREACHABLE })
        // The server can be reached again. No start and no run closes it.
        sync.server.unreachable = false
        sync.server.requests.clear()
        sync.started(sync.newStart())
        assertEquals(RunEnd.WORKED, runBlocking { sync.services.run.run(asked = true) })
        assertFalse(sync.server.paths().contains("/v1/account/delete"))
        assertEquals(ServerState.IN_USE, sync.server.serverState)
        assertEquals(Stage.JOINED, sync.store.now().stage)
    }

    @Test
    fun aCloseThatTheDaysLimitRefusedShowsThatItWaits() {
        sync.joined()
        val model = model()
        sync.server.answerNext("/v1/account/delete", HttpResult.Answer(SyncServer.DAY_REQUESTS_STATUS, ByteArray(0)))
        model.close()
        sync.idle()
        // Apps shows the day's limit, and no message shows here.
        assertNull(model.state.value.message)
        assertTrue(model.state.value.closeWaits)
    }

    @Test
    fun aCloseWaitsAlsoWhileAVersionStopHolds() {
        sync.joined()
        val model = model()
        // The end of the stop sends the close again, so its Cancel must be there.
        sync.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.UPDATE_SERVER, closing = true) }
        sync.idle()
        assertTrue(model.state.value.closeWaits)
        assertFalse(model.state.value.canClose)
        model.cancelClose()
        sync.idle()
        assertFalse(sync.store.now().closing)
        assertFalse(model.state.value.closeWaits)
        // After any other stop nothing sends it again.
        sync.store.update { it.copy(stop = Stop.REMOVED, closing = true) }
        sync.idle()
        assertFalse(model.state.value.closeWaits)
    }

    @Test
    fun aCancelCannotUndoACloseThatArrived() {
        sync.joined()
        val model = model()
        // The server closed, and its answer was lost.
        sync.server.unreachable = true
        model.close()
        sync.idle()
        sync.server.unreachable = false
        sync.server.serverState = ServerState.CLOSED
        model.cancelClose()
        sync.idle()
        assertFalse(sync.store.now().closing)
        assertEquals(RunEnd.ENDED, runBlocking { sync.services.run.run(asked = true) })
        assertEquals("Apps says that the server was closed", Stop.CLOSED, sync.store.now().stop)
        assertFalse(model.state.value.closeWaits)
    }

    @Test
    fun aCancelThatCannotBeStoredSaysSoAndTheCloseStillWaits() {
        sync.joined()
        sync.store.update { it.copy(closing = true) }
        val model = model()
        sync.preferences.failWrites = true
        model.cancelClose()
        sync.idle()
        assertEquals(SettingsMessage.NOT_SAVED, model.state.value.message)
        assertTrue(model.state.value.closeWaits)
        assertFalse(model.state.value.cancelling)
    }

    @Test
    fun aCloseOnItsWayDoesNotShowAsWaiting() {
        sync.joined()
        val queued = ArrayDeque<Runnable>()
        val model = SyncSettingsViewModel(sync.services, Executor { queued += it }.asCoroutineDispatcher())
        sync.idle()
        var shownMeanwhile: SettingsScreen? = null
        sync.server.onRequest = { path ->
            if (path == "/v1/account/delete") {
                sync.idle()
                shownMeanwhile = model.state.value
            }
        }
        model.close()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        sync.idle()
        assertTrue(shownMeanwhile!!.closing)
        assertFalse(shownMeanwhile.closeWaits)
    }

    @Test
    fun aCloseThatEndsStopsSyncAndKeepsItsDialog() {
        sync.joined()
        val model = model()
        sync.server.unreachable = true
        model.close()
        sync.idle()
        assertEquals(SettingsMessage.UNREACHABLE, model.state.value.message)
        assertEquals(Stage.JOINED, sync.store.now().stage)
        sync.server.unreachable = false
        model.close()
        sync.idle()
        assertEquals(Stop.CLOSED, sync.store.now().stop)
        assertTrue(sync.store.now().closing)
        assertFalse(model.state.value.closing)
    }
}
