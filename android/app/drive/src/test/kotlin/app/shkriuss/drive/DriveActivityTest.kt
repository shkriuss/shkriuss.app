package app.shkriuss.drive

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.drive.DriveMessage
import app.shkriuss.feature.drive.FIRST_LEVEL
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the one activity of Drive does itself when it leaves the screen,
 * turns and comes back (docs/apps/drive/spec.md, "The trash", and
 * docs/security/crypto-design.md, "Keys in memory").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedDriveApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriveActivityTest {
    private val test = ApplicationProvider.getApplicationContext<UnlockedDriveApp>().test
    private val snackbars = test.services.snackbars
    private val language: Locale = Locale.getDefault()

    @After
    fun putTheLanguageBack() = Locale.setDefault(language)

    /** The names of the folders that are not in the trash. */
    private fun names(): List<String> = runBlocking { test.database.folders().live().filter { it.trashedAt == null }.map { it.name } }

    private fun mayUseFileKeys(): Boolean = runBlocking { test.services.fileKeysUsable.first() }

    private fun makeAFolderAndTrashIt(): DriveMessage = runBlocking {
        val repository = test.services.repository
        repository.addFolder(FIRST_LEVEL, "Trips")
        val id = test.database.folders().live().single().id
        checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = null) { repository.moveToTrash(listOf(id))?.let(DriveMessage::Trashed) })
    }

    @Test
    fun leavingTheScreenEndsTheUndo() {
        ActivityScenario.launch(DriveActivity::class.java).use { scenario ->
            assertEquals(makeAFolderAndTrashIt(), snackbars.current.value)
            scenario.moveToState(Lifecycle.State.CREATED)
            assertEquals(null, snackbars.current.value)
            assertEquals("It stays in the trash", emptyList<String>(), names())
        }
    }

    @Test
    fun aTurnOfThePhoneKeepsTheUndo() {
        ActivityScenario.launch(DriveActivity::class.java).use { scenario ->
            val shown = makeAFolderAndTrashIt()
            scenario.recreate()
            assertEquals(shown, snackbars.current.value)
        }
    }

    @Test
    fun theFileKeysAreUsedOnlyWhileDriveIsOnTheScreen() {
        assertFalse(mayUseFileKeys())
        ActivityScenario.launch(DriveActivity::class.java).use { scenario ->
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

    @Test
    fun whenItComesBackItKnowsTheLanguageOfThePhone() {
        ActivityScenario.launch(DriveActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.CREATED)
            Locale.setDefault(Locale.FRANCE)
            scenario.moveToState(Lifecycle.State.STARTED)
            assertEquals(Locale.FRANCE, test.services.language.current.value)
        }
    }
}
