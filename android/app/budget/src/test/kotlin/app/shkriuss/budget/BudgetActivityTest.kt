package app.shkriuss.budget

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.budget.BudgetMessage
import app.shkriuss.feature.budget.Entry
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.Money
import app.shkriuss.feature.budget.NO_CATEGORY
import app.shkriuss.feature.budget.NewEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Budget's one activity does itself: when Budget leaves the screen,
 * the Undo of the snackbar ends, and what it would bring back is wiped,
 * but a turn of the phone keeps it (docs/apps/budget/spec.md, "Deleting
 * and the wipe", point 3).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedBudgetApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BudgetActivityTest {
    private val test: TestBudget = ApplicationProvider.getApplicationContext<UnlockedBudgetApp>().test

    private fun noteOf(entry: Entry): String? = runBlocking { test.database.entries().find(entry.id)?.note }

    /** Waits up to five seconds for [condition], which the work off the test's thread makes true. */
    private fun waitFor(condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!condition() && System.nanoTime() < end) Thread.sleep(10)
        assertTrue("Not true within five seconds", condition())
    }

    @Test
    fun leavingBudgetEndsTheUndoAndTheDeletedEntryIsWiped() {
        val services = test.services
        val bread = runBlocking {
            checkNotNull(services.repository.addEntry(NewEntry(Kind.SPENDING, Money(1250, "GEL"), NO_CATEGORY, THE_TIME.toLocalDate(), "Bread")))
        }
        ActivityScenario.launch(BudgetActivity::class.java).use { scenario ->
            val message = runBlocking { services.snackbars.offer(services.snackbars.leaveCount(), deleting = bread.id) { services.repository.deleteEntry(bread.id)?.let(BudgetMessage::EntryDeleted) } }
            assertEquals(message, services.snackbars.current.value)
            assertEquals("Bread", noteOf(bread))

            // Budget leaves the screen, as when another app comes to the front.
            scenario.moveToState(Lifecycle.State.CREATED)

            waitFor { noteOf(bread) == "" }
            assertNull(services.snackbars.current.value)
        }
    }

    @Test
    fun turningThePhoneKeepsTheUndo() {
        val services = test.services
        val bread = runBlocking {
            checkNotNull(services.repository.addEntry(NewEntry(Kind.SPENDING, Money(1250, "GEL"), NO_CATEGORY, THE_TIME.toLocalDate(), "Bread")))
        }
        ActivityScenario.launch(BudgetActivity::class.java).use { scenario ->
            val message = runBlocking { services.snackbars.offer(services.snackbars.leaveCount(), deleting = bread.id) { services.repository.deleteEntry(bread.id)?.let(BudgetMessage::EntryDeleted) } }

            // The activity is made again, as when the phone turns: Budget stays on the screen.
            scenario.recreate()

            assertEquals(message, services.snackbars.current.value)
            assertEquals(setOf(bread.id), services.snackbars.openUndoIds)
            Thread.sleep(500)
            assertEquals("Bread", noteOf(bread))
        }
    }
}
