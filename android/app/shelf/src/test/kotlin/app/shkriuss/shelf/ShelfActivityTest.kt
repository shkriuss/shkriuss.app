package app.shkriuss.shelf

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.shelf.ItemContent
import app.shkriuss.feature.shelf.NO_PLACE
import app.shkriuss.feature.shelf.ShelfMessage
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
 * What the one activity of Shelf does itself when it leaves the screen,
 * turns and comes back (docs/apps/shelf/spec.md, "Deleting and the wipe",
 * and docs/security/crypto-design.md, "Keys in memory").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedShelfApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfActivityTest {
    private val test = ApplicationProvider.getApplicationContext<UnlockedShelfApp>().test
    private val snackbars = test.services.snackbars
    private val language: Locale = Locale.getDefault()

    @After
    fun putTheLanguageBack() = Locale.setDefault(language)

    private fun names(): List<String> = runBlocking { test.database.items().changedSince(0, 10).map { it.name } }

    private fun mayUseFileKeys(): Boolean = runBlocking { test.services.fileKeysUsable.first() }

    private fun addAndDeleteAnItem(): ShelfMessage = runBlocking {
        val repository = test.services.repository
        val id = repository.newItemId()
        repository.addItem(id, ItemContent("Drill", NO_PLACE, spot = "", pieces = 1, note = ""), emptyList())
        checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteItem(id)?.let(ShelfMessage::Deleted) })
    }

    @Test
    fun leavingTheScreenEndsTheUndoAndWipes() {
        ActivityScenario.launch(ShelfActivity::class.java).use { scenario ->
            assertEquals(addAndDeleteAnItem(), snackbars.current.value)
            assertEquals("Still there while the Undo is open", listOf("Drill"), names())
            scenario.moveToState(Lifecycle.State.CREATED)
            assertEquals(null, snackbars.current.value)
            runBlocking { withTimeout(5_000) { while (names() != listOf("")) delay(10) } }
        }
    }

    @Test
    fun aTurnOfThePhoneKeepsTheUndo() {
        ActivityScenario.launch(ShelfActivity::class.java).use { scenario ->
            val shown = addAndDeleteAnItem()
            scenario.recreate()
            Thread.sleep(300)
            assertEquals(shown, snackbars.current.value)
            assertEquals(listOf("Drill"), names())
        }
    }

    @Test
    fun theFileKeysAreUsedOnlyWhileShelfIsOnTheScreen() {
        assertFalse(mayUseFileKeys())
        ActivityScenario.launch(ShelfActivity::class.java).use { scenario ->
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
        ActivityScenario.launch(ShelfActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.CREATED)
            Locale.setDefault(Locale.FRANCE)
            scenario.moveToState(Lifecycle.State.STARTED)
            assertEquals(Locale.FRANCE, test.services.language.current.value)
        }
    }
}
