package app.shkriuss.photos

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.photos.PhotosMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the one activity of Photos does itself when it leaves the screen,
 * turns and comes back (docs/apps/photos/spec.md, "The trash", and
 * docs/security/crypto-design.md, "Keys in memory").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedPhotosApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosActivityTest {
    private val test = ApplicationProvider.getApplicationContext<UnlockedPhotosApp>().test
    private val snackbars = test.services.snackbars

    /** How many photos are not in the trash. */
    private fun shown(): Int = runBlocking { test.database.photos().shown() }.size

    private fun mayUseFileKeys(): Boolean = runBlocking { test.services.fileKeysUsable.first() }

    private fun addAPhotoAndTrashIt(): PhotosMessage = runBlocking {
        val id = test.addPhoto()
        checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = null) { test.services.repository.moveToTrash(listOf(id))?.let(PhotosMessage::Trashed) })
    }

    @Test
    fun leavingTheScreenEndsTheUndo() {
        ActivityScenario.launch(PhotosActivity::class.java).use { scenario ->
            assertEquals(addAPhotoAndTrashIt(), snackbars.current.value)
            scenario.moveToState(Lifecycle.State.CREATED)
            assertEquals(null, snackbars.current.value)
            assertEquals("It stays in the trash", 0, shown())
        }
    }

    @Test
    fun aTurnOfThePhoneKeepsTheUndo() {
        ActivityScenario.launch(PhotosActivity::class.java).use { scenario ->
            val shown = addAPhotoAndTrashIt()
            scenario.recreate()
            assertEquals(shown, snackbars.current.value)
        }
    }

    @Test
    fun theFileKeysAreUsedOnlyWhilePhotosIsOnTheScreen() {
        assertFalse(mayUseFileKeys())
        ActivityScenario.launch(PhotosActivity::class.java).use { scenario ->
            assertTrue(mayUseFileKeys())
            scenario.recreate()
            assertTrue("After a turn of the phone", mayUseFileKeys())
            scenario.moveToState(Lifecycle.State.CREATED)
            assertFalse(mayUseFileKeys())
            scenario.moveToState(Lifecycle.State.STARTED)
            assertTrue(mayUseFileKeys())
        }
        assertFalse(mayUseFileKeys())
    }
}
