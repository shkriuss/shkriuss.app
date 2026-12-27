package app.shkriuss.meals

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.meals.DayTime
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.MealsMessage
import app.shkriuss.feature.meals.NewMeal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Meals' one activity does itself: photos may be made only while it
 * is on the screen, also with a second one over it; when Meals leaves the
 * screen, the Undo of the snackbar ends, and what it would bring back is
 * wiped, but a turn of the phone keeps it (docs/apps/meals/spec.md,
 * "Deleting and the wipe").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedMealsApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MealsActivityTest {
    private val test: TestMeals = ApplicationProvider.getApplicationContext<UnlockedMealsApp>().test

    private fun nameOf(id: String): String? = runBlocking { test.database.meals().find(id)?.name }

    /** Waits up to five seconds for [condition], which the work off the test's thread makes true. */
    private fun waitFor(condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!condition() && System.nanoTime() < end) Thread.sleep(10)
        assertTrue("Not true within five seconds", condition())
    }

    private fun addKhachapuri(): String = runBlocking {
        test.services.repository.addMeal(NewMeal(MealKind.LUNCH, "Khachapuri", DayTime(THE_TIME.toLocalDate(), 13 * 60 + 5), ""))
    }

    @Test
    fun leavingMealsEndsTheUndoAndTheDeletedMealIsWiped() {
        val services = test.services
        val meal = addKhachapuri()
        ActivityScenario.launch(MealsActivity::class.java).use { scenario ->
            val pressed = services.snackbars.leaveCount()
            val message = runBlocking { services.snackbars.offer(pressed) { services.repository.deleteMeal(meal)?.let(MealsMessage::MealDeleted) } }
            assertEquals(message, services.snackbars.current.value)
            assertEquals("Khachapuri", nameOf(meal))

            // Meals leaves the screen, as when another app comes to the front.
            scenario.moveToState(Lifecycle.State.CREATED)

            waitFor { nameOf(meal) == "" }
            assertNull(services.snackbars.current.value)
        }
    }

    @Test
    fun turningThePhoneKeepsTheUndo() {
        val services = test.services
        val meal = addKhachapuri()
        ActivityScenario.launch(MealsActivity::class.java).use { scenario ->
            val pressed = services.snackbars.leaveCount()
            val message = runBlocking { services.snackbars.offer(pressed) { services.repository.deleteMeal(meal)?.let(MealsMessage::MealDeleted) } }

            // The activity is made again, as when the phone turns: Meals stays on the screen.
            scenario.recreate()

            assertEquals(message, services.snackbars.current.value)
            assertEquals(setOf(meal), services.snackbars.openUndoIds)
            Thread.sleep(500)
            assertEquals("Khachapuri", nameOf(meal))
        }
    }

    @Test
    fun photoKeysMayBeMadeOnlyWhileMealsIsOnTheScreen() {
        val services = test.services
        assertFalse(runBlocking { services.fileKeysUsable.first() })
        ActivityScenario.launch(MealsActivity::class.java).use { scenario ->
            assertTrue(runBlocking { services.fileKeysUsable.first() })
            scenario.moveToState(Lifecycle.State.CREATED)
            assertFalse(runBlocking { services.fileKeysUsable.first() })
        }
    }

    /** Another app can open a second screen of Meals over the first, which stops only after the second has started. */
    @Test
    fun photoKeysMayBeMadeAsLongAsOneOfTwoScreensOfMealsIsOnTheScreen() {
        fun usable() = runBlocking { test.services.fileKeysUsable.first() }
        val first = Robolectric.buildActivity(MealsActivity::class.java).setup().pause()
        val second = Robolectric.buildActivity(MealsActivity::class.java).setup()
        first.stop()
        assertTrue("With the second screen over the first", usable())

        // Back closes the second. The first starts before the second stops.
        second.pause()
        first.restart().resume()
        second.stop().destroy()
        assertTrue("Back on the first screen", usable())

        first.pause().stop()
        assertFalse("With no screen of Meals left", usable())
        first.destroy()
    }
}
