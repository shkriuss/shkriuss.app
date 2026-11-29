package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
