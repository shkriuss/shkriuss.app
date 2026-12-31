package app.shkriuss.shelf

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.shelf.ItemContent
import app.shkriuss.feature.shelf.ItemFormViewModel
import app.shkriuss.feature.shelf.NO_PLACE
import app.shkriuss.feature.shelf.PlaceViewModel
import app.shkriuss.feature.shelf.ShelfMessage
import java.util.Locale
import kotlinx.coroutines.cancel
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
    private val test: TestShelf = testApp.test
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

    /** Shelf, started by another app that sends [extras] along. */
    private fun startedWith(extras: Bundle): ActivityScenario<ShelfActivity> = ActivityScenario.launch(
        Intent(ApplicationProvider.getApplicationContext(), ShelfActivity::class.java).putExtras(extras),
    )

    @Test
    fun whatAnotherAppSendsAlongDoesNotCloseShelf() {
        val ofTheWrongKind = Bundle().apply { listOf("openPlace", "itemForm").forEach { putInt(it, 1) } }
        startedWith(ofTheWrongKind).use { scenario -> assertEquals(Lifecycle.State.RESUMED, scenario.state) }
    }

    @Test
    fun whatAnotherAppSendsAlongOpensNoPlaceAndNoForm() {
        val asShelfKeepsThem = Bundle().apply {
            putString("openPlace", NO_PLACE)
            putBundle("itemForm", aKeptForm())
        }
        startedWith(asShelfKeepsThem).use { scenario ->
            scenario.onActivity { activity ->
                val models = ViewModelProvider(activity)
                assertEquals("The form", null, models[ItemFormViewModel::class.java].state.value.form)
                assertEquals("The open place", null, models[PlaceViewModel::class.java].state.value)
                assertTrue("No ViewModel gets any of it", activity.defaultViewModelCreationExtras[DEFAULT_ARGS_KEY]?.isEmpty != false)
            }
        }
    }

    /** The form of a new item, filled in, as Shelf itself lets Android keep it. The next test holds it to that. */
    private fun aKeptForm(): Bundle {
        val fields = Bundle().apply {
            putString("name", "Not mine")
            putString("place", NO_PLACE)
            putString("spot", "")
            putString("pieces", "1")
            putString("note", "")
        }
        return Bundle().apply {
            putBundle("first", fields)
            putBundle("fields", fields)
        }
    }

    /** Without this, the test before it could send something that Shelf no longer reads. */
    @Test
    fun theFormThatAnotherAppSendsIsOneThatShelfWouldRead() {
        val services = test.services
        val model = ItemFormViewModel(
            services.repository,
            services.adds,
            services.camera,
            services.reader,
            snackbars,
            services.language,
            SavedStateHandle(mapOf("itemForm" to aKeptForm())),
            services.scope,
            services.work,
            services.fileKeysUsable,
            afterClose = {},
        )
        assertEquals("Not mine", model.state.value.form?.fields?.name)
        model.viewModelScope.cancel()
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
