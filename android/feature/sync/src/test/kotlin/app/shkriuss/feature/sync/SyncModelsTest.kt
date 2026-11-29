package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import app.shkriuss.feature.sync.ui.SyncModels
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The ViewModels of Sync's screens as the activity gets them: kept through a
 * new configuration, in the activity's store, and made anew in a new process.
 */
@RunWith(RobolectricTestRunner::class)
class SyncModelsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val sync by lazy { ScreenTestSync(temporary.newFolder()) }

    private fun owner(store: ViewModelStore) = object : ViewModelStoreOwner {
        override val viewModelStore = store
    }

    @Test
    fun theMarkOfARelaunchLivesInMemoryOnly() {
        val store = ViewModelStore()
        SyncModels(owner(store), sync.services, sync.parts).relaunch.newConfiguration = true
        assertTrue(
            "the same store, as through a new configuration",
            SyncModels(owner(store), sync.services, sync.parts).relaunch.newConfiguration,
        )
        // After Android ended Sync, the saved state comes back, but not the store: the code is taken back.
        assertFalse(
            "a new process starts with no mark",
            SyncModels(owner(ViewModelStore()), sync.services, sync.parts).relaunch.newConfiguration,
        )
    }
}
